package com.example.panicpilot.pcscreen

import com.example.panicpilot.data.GoldFetcher
import com.example.panicpilot.data.GoldPlan
import com.example.panicpilot.data.GoldStatus
import com.example.panicpilot.data.HistoryPoint
import com.example.panicpilot.data.MarketFetcher
import com.example.panicpilot.data.MarketFetcherUs
import com.example.panicpilot.data.MarketStatus
import com.example.panicpilot.data.NotifLog
import com.example.panicpilot.data.Position
import com.example.panicpilot.data.TopixFetcher
import com.example.panicpilot.data.TopixLadderStatus
import com.example.panicpilot.data.UsHistoryPoint
import com.example.panicpilot.data.UsMarketStatus
import java.time.LocalDate
import kotlin.math.sin
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** 画面試験の見本。指数・価格・金額はすべて架空の値 */
object PcSample {

    private val days = List(252) { LocalDate.of(2025, 1, 6).plusDays(it * 365L / 252).toString() }

    /** なだらかに下げて戻る形の系列（点灯の丸印が出る区間を含む） */
    private fun wave(i: Int) = sin(i / 252.0 * Math.PI)

    private val history = days.mapIndexed { i, d ->
        HistoryPoint(d, -0.02 - 0.24 * wave(i), 0.01 - 0.11 * wave(i) * wave(i) + 0.02 * sin(i / 5.0), 104.0 - 44.0 * wave(i) + 4 * sin(i / 3.0))
    }
    private val usHistory = days.mapIndexed { i, d ->
        UsHistoryPoint(d, -0.01 - 0.22 * wave(i), 0.01 - 0.10 * wave(i) * wave(i) + 0.02 * sin(i / 5.0), 14.0 + 30.0 * wave(i))
    }

    // ---- 日本 ----
    private fun jp(dd: Double, ret5: Double, adr: Double, vi: Double, lev: Double? = 45_678.0) = MarketStatus(
        dataDate = "2025-12-30", fetchedAt = "2025-12-30 16:30", indexLast = 123_456.0, adr25 = adr, nikkeiVi = vi,
        high52w = 123_456.0 / (1 + dd), dd52w = dd, ret5d = ret5, lev1458 = lev, history = history,
    )
    val calm = jp(-0.012, 0.004, 104.5, 18.2)
    val strong = jp(-0.234, -0.128, 58.3, 48.7)
    val weak = jp(-0.071, -0.031, 76.4, 24.1)
    val missing = jp(-0.183, -0.052, Double.NaN, Double.NaN, lev = null).copy(history = emptyList())
    val retreat = jp(-0.412, -0.173, 52.1, 61.5)

    // ---- 1306 ----
    val tpxCalm = TopixLadderStatus("2025-12-30", "2025-12-30 16:30", 12_345.6, 12_500.0, -0.012, null, 0, Double.NaN)
    val tpxRunning = TopixLadderStatus("2025-12-30", "2025-12-30 16:30", 9_876.5, 12_500.0, -0.21, "2025-11-04", 37, -0.22)
    val tpxTimeout = TopixLadderStatus("2025-12-30", "2025-12-30 16:30", 8_765.4, 12_500.0, -0.299, "2025-08-01", 123, -0.31)

    // ---- 米国 ----
    private fun us(dd: Double, ret5: Double, vix: Double, spxl: Double? = 1_234.56, fx: Double? = 158.4) = UsMarketStatus(
        dataDate = "2025-12-30", fetchedAt = "2025-12-31 06:30", indexLast = 12_345.0, vix = vix,
        high52w = 12_345.0 / (1 + dd), dd52w = dd, ret5d = ret5, spxl = spxl, usdJpy = fx, history = usHistory,
    )
    val usCalm = us(-0.012, 0.004, 14.8)
    val usStrong = us(-0.234, -0.128, 48.7)
    val usRetreat = us(-0.412, -0.173, 61.5)
    val usMissing = us(-0.183, -0.052, Double.NaN, spxl = null, fx = null).copy(history = emptyList())

    // ---- ポジション（架空の大きい金額＝一番長い表示） ----
    val posJp = Position("2025-11-04", 150_000.0, 987_650_000L, fill2Done = true)
    val posJpSmall = Position("2025-11-04", 121_000.0, 900_000L)
    val posUs = Position("2025-11-04", 13_100.0, 987_650_000L, fill2Done = true)

    // ---- 金 ----
    val gold = GoldStatus("2025-12-30", "2025-12-30 16:30", 12_345.6, 13_999.9, -0.118, 71.4)
    /** 開始日を遠い過去・遠い未来に固定する（今日の日付で画面が変わらないように） */
    val goldDue = GoldPlan("2020-01-06", 987_654_321L, 12, 3, 246_913_578L, 9_876_543_210L, 246_913_578L)
    val goldWait = GoldPlan("2099-01-05", 987_654_321L, 12, 3, 246_913_578L, 9_876_543_210L, 987_654_321L)
    val goldDone = GoldPlan("2020-01-06", 987_654_321L, 12, 12, 987_654_321L, 9_876_543_210L, 2_345_678_901L)

    // ---- 通知の履歴 ----
    val notifications = listOf(
        NotifLog.Entry("2025-12-28 16:30", "取得に失敗しています（3日連続）", "日本：接続できない（ネットが切れているか、住所を引けない）。\n米国：相手のサーバーの応答が異常（HTTP 429）\n【まず確認】このアプリは電池最適化の対象のままです。端末が裏での通信を止めている可能性が高いので、「履歴」タブの「電池最適化の除外」から除外してください。", false),
        NotifLog.Entry("2025-12-29 16:30", "🚨 出動シグナル点灯（日本）", "52週高値から-23.4%。翌営業日に予算の1/3で1回目を入れてください。", true),
        NotifLog.Entry("2025-12-30 16:30", "通知テスト（これは本物の点灯ではありません）", "この通知が見えていれば、実際に出動条件が点灯したときも同じように届きます。", true),
    )
}

// ---- 取得係の差し替え（試験から本物の通信をさせない） ----

/** fail が null でなければ投げる */
object FakeNet {
    var fail: Throwable? = null
    fun <T> answer(v: T): T = fail?.let { throw it } ?: v
}

@Implements(value = MarketFetcher::class, isInAndroidSdk = false)
class FakeJp {
    @Implementation fun fetch(): MarketStatus = FakeNet.answer(PcSample.strong)
}

@Implements(value = MarketFetcherUs::class, isInAndroidSdk = false)
class FakeUs {
    @Implementation fun fetch(): UsMarketStatus = FakeNet.answer(PcSample.usStrong)
}

@Implements(value = TopixFetcher::class, isInAndroidSdk = false)
class FakeTopix {
    @Implementation fun fetch(): TopixLadderStatus = FakeNet.answer(PcSample.tpxRunning)
}

@Implements(value = GoldFetcher::class, isInAndroidSdk = false)
class FakeGold {
    @Implementation fun fetch(): GoldStatus = FakeNet.answer(PcSample.gold)
}
