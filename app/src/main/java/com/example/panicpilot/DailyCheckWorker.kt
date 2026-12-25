package com.example.panicpilot

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.panicpilot.data.LightingCount
import com.example.panicpilot.data.LitLevel
import com.example.panicpilot.data.MarketFetcher
import com.example.panicpilot.data.MarketFetcherUs
import com.example.panicpilot.data.MarketStatus
import com.example.panicpilot.data.Storage
import com.example.panicpilot.data.TopixFetcher
import com.example.panicpilot.data.TopixLadderStatus
import com.example.panicpilot.data.UsMarketStatus
import java.time.LocalDate
import java.time.ZoneId

/**
 * 1日1回（引け後）に市場データを取得して判定するWorker。
 * 点灯・買い増し・高値圏の通知は「その状態が続いている間は1回だけ」（v2.3.7〜・episode()）。
 * 状態から外れて再び入ったらもう1回鳴る。消灯・撤退・ロック解除は「変わった日」だけ鳴る
 * （notifiedKeysで重複防止。初回取得で既に点灯している場合も通知する＝出動アプリなので望ましい動作）
 *
 * 点灯だけでなく「消灯」（前回より点灯レベルが下がった日）も通知する。
 * 判定は保存した lastLevel（前回この Worker が見たレベル）との比較で行う。
 * 保存済みの status を前回値に使うと、アプリを開いた時の再取得で上書きされ、
 * 点灯→消灯の変化が消えて通知が出なくなるため。
 *
 * 取得失敗の無言死対策:
 * 「シグナル無し（平穏）」と「取得失敗」を区別できるように、
 * 連続失敗日数をSharedPreferencesでカウントし、2日連続で失敗したら警告通知を出す。
 * 暴落時こそデータ源が高負荷になるアプリなので、この可視化が生命線。
 */
class DailyCheckWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext

        // ─── 米国市場のチェック（v1.9） ───
        // 日本側より先に、独立に 取得→通知→保存 まで完結させる。
        // 米国が失敗しても日本側は続行し、日本が失敗（下のretry/failure）しても
        // 米国の通知と保存は済んでいる＝どちらかのデータ源障害がもう片方を殺さない
        checkUsMarket(ctx)

        // ─── TOPIX（1306）はしごのチェック（v2.2・検証48） ───
        // 日経レバ用の3条件とは別枠。これも独立に 取得→通知→保存 まで完結させる
        checkTopixLadder(ctx)

        val status = try {
            MarketFetcher.fetch()
        } catch (e: Exception) {
            // 通信失敗はリトライ（WorkManagerのバックオフに任せる。最大3回）
            if (runAttemptCount < 3) return Result.retry()
            // リトライを使い切った＝この日の取得は失敗確定。連続失敗を記録する
            // 通知は日本語の理由、端末内の記録には英語の原文も添える（run-as で原因を追えるように）
            val reason = failReason(e)
            val (streak, counted) = recordFetchFailure(ctx, reason = "$reason ｜原文: ${rawReason(e)}")
            // 2日連続で失敗したら警告通知（同じ日に二重通知しないよう counted でガード）。
            // 通知が切られていて出せなくても、失敗が続けば翌日また試すので「二度と鳴らない」にはならない
            // （counted は失敗日数の記録で「通知済み」の印ではない。米国・1306 の取得失敗も同じ作り）
            if (counted && streak >= FAIL_NOTIFY_THRESHOLD) {
                NotificationHelper.notify(
                    ctx, NOTIF_ID_FETCH_FAIL,
                    "⚠️ 市場データの取得に失敗しています",
                    "市場データの取得に失敗しています（${streak}日連続）。" +
                        "データ源の障害か形式変更の可能性。理由: $reason" +
                        BatteryExemption.failureHint(BatteryExemption.isExempted(ctx))
                )
            }
            return Result.failure()
        }

        // 取得成功 → 連続失敗カウンタをリセット
        resetFetchFailure(ctx)

        val saved = Storage.load(ctx)
        val notified = saved.notifiedKeys.toMutableSet()
        val pos = saved.position

        // ─── 通知判定 ───
        // 「変わった日」に1回だけ鳴らす。出せたときだけ印を付け、通知済みなら true を返す（LESSON-181）。
        // 消灯・ロック解除は時刻に意味がある合図で、変化の検出（lastLevel・retreatedAt）は出せなくても先へ進む。
        // そのため通知OFFの日の分は翌日以降に遅れて鳴らない（同じ日の2回目の判定でも変化はもう検出されない）。
        // 状態が続く撤退だけは下の settlePending で出し直す
        fun fireOnce(key: String, id: Int, title: String, text: String): Boolean {
            val fullKey = "$key:${status.dataDate}"
            if (fullKey in notified) return true
            val posted = NotificationHelper.notify(ctx, id, title, text)
            if (posted) notified.add(fullKey)
            return posted
        }

        // ─── 消灯の判定（点灯していたものが消えた瞬間を知らせる） ───
        // 比較するのは「前回この Worker が通知判定に使ったレベル」であって、
        // 保存済みの status ではない（画面の更新ボタンで status は書き換わるため）
        val prevLevel = LitLevel.fromName(saved.lastLevel)
        val nowLevel = status.level
        if (nowLevel.rank < prevLevel.rank) {
            // 消えた条件（前回点灯していて今回は点いていないもの）
            val turnedOff = saved.lastLitSignals
                .filter { it !in status.litSignalKeys }
                .joinToString("・") { MarketStatus.signalLabel(it) }
            // いまの3指標（消灯後の水準を1通知で把握できるように併記）
            val nowValues = "52週${fmtPct(status.dd52w)} / 5日${fmtPct(status.ret5d)} / " +
                "騰落レシオ${"%.1f".format(status.adr25)}"
            // 保有中なら「消灯＝売り」ではないことを明記する
            // v2.3.5: 出口は撤退線のみ（旧「-3%回復で売却＝検証17」は検証50・57で覆った）
            val holdNote = if (pos != null) {
                "保有中の分は消灯では売らない。買ったら売らず、出口は撤退線（52週高値-35%）のみ（検証50・57）"
            } else {
                // v2.3.30: 旧「次の点灯まで待機」は検証69（点灯は待つ理由ではない）と逆だった
                "定期の買いは予定どおり（点灯は待つ理由ではなく、上乗せの合図）"
            }
            when {
                // 深い点灯 → 浅い点灯（騰落レシオ70〜80）。まだ注意レベルは続いている
                prevLevel == LitLevel.DEEP && nowLevel == LitLevel.SHALLOW -> fireOnce(
                    "off_deep", NOTIF_ID_LIGHTS_OFF, "🔵 出動シグナル消灯（浅い点灯は継続）",
                    "消えた条件: ${turnedOff.ifEmpty { "出動条件" }}。現在 $nowValues。$holdNote"
                )
                // 深い点灯 → 平常
                prevLevel == LitLevel.DEEP -> fireOnce(
                    "off_deep", NOTIF_ID_LIGHTS_OFF, "🔵 出動シグナル消灯",
                    "消えた条件: ${turnedOff.ifEmpty { "出動条件" }}。現在 $nowValues。$holdNote"
                )
                // 浅い点灯 → 平常
                else -> fireOnce(
                    "off_shallow", NOTIF_ID_LIGHTS_OFF, "✅ 浅い点灯も消灯（平常に戻りました）",
                    "騰落レシオが80以上に回復。現在 $nowValues。$holdNote"
                )
            }
        }

        // ─── 撤退ライン（52週高値-35%割れ）とロックの管理 ───
        // 検証32〜36: 出口ルールだけだと弱気相場で3年握らされて-70%になる。
        // 指数が-35%を割ったら全売却し、-3%まで回復するまで新規出動しない。
        // 過去10年では一度も発動せず、発動したのは1990/2000/2007の3回だけ
        var retreatedAt = saved.retreatedAt
        // 撤退は状態が続く合図＝「出せたときだけ記録」型。割れた日に通知が切られていたら、
        // ラインを割っている間は次の判定でもう一度試す（その日の値で出し直す。上に戻ったら出さない）
        val retreatAttempt = status.sigRetreat &&
            (retreatedAt == null || EpisodeNotifier.shouldRetry(notified, "retreat", status.sigRetreat))
        if (status.sigRetreat) {
            if (retreatAttempt) {
                if (retreatedAt == null) retreatedAt = status.dataDate
                fireOnce(
                    "retreat", NOTIF_ID_RETREAT, "🛑 撤退シグナル（52週高値-35%割れ）",
                    "日経平均 ${fmt(status.indexLast)}円が撤退ライン" +
                        "${fmt(status.retreatLine)}円を割りました。" +
                        // 1458はアプリ外（楽天証券24株・2026-08-10ルール）でも保有しているので、
                        // アプリ内のポジション登録の有無にかかわらず必ず「全売却」を出す
                        "1458の保有分は全売却（アプリ外の保有も含む）。" +
                        "52週高値-3%（${fmt(status.exitLine)}円）まで回復するまで新規出動しません"
                )
            }
        } else if (retreatedAt != null && status.recovered) {
            retreatedAt = null       // 52週高値-3%まで回復＝ロック解除
            fireOnce(
                "unlock", NOTIF_ID_RETREAT, "🔓 撤退ロック解除",
                "日経平均が52週高値-3%まで回復しました。次の点灯から通常どおり出動できます"
            )
        }
        // 撤退の合図が出せたか（当日の印があるか）を見て、やり直しの印を付ける／外す
        EpisodeNotifier.settlePending(
            notified, "retreat", active = status.sigRetreat, attempted = retreatAttempt,
            posted = "retreat:${status.dataDate}" in notified
        )
        val lockedOut = retreatedAt != null

        // ─── 点灯・買い増し・高値圏の通知（v2.3.7〜: 状態が続く間は1回だけ＝エピソード単位） ───
        // 旧方式は「種類＋データ日付」だったので、点灯が続く間は毎営業日同じ通知が届いていた（LESSON-211）。
        // 消灯・撤退・ロック解除は「変わった日」だけ鳴る作りなので従来の fireOnce のまま。
        // どの合図も、通知が切られていて出せなかった回は印を付けない（EpisodeNotifier.episode の説明を参照）
        val today = status.dataDate
        val reasons = buildList {
            if (status.sigDd) add("52週高値から${fmtPct(status.dd52w)}")
            if (status.sigFast) add("5日で${fmtPct(status.ret5d)}の急落")
            if (status.sigAdr) add("騰落レシオ${"%.1f".format(status.adr25)}")
        }.joinToString(" / ")

        // 点灯しても出動しない。弱気相場の途中で買い増すと負けを重ねる（検証36）
        episode(notified, "deep_locked", status.deep && lockedOut, today) {
            NotificationHelper.notify(
                ctx, 1, "⛔ 点灯したが出動しません（撤退ロック中）",
                "$reasons。${retreatedAt}に撤退ライン割れ。" +
                    "52週高値-3%（${fmt(status.exitLine)}円）まで回復するまで待機"
            )
        }
        episode(notified, "deep", status.deep && !lockedOut, today) {
            // v2.3.30（2026-12-25 利用者決定）: 今の決まりに合わせて文を直した。判定は変えていない。
            //  ・金額は確信度で変えない（1回分の額は固定＝D1024-01）。確信度は目安の表示だけ
            //  ・2・3本目は値段でなく決めた日付で買う（D1109-03）
            //  ・線の際で1日だけ消えて点き直した点灯は「前の点灯の続き」で、新しい1回に数えない（D1225-01）
            val conf = if (status.viHigh) {
                "日経VI${"%.1f".format(status.nikkeiVi)}（確信度 高）"
            } else if (status.nikkeiVi.isNaN()) {
                // v2.3.29: 日経VIが取れなかった回を「標準」と言い切らない（画面の表示「不明」に合わせる）
                "日経VIは取れず（確信度 不明）"
            } else {
                "日経VI${"%.1f".format(status.nikkeiVi)}（確信度 標準）"
            }
            // 記録が無くて判定できない回（null）は、どちらとも言い切らない（最後の枠を誤って使わせないため）
            val isNew = LightingCount.isNewLighting(status.history)
            if (isNew == null) {
                NotificationHelper.notify(
                    ctx, 1, "🚨 出動シグナル点灯（数え方は未判定）",
                    "$reasons。$conf。新しい1回か前の点灯の続きかを判定できなかった。" +
                        "推移タブで、前の点灯のあと52週高値比が-10%より上に戻ったかを確かめてから決める"
                )
            } else if (isNew) {
                NotificationHelper.notify(
                    ctx, 1, "🚨 出動シグナル点灯（新しい1回）",
                    "$reasons。$conf＝目安の表示で、金額は変えない。" +
                        "1回分の額を3回に分け、1本目は翌営業日、2・3本目は決めた日付に買う（値段では待たない）"
                )
            } else {
                NotificationHelper.notify(
                    ctx, 1, "🔁 出動シグナル点灯（前の点灯の続き）",
                    "$reasons。前の点灯のあと、52週高値比が-10%より上に戻っていないので、" +
                        "新しい1回には数えない（新しい枠は使わない）。前の点灯の残りの回と定期の買いは予定どおり"
                )
            }
        }
        episode(notified, "shallow", !status.deep && status.sigShallow, today) {
            NotificationHelper.notify(
                ctx, 2, "⚠ 浅い点灯（騰落レシオ<80）",
                "急がない。30〜40営業日待って二番底を確認してから（検証9）"
            )
        }

        // ─── ポジション保有中: 買い増し・高値圏の通知 ───
        // 水準に達したときに1回。いったん水準より上に戻ってから再び達したら、もう1回
        episode(notified, "fill2",
            // v2.3.11: 撤退ロック中は買い増しも止める（「全売却」と通知した後に「追加投入」が届いていた）
            !lockedOut && pos != null && !pos.fill2Done && status.indexLast <= pos.trigger2, today) {
            NotificationHelper.notify(
                ctx, 3, "📉 2回目の買い増し水準に到達",
                // v2.3.30: 今の決まりは「2・3本目は決めた日付で買う」（D1109-03）。値段の到達は参考として知らせる
                "日経平均 ${fmt(status.indexLast)}円 ≤ 基準-5%（${fmt(pos!!.trigger2)}円）。" +
                    "参考の表示：2本目は値段でなく決めた日付に買う"
            )
        }
        episode(notified, "fill3",
            !lockedOut && pos != null && !pos.fill3Done && status.indexLast <= pos.trigger3, today) {
            NotificationHelper.notify(
                ctx, 4, "📉 3回目の買い増し水準に到達",
                "日経平均 ${fmt(status.indexLast)}円 ≤ 基準-10%（${fmt(pos!!.trigger3)}円）。" +
                    "参考の表示：3本目は値段でなく決めた日付に買う"
            )
        }
        // 高値圏回復: 52週高値-3%以内まで回復したことを知らせる。
        // v2.3.5: 旧「全売却のタイミング（検証17: 8回全勝）」は10年・比較相手なしの結論で、
        // 検証50・57で「売って現金に戻す」型が最大の損失源と分かった（1306はしごと同じ扱いに統一）。
        // 1458は買ったら売らないので、高値圏に入ったときの1回だけで足りる
        episode(notified, "exit", pos != null && status.recovered, today) {
            NotificationHelper.notify(
                ctx, 5, "📈 高値圏まで回復（売却の合図ではありません）",
                "日経平均が52週高値-3%以内に回復＝撤退ロックの解除条件。" +
                    "1458は買ったら売らず、出口は撤退線（52週高値-35%）のみ（検証50・57）"
            )
        }

        // 通知キーの肥大防止: 30件を超えたら当日データ分だけ残す
        // （米国キーは日付が違うので、米国側の当日データ分も一緒に残す）
        // エピソード中の印（"ep:"）は日付を持たないので必ず残す（消すと翌日また鳴る）。
        // 出し直し待ちの印（"pend:"）も残す（消すと撤退の合図が出せないまま終わる）
        val usDate = saved.usStatus?.dataDate
        val keep = if (notified.size <= 30) notified
                   else notified.filter {
                       it.startsWith("ep:") || it.startsWith(EpisodeNotifier.PENDING_PREFIX) ||
                           it.endsWith(status.dataDate) || (usDate != null && it.endsWith(usDate))
                   }.toMutableSet()

        // 今回のレベルを「前回値」として記録（次回の消灯判定の材料）＋撤退ロックの状態。
        // 米国側のフィールドは checkUsMarket が保存済みの値（saved に読み込み済み）を
        // copy でそのまま持ち越す＝ここで消さない
        Storage.save(
            ctx,
            saved.copy(
                status = status, position = pos, notifiedKeys = keep,
                lastLevel = nowLevel.name, lastLitSignals = status.litSignalKeys,
                retreatedAt = retreatedAt
            )
        )
        return Result.success()
    }

    /**
     * 米国市場のチェック（取得→通知→保存まで独立に完結）。
     * 点灯条件は52週DD-15% / 5日-8%の2本（検証45）。VIXは確信度＝金額の厚みだけ（検証46）。
     * 撤退線-35%と出口-3%は日本側と同じ設計（検証32・46）
     */
    private fun checkUsMarket(ctx: Context) {
        val us: UsMarketStatus = try {
            MarketFetcherUs.fetch()
        } catch (e: Exception) {
            // 失敗の可視化（日本側と同じ2日連続ルール。カウンタは別キーで独立）
            val reason = failReason(e)   // 通知用の日本語。記録には原文も添える
            val (streak, counted) = recordFetchFailure(ctx, US_FAIL_SUFFIX, "$reason ｜原文: ${rawReason(e)}")
            if (counted && streak >= FAIL_NOTIFY_THRESHOLD) {
                NotificationHelper.notify(
                    ctx, NOTIF_ID_US_FETCH_FAIL,
                    "⚠️ 米国市場データの取得に失敗しています",
                    "米国市場データの取得に失敗しています（${streak}日連続）。" +
                        "Yahoo Financeの障害か形式変更の可能性。理由: $reason" +
                        BatteryExemption.failureHint(BatteryExemption.isExempted(ctx))
                )
            }
            return   // 米国失敗でも日本側の処理は続行する
        }
        resetFetchFailure(ctx, US_FAIL_SUFFIX)

        val saved = Storage.load(ctx)
        val notified = saved.notifiedKeys.toMutableSet()
        val pos = saved.usPosition

        // 日本側と同じ：出せたときだけ印を付け、通知済みなら true を返す（消灯・ロック解除は遅れて鳴らさない）
        fun fireOnce(key: String, id: Int, title: String, text: String): Boolean {
            val fullKey = "$key:${us.dataDate}"
            if (fullKey in notified) return true
            val posted = NotificationHelper.notify(ctx, id, title, text)
            if (posted) notified.add(fullKey)
            return posted
        }

        // ─── 消灯（米国はDEEP/CALMの2値。浅い点灯は無い） ───
        val prevLevel = LitLevel.fromName(saved.usLastLevel)
        if (us.level.rank < prevLevel.rank) {
            val turnedOff = saved.usLastLitSignals
                .filter { it !in us.litSignalKeys }
                .joinToString("・") { UsMarketStatus.signalLabel(it) }
            val nowValues = "52週${fmtPct(us.dd52w)} / 5日${fmtPct(us.ret5d)} / " +
                "VIX${"%.1f".format(us.vix)}"
            val holdNote = if (pos != null) {
                "保有中の分は消灯では売らない。出口は52週高値-3%回復のまま"
            } else {
                // v2.3.30: 米国の点灯は買わないと決めている（D1123-01）
                "米国は参考の表示。今の決まりでは点灯でも買わない"
            }
            fireOnce(
                "us_off_deep", NOTIF_ID_US_LIGHTS_OFF, "🔵 米国：出動シグナル消灯",
                "消えた条件: ${turnedOff.ifEmpty { "出動条件" }}。現在 $nowValues。$holdNote"
            )
        }

        // ─── 撤退ライン（S&P500が52週高値-35%割れ）とロックの管理 ───
        // 検証46 Part3: 合成3倍の最悪-84.6%→-63.4%、2008-06の-83%はロックで丸ごと回避
        var usRetreatedAt = saved.usRetreatedAt
        // 日本側と同じ：撤退は「出せたときだけ記録」型。出せなかったらラインを割っている間は次の判定で出し直す
        val usRetreatAttempt = us.sigRetreat &&
            (usRetreatedAt == null || EpisodeNotifier.shouldRetry(notified, "us_retreat", us.sigRetreat))
        if (us.sigRetreat) {
            if (usRetreatAttempt) {
                if (usRetreatedAt == null) usRetreatedAt = us.dataDate
                fireOnce(
                    "us_retreat", NOTIF_ID_US_RETREAT, "🛑 米国：撤退シグナル（52週高値-35%割れ）",
                    "S&P500 ${fmt(us.indexLast)}が撤退ライン${fmt(us.retreatLine)}を割りました。" +
                        (if (pos != null) "SPXLは全売却。" else "") +
                        "52週高値-3%（${fmt(us.exitLine)}）まで回復するまで新規出動しません"
                )
            }
        } else if (usRetreatedAt != null && us.recovered) {
            usRetreatedAt = null
            fireOnce(
                "us_unlock", NOTIF_ID_US_RETREAT, "🔓 米国：撤退ロック解除",
                "S&P500が52週高値-3%まで回復しました。次の点灯から通常どおり出動できます"
            )
        }

        // 撤退の合図が出せたか（当日の印があるか）を見て、やり直しの印を付ける／外す
        EpisodeNotifier.settlePending(
            notified, "us_retreat", active = us.sigRetreat, attempted = usRetreatAttempt,
            posted = "us_retreat:${us.dataDate}" in notified
        )

        // ─── 点灯・買い増し・出口（v2.3.7〜: 状態が続く間は1回だけ＝エピソード単位。日本側と同じ） ───
        val today = us.dataDate
        val reasons = buildList {
            if (us.sigDd) add("52週高値から${fmtPct(us.dd52w)}")
            if (us.sigFast) add("5日で${fmtPct(us.ret5d)}の急落")
        }.joinToString(" / ")
        episode(notified, "us_deep_locked", us.deep && usRetreatedAt != null, today) {
            NotificationHelper.notify(
                ctx, NOTIF_ID_US_LIT, "⛔ 米国：点灯したが出動しません（撤退ロック中）",
                "$reasons。${usRetreatedAt}に撤退ライン割れ。" +
                    "52週高値-3%（${fmt(us.exitLine)}）まで回復するまで待機"
            )
        }
        episode(notified, "us_deep", us.deep && usRetreatedAt == null, today) {
            // v2.3.30（2026-12-25）: 米国の点灯は見送ると決めている（D1123-01。米国版は日本と同じ検証をしておらず、
            // 合図はレバを正当化しない＝検証69・385）。買いの指示をやめ、参考の表示にした。判定は変えていない
            val conf = if (us.vixHigh) {
                "VIX${"%.1f".format(us.vix)}（確信度 高）"
            } else if (us.vix.isNaN()) {
                // v2.3.29: VIXが取れなかった回を「30未満」と言い切らない
                "VIXは取れず（確信度 不明）"
            } else {
                "VIX${"%.1f".format(us.vix)}（確信度 標準）"
            }
            NotificationHelper.notify(
                ctx, NOTIF_ID_US_LIT, "ℹ️ 米国：点灯（参考・今の決まりでは買わない）",
                "$reasons。$conf。米国の点灯ではSPXLを買わないと決めている"
            )
        }

        // ─── ポジション保有中: 買い増し・出口 ───
        episode(notified, "us_fill2",
            usRetreatedAt == null && pos != null && !pos.fill2Done && us.indexLast <= pos.trigger2, today) {
            NotificationHelper.notify(
                ctx, NOTIF_ID_US_FILL2, "📉 米国：2回目の買い増し水準に到達",
                // v2.3.30: 米国の点灯では買わない決まり（D1123-01）に合わせ、買い増しの指示をやめた
                "S&P500 ${fmt(us.indexLast)} ≤ 基準-5%（${fmt(pos!!.trigger2)}）。参考の表示：今の決まりでは買い増さない"
            )
        }
        episode(notified, "us_fill3",
            usRetreatedAt == null && pos != null && !pos.fill3Done && us.indexLast <= pos.trigger3, today) {
            NotificationHelper.notify(
                ctx, NOTIF_ID_US_FILL3, "📉 米国：3回目の買い増し水準に到達",
                "S&P500 ${fmt(us.indexLast)} ≤ 基準-10%（${fmt(pos!!.trigger3)}）。参考の表示：今の決まりでは買い増さない"
            )
        }
        episode(notified, "us_exit", pos != null && us.recovered, today) {
            NotificationHelper.notify(
                ctx, NOTIF_ID_US_EXIT, "🏁 米国：出口シグナル（高値圏まで回復）",
                "S&P500が52週高値-3%以内に回復。SPXL全売却のタイミング"
            )
        }

        // 米国分だけを保存（日本側フィールドは読み込んだ値をそのまま持ち越す）
        Storage.save(
            ctx,
            saved.copy(
                usStatus = us, notifiedKeys = notified,
                usLastLevel = us.level.name, usLastLitSignals = us.litSignalKeys,
                usRetreatedAt = usRetreatedAt
            )
        )
    }

    /**
     * TOPIX（1306）E60はしごのチェック（v2.2・検証48）。
     * 日経レバ用の点灯とは完全に別枠のシグナル。取得→通知→保存まで独立に完結。
     * ルール: -10%割れで60営業日の時計スタート（買わない）→ -15/-20/-25%で各1/3 →
     *         60営業日で未投入分を全額投入 → -3%回復でエピソード終了
     * 通知の重複防止はエピソード開始日キー（tpxNotifiedKeys）＝1エピソード各1回
     */
    private fun checkTopixLadder(ctx: Context) {
        val tpx: TopixLadderStatus = try {
            TopixFetcher.fetch()
        } catch (e: Exception) {
            val reason = failReason(e)   // 通知用の日本語。記録には原文も添える
            val (streak, counted) = recordFetchFailure(ctx, TPX_FAIL_SUFFIX, "$reason ｜原文: ${rawReason(e)}")
            if (counted && streak >= FAIL_NOTIFY_THRESHOLD) {
                NotificationHelper.notify(
                    ctx, NOTIF_ID_TPX_FETCH_FAIL,
                    "⚠️ 1306（TOPIX）データの取得に失敗しています",
                    "1306はしご用のデータ取得に失敗しています（${streak}日連続）。" +
                        "Yahoo Financeの障害か形式変更の可能性。理由: $reason" +
                        BatteryExemption.failureHint(BatteryExemption.isExempted(ctx))
                )
            }
            return   // TOPIX失敗でも他の処理は続行する
        }
        resetFetchFailure(ctx, TPX_FAIL_SUFFIX)

        val saved = Storage.load(ctx)
        // 前回のエピソード開始日は Worker 専用フィールドから読む。
        // tpxStatus.clockStartDate を前回値に使うと画面の更新で上書きされ、
        // 「エピソード終了」の遷移が消えて通知が出なくなる（lastLevel と同じ既知の罠）
        val prevClockStart = saved.tpxLastClockStart
        val notified = saved.tpxNotifiedKeys.toMutableSet()

        // 出せたときだけ印を付ける（LESSON-181）。時計スタート・段の到達・タイムアウトは
        // エピソードの間ずっと続く状態なので、通知OFFで出せなかった分は次の判定でもう一度試す
        // （通信は増えない。履歴の未達は NotifLog が1件にまとめる）。
        // エピソード終了だけは「変わった日」の合図で、前回値（tpxLastClockStart）が先へ進むため出し直さない
        fun fireOnce(key: String, id: Int, title: String, text: String) {
            if (key !in notified && NotificationHelper.notify(ctx, id, title, text)) {
                notified.add(key)
            }
        }

        val lines = "1段目${fmt(tpx.lineRung1)}円(-15%) / 2段目${fmt(tpx.lineRung2)}円(-20%) / " +
            "3段目${fmt(tpx.lineRung3)}円(-25%)"

        val start = tpx.clockStartDate
        if (start != null) {
            // ─── 時計スタート（エピソード開始。この時点では買わない） ───
            fireOnce(
                "clock:$start", NOTIF_ID_TPX_CLOCK,
                "🪜 1306はしご：時計スタート（52週高値-10%割れ）",
                "1306が${fmt(tpx.close)}円（52週高値から${fmtPct(tpx.dd52w)}）。" +
                    "参考の表示：今の決まりでは1306のはしごの買いはやめている。" +
                    "ここから60営業日の時計が進みます。段の目安は $lines"
            )
            // v2.3.30（2026-12-25）: 1306 のはしごは、値段の段の買い（D1121-18）も日付の買い（D1206-02）もやめている。
            // 段の到達と満了の通知は残すが、買いの指示をやめて参考の表示にした（判定と鳴る条件は変えていない）
            val tpxRef = "参考の表示：今の決まりでは1306のはしごの買いはやめている"
            // ─── 段の到達（深い順にチェックし、同日に複数段抜けたら全部知らせる） ───
            if (tpx.rung1Hit) fireOnce(
                "rung1:$start", NOTIF_ID_TPX_RUNG1,
                "🪜 1306はしご：1段目に到達（-15%）",
                "1306が1段目${fmt(tpx.lineRung1)}円に到達。$tpxRef。" +
                    "現在${fmt(tpx.close)}円（${fmtPct(tpx.dd52w)}）"
            )
            if (tpx.rung2Hit) fireOnce(
                "rung2:$start", NOTIF_ID_TPX_RUNG2,
                "🪜 1306はしご：2段目に到達（-20%）",
                "1306が2段目${fmt(tpx.lineRung2)}円に到達。$tpxRef。" +
                    "現在${fmt(tpx.close)}円（${fmtPct(tpx.dd52w)}）"
            )
            if (tpx.rung3Hit) fireOnce(
                "rung3:$start", NOTIF_ID_TPX_RUNG3,
                "🪜 1306はしご：3段目に到達（-25%）",
                "1306が3段目${fmt(tpx.lineRung3)}円に到達。$tpxRef。" +
                    "現在${fmt(tpx.close)}円（${fmtPct(tpx.dd52w)}）"
            )
            // ─── 60営業日タイムアウト（未投入分の全額投入） ───
            if (tpx.timedOut) fireOnce(
                "timeout:$start", NOTIF_ID_TPX_TIMEOUT,
                "⏰ 1306はしご：60営業日経過（タイムアウト）",
                "時計スタート（$start）から60営業日。$tpxRef（残りを入れる指示ではない）。" +
                    "現在${fmt(tpx.close)}円"
            )
        } else if (prevClockStart != null) {
            // ─── エピソード終了（52週高値-3%以内へ回復） ───
            fireOnce(
                "reset:$prevClockStart", NOTIF_ID_TPX_RESET,
                "✅ 1306はしご：エピソード終了（高値圏へ回復）",
                "1306が52週高値-3%以内へ回復しました。時計をリセット。" +
                    "保有分は売らず恒久保有へ（次の-10%割れで新しい時計が始まります）"
            )
        }

        // キーの肥大防止: 現エピソードのキーと直近の終了キーだけ残す（それ以外は流す）
        val keep = notified.filter { k ->
            (start != null && k.endsWith(start)) || k.startsWith("reset:")
        }.toMutableSet()
        // resetキーも増えすぎないように上限（エピソードは年1〜2回なので実際は数個）
        val keepCapped = if (keep.size > 20) {
            keep.filter { start != null && it.endsWith(start) }.toMutableSet()
        } else keep

        Storage.save(ctx, saved.copy(tpxStatus = tpx, tpxNotifiedKeys = keepCapped,
                                     tpxLastClockStart = tpx.clockStartDate))
    }

    // ─── 連続失敗カウンタ（SharedPreferences） ───

    /**
     * 取得失敗を記録し、(連続失敗日数, 今回カウントを進めたか) を返す。
     * 同じ日に複数回失敗しても1日分としか数えない（日付でガード）。
     * suffix="" が日本市場、US_FAIL_SUFFIX が米国市場（カウンタは別持ち）
     */
    private fun recordFetchFailure(
        ctx: Context, suffix: String = "", reason: String = ""
    ): Pair<Int, Boolean> {
        val prefs = ctx.getSharedPreferences(PREFS_HEALTH, Context.MODE_PRIVATE)
        // 失敗理由は毎回上書きで残す（カウントを進めない同日2回目の失敗でも最新の理由が見える）。
        // 取得に成功しても消さない＝「前回なぜ失敗したか」を後から run-as で読める
        prefs.edit().putString(KEY_LAST_FAIL_REASON + suffix, "${LocalDate.now(ZoneId.of("Asia/Tokyo"))} $reason").apply()
        val today = LocalDate.now(ZoneId.of("Asia/Tokyo")).toString()
        val lastFailDate = prefs.getString(KEY_LAST_FAIL_DATE + suffix, null)
        var streak = prefs.getInt(KEY_FAIL_STREAK + suffix, 0)
        if (lastFailDate == today) {
            return streak to false   // 今日はカウント済み
        }
        streak += 1
        prefs.edit()
            .putString(KEY_LAST_FAIL_DATE + suffix, today)
            .putInt(KEY_FAIL_STREAK + suffix, streak)
            .apply()
        return streak to true
    }

    /** 取得成功時に連続失敗カウンタをリセットする */
    private fun resetFetchFailure(ctx: Context, suffix: String = "") {
        val prefs = ctx.getSharedPreferences(PREFS_HEALTH, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_FAIL_STREAK + suffix, 0) != 0 ||
            prefs.getString(KEY_LAST_FAIL_DATE + suffix, null) != null
        ) {
            prefs.edit()
                .putInt(KEY_FAIL_STREAK + suffix, 0)
                .remove(KEY_LAST_FAIL_DATE + suffix)
                .apply()
        }
        // 取得が戻ったので、出ていた「取得失敗」通知を通知欄から消す（LESSON-190）。
        // 市場ごとに通知IDが別なので、接尾辞から対応するIDを選ぶ
        val failNotifId = when (suffix) {
            US_FAIL_SUFFIX -> NOTIF_ID_US_FETCH_FAIL
            TPX_FAIL_SUFFIX -> NOTIF_ID_TPX_FETCH_FAIL
            else -> NOTIF_ID_FETCH_FAIL
        }
        NotificationManagerCompat.from(ctx).cancel(failNotifId)
    }

    /** 「状態が続いている間は1回だけ」通知する。判定本体は EpisodeNotifier（単体テストあり）に1か所だけ置く */
    private fun episode(
        notified: MutableSet<String>, key: String, active: Boolean, today: String,
        fire: () -> Boolean   // 通知を出し、出せたら true（NotificationHelper.notify の戻り値をそのまま返す）
    ) = EpisodeNotifier.episode(notified, key, active, today, fire)

    companion object {
        // 取得失敗の可視化まわり
        private const val PREFS_HEALTH = "panicpilot_health"       // 健全性チェック用Prefs
        private const val KEY_FAIL_STREAK = "fetch_fail_streak"    // 連続失敗日数
        private const val KEY_LAST_FAIL_DATE = "fetch_last_fail_date"  // 最後に失敗を数えた日
        private const val KEY_LAST_FAIL_REASON = "fetch_last_fail_reason"  // 最後の失敗理由（日付つき。成功しても消さない）
        private const val FAIL_NOTIFY_THRESHOLD = 2                // この日数連続で失敗したら通知
        private const val NOTIF_ID_FETCH_FAIL = 6                  // 通知ID（1〜5はシグナル系で使用済み）
        private const val NOTIF_ID_LIGHTS_OFF = 7                  // 消灯通知の通知ID
        private const val NOTIF_ID_RETREAT = 8                     // 撤退シグナル／ロック解除

        // ─── 米国市場（v1.9。日本側の1〜8と衝突しないよう100番台） ───
        private const val US_FAIL_SUFFIX = "_us"                   // 失敗カウンタのキー接尾辞
        private const val NOTIF_ID_US_LIT = 101                    // 点灯／ロック中の点灯
        private const val NOTIF_ID_US_FILL2 = 103                  // 2回目の買い増し
        private const val NOTIF_ID_US_FILL3 = 104                  // 3回目の買い増し
        private const val NOTIF_ID_US_EXIT = 105                   // 出口
        private const val NOTIF_ID_US_FETCH_FAIL = 106             // 取得失敗
        private const val NOTIF_ID_US_LIGHTS_OFF = 107             // 消灯
        private const val NOTIF_ID_US_RETREAT = 108                // 撤退／ロック解除

        // ─── TOPIXはしご（v2.2。日本1〜8・米国100番台と衝突しない200番台） ───
        private const val TPX_FAIL_SUFFIX = "_tpx"                 // 失敗カウンタのキー接尾辞
        private const val NOTIF_ID_TPX_CLOCK = 201                 // 時計スタート
        private const val NOTIF_ID_TPX_RUNG1 = 202                 // 1段目到達（-15%）
        private const val NOTIF_ID_TPX_RUNG2 = 203                 // 2段目到達（-20%）
        private const val NOTIF_ID_TPX_RUNG3 = 204                 // 3段目到達（-25%）
        private const val NOTIF_ID_TPX_TIMEOUT = 205               // 60営業日タイムアウト
        private const val NOTIF_ID_TPX_RESET = 206                 // エピソード終了（回復）
        private const val NOTIF_ID_TPX_FETCH_FAIL = 207            // 取得失敗

        private const val TAG = "DailyCheckWorker"

        /**
         * 例外を通知用の日本語1行にする（2026-11-15 v2.3.20: 通知は日本語だけ＝利用者指示）。
         * 英語の原文は通知に出さず Log.w に残す（後から adb logcat で原因を追える）
         */
        fun failReason(e: Exception): String {
            Log.w(TAG, "取得失敗の原文: ${rawReason(e)}", e)
            return failReasonJa(e)
        }

        /** 例外の原文（英語のまま）。端末内の記録（run-as で読む失敗理由）とログ用 */
        fun rawReason(e: Throwable): String =
            "${e.javaClass.simpleName}: ${e.message ?: "-"}".take(200)

        /**
         * 例外の型名・message・cause の連鎖をまとめて見て、日本語の短い理由を返す（Log を呼ばない＝単体テスト用）。
         * YahooChart は「3回とも失敗 [SocketTimeoutException: timeout / HTTP 429]」のように
         * 各回の失敗を [ ] の中に英語で並べるので、型の判定だけでなく文字列全体からも分類する。
         * 戻り値に英単語を入れない（HTTP と数字だけは可）。100字以内
         * showCode=false のときは HTTP の番号も付けない＝画面用（APP_RULES H1「エラー番号は画面に出さない」）。
         * 通知は従来どおり番号つき（既定 true）
         */
        fun failReasonJa(e: Throwable, showCode: Boolean = true): String {
            // cause の連鎖を全部たどる（自己参照で無限ループしないよう10段まで）
            val chain = generateSequence(e) { t -> t.cause?.takeIf { it !== t } }.take(10).toList()
            val text = chain.joinToString(" / ") { "${it.javaClass.simpleName}: ${it.message ?: ""}" }
            val low = text.lowercase()
            // HTTP の応答コード（"HTTP 429" "HTTP 404: url" "HTTP response code: 500" の3つの書き方に対応）
            val httpCode = Regex("""HTTP\D{0,20}?([1-5]\d\d)""").find(text)?.groupValues?.get(1)

            val kind = when {
                chain.any { it is java.net.SocketTimeoutException || it is java.io.InterruptedIOException } ||
                    "timeout" in low || "timed out" in low ->
                    "時間切れ（相手の応答が遅い）"
                chain.any { it is java.net.UnknownHostException } || "unknownhost" in low ->
                    "接続できない（ネットが切れているか、住所を引けない）"
                httpCode != null ->
                    if (showCode) "相手のサーバーの応答が異常（HTTP $httpCode）" else "相手のサーバーの応答が異常"
                chain.any { it is java.io.IOException } ||
                    listOf("connectexception", "socketexception", "ioexception", "sslexception").any { it in low } ->
                    "接続できない（ネットか相手のサーバーの不調）"
                // JSONException は型名の文字列で見る（単体テストの JVM では android 側のクラスが使えないため）
                chain.any { it is NumberFormatException } ||
                    listOf("jsonexception", "numberformat", "parse", "format", "形式", "行数不足", "見つからない", "解析")
                        .any { it in low } ->
                    "データの形が想定と違う（形式が変わった可能性）"
                else -> "想定外のエラー（詳しくはログ）"
            }

            // message の先頭が日本語の説明（例「3回とも失敗」）ならそれを前に付ける。
            // 英字を含む先頭（例「S&P500の行数不足」）は付けない＝通知に英字を出さないため
            val head = (e.message ?: "").substringBefore("[").substringBefore(":").trim()
            val prefix = head.takeIf { h ->
                h.isNotEmpty() && h.length <= 30 && h.none { it in 'A'..'Z' || it in 'a'..'z' } && h.any { it.code > 0x7F }
            }
            return (if (prefix != null) "$prefix：$kind" else kind).take(100)
        }

        fun fmt(v: Double) = "%,.1f".format(v)
        fun fmtPct(v: Double) = "%+.1f%%".format(v * 100)
    }
}
