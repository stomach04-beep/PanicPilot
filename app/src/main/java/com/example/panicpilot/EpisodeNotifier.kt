package com.example.panicpilot

import java.time.LocalDate

/**
 * 「状態が続いている間は1回だけ」通知する判定（エピソード単位。v2.3.7〜・LESSON-211）。
 *
 * 旧方式は「種類＋データ日付」で重複を防いでいたため、点灯が続く間は毎営業日同じ通知が届いた。
 * 1306はしごの "clock:開始日" と同じ考え方で、状態に入ったときに1回だけ鳴らし、
 * 状態から外れたら印を消す（次に同じ状態に入ったらまた1回鳴る）。
 * 通知処理（Android）を持たない純粋な関数にしてあるので、単体テストで確かめられる。
 */
internal object EpisodeNotifier {

    /**
     * @param notified 通知済みの印（保存データの notifiedKeys。この関数が書き換える）
     * @param key      通知の種類（"deep" "fill2" "us_exit" など）
     * @param active   いまその状態にあるか
     * @param today    データ日付 yyyy-MM-dd（旧方式の印の移行判定にだけ使う）
     * @param fire     通知を出す処理（鳴らすべきときだけ呼ばれる）。実際に出せたら true を返す
     *
     * 型は「出せたときだけ記録」（LESSON-181）。点灯・買い増し・高値圏は状態が続く合図なので、
     * 通知が切られていて出せなかった回は印を付けず、状態が続いている間は次の判定でもう一度試す。
     * 副作用: 通知OFFの間は判定のたびに fire が呼ばれる（通信は増えない。履歴の未達は NotifLog が1件にまとめる）。
     * 通知を戻した後の最初の判定で、まだその状態にあるときだけ遅れて鳴る（状態から外れていれば鳴らない）
     */
    fun episode(
        notified: MutableSet<String>, key: String, active: Boolean, today: String,
        fire: () -> Boolean
    ) {
        val epKey = "ep:$key"
        if (!active) {
            notified.remove(epKey)   // 状態から外れた＝エピソード終了
            notified.removeAll { it.startsWith("$key:") }   // 旧方式の印も片づける
            return
        }
        if (epKey !in notified) {
            // 移行措置: 旧方式の印（"種類:日付"）が直近7日以内にあれば、今のエピソードは通知済みとみなす。
            // これが無いと、更新した直後に点灯中の通知がもう一度鳴る
            val weekAgo = runCatching { LocalDate.parse(today).minusDays(7).toString() }.getOrNull()
            val legacyRecent = weekAgo != null && notified.any {
                it.startsWith("$key:") && it.substringAfter("$key:") >= weekAgo
            }
            // 出せたとき（または移行措置で通知済みとみなすとき）だけ印を付ける。
            // 出せなかったら印を付けずに抜ける＝旧方式の印も残し、次の回に同じ判定をやり直す
            if (!legacyRecent && !fire()) return
            notified.add(epKey)
        }
        // 旧方式の印はもう書かないので片づける（残すと移行判定が古い印を拾い続ける）
        notified.removeAll { it.startsWith("$key:") }
    }

    /** 「出せなかったので、状態が続く間はやり直す」の印（保存データ notifiedKeys に入れる） */
    fun pendingKey(key: String) = "$PENDING_PREFIX$key"

    /** いまの回で出し直しを試みるか（前の回に出せず、まだその状態が続いている） */
    fun shouldRetry(notified: Set<String>, key: String, active: Boolean): Boolean =
        active && pendingKey(key) in notified

    /**
     * 「変わった日に1回」鳴らす合図のうち、状態が続くもの（撤退ライン割れ）のやり直しの印を整える。
     *
     * 撤退は割れた日に retreatedAt を書くので、そのままだと通知が切られていた日の合図は二度と鳴らない。
     * 出せなかったら印を残し、ラインを割っている間は次の判定でもう一度試す。
     * ラインより上に戻ったら印を捨てる（「割りました」という本文が事実でなくなるため、遅れては鳴らさない。
     * ロック中であることは画面の帯と「点灯したが出動しません」の合図で分かる）。
     * @param active    いまもその状態にあるか（撤退ラインを割っているか）
     * @param attempted この回に通知を試みたか
     * @param posted    この回（または同じ日の前の回）に出せたか
     */
    fun settlePending(
        notified: MutableSet<String>, key: String, active: Boolean, attempted: Boolean, posted: Boolean
    ) {
        val pend = pendingKey(key)
        when {
            !active -> notified.remove(pend)
            attempted && posted -> notified.remove(pend)
            attempted -> notified.add(pend)
        }
    }

    const val PENDING_PREFIX = "pend:"
}
