package com.example.panicpilot.pcscreen

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.panicpilot.DailyCheckWorker
import com.example.panicpilot.MainActivity
import com.example.panicpilot.data.NotifLog
import com.example.panicpilot.data.Storage
import com.example.panicpilot.data.UsCrashHistoryData
import com.example.panicpilot.ui.CrashHistoryScreen
import com.example.panicpilot.ui.EvidenceScreen
import com.example.panicpilot.ui.GoldAllocScreen
import com.example.panicpilot.ui.GoldEvidenceScreen
import com.example.panicpilot.ui.GoldPlanScreen
import com.example.panicpilot.ui.HistoryScreen
import com.example.panicpilot.ui.PlanScreen
import com.example.panicpilot.ui.SettingsScreen
import com.example.panicpilot.ui.SignalScreen
import com.example.panicpilot.ui.TrendScreen
import com.example.panicpilot.ui.UsCrashHistoryScreen
import com.example.panicpilot.ui.UsEvidenceScreen
import com.example.panicpilot.ui.UsPlanScreen
import com.example.panicpilot.ui.UsSignalScreen
import com.example.panicpilot.ui.UsTrendScreen
import com.example.panicpilot.ui.theme.PanicPilotTheme
import com.example.panicpilot.ui.theme.ThemePrefs
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PC 上の画面試験（2026-12-22）。指数・価格・金額は架空（PcSample）。
 *  ・各タブの中身は画面の関数に見本を渡して描く（明暗×文字3段）。
 *  ・見出し・2段のタブ・歯車は本物の MainActivity で描く（暗い表示だけ。本物は暗い表示に固定されている）。
 *    取得係4つは差し替え、Application も素の物にして、通信・予約・通知をさせない。
 * 試験に入っていない物：短い知らせ（Toast）・システムの画面（通知の許可・電池の除外）・本物の通信と通知・ボタンの先の処理。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [36], application = Application::class, qualifiers = "ja-rJP-w360dp-h780dp-xxhdpi",
    shadows = [FakeJp::class, FakeUs::class, FakeTopix::class, FakeGold::class],
)
class PcScreenTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** 明暗 × 文字の大きさ（1.15 は利用者のスマホ、1.3 は余裕を見た大きめ） */
    private data class Look(val dark: Boolean, val scale: Float) {
        val tag get() = (if (dark) "dark" else "light") + "_" + (scale * 100).toInt()
    }

    private val looks = listOf(false, true).flatMap { d -> listOf(1.0f, 1.15f, 1.3f).map { Look(d, it) } }

    /** 分かっていて許す疑い（「画面名 疑い」か「* 疑い」）。増やすときは理由を書く */
    private val allowed: Set<String> = setOf(
        // 横に送れるタブの列で画面の外に出た2つのタブ名（幅がつぶれた四角どうしが重なる）。画像では重なっていない
        "crash_episode OVERLAP「2026-07」「2026-03」",
        // 明るい表示だけで出る緑の文字（2.9）。画面に直書きされた緑で、本物のアプリは暗い表示に固定されていて出ない。
        // 色は勝手に変えず、気づきとして報告する
        "us_crash PALE「VIX≥30 ＝ 確信度高（満額）の局面」2.9",
        "us_crash_open PALE「VIX≥30 ＝ 確信度高（満額）の局面」2.9",
    )

    @Before
    fun prepare() {
        PcScreenKit.catchUpClock()
        FakeNet.fail = null
        // 二重の備え：差し替えをすり抜けた通信があっても、空いた宛先で失敗させる
        listOf("http", "https").forEach { System.setProperty("$it.proxyHost", "127.0.0.1"); System.setProperty("$it.proxyPort", "9") }
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        exempted(true)
    }

    private fun exempted(v: Boolean) =
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, v)

    // ---- 撮って調べる ----

    private fun check(screen: String, look: Look, mustShow: List<String>): List<String> {
        val bitmap = PcScreenKit.capture(rule)
        // 先に撮る（狙った文字が無くて止まったときも、何が出ていたかを画像で見られる）
        PcScreenKit.save(bitmap, "${screen}_${look.tag}")
        PcScreenKit.requireTexts(rule, *mustShow.toTypedArray())
        assertTrue("文字を1つも調べていない：$screen ${look.tag}", PcScreenKit.textCount(rule) > 0)
        val bad = PcScreenKit.problems(rule, bitmap) + brokenNumbers()
        bitmap.recycle()
        println("PCTEXT ${screen}_${look.tag} 疑い=$bad")
        return bad.map { b -> "${screen}_${look.tag} $b" }
    }

    private fun setup(look: Look, tall: Int) {
        RuntimeEnvironment.setQualifiers("+h${tall}dp")
        RuntimeEnvironment.setFontScale(look.scale)
    }

    /** 画面の関数に見本を渡して描く */
    private fun shoot(
        screen: String, mustShow: List<String>, tall: Int = 780, navigate: () -> Unit = {}, content: @Composable () -> Unit,
    ): List<String> = looks.flatMap { look ->
        setup(look, tall)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                a.setContent {
                    PanicPilotTheme(themeMode = if (look.dark) ThemePrefs.MODE_DARK else ThemePrefs.MODE_LIGHT) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Box(Modifier.fillMaxSize().systemBarsPadding()) { content() }
                        }
                    }
                }
            }
            rule.waitForIdle()
            navigate()
            rule.waitForIdle()
            check(screen, look, mustShow)
        }
    }

    /** 本物の MainActivity を起動して描く（暗い表示だけ） */
    private fun shootApp(screen: String, mustShow: List<String>, waitFor: String, tall: Int = 780, navigate: () -> Unit = {}): List<String> =
        looks.filter { it.dark }.flatMap { look ->
            setup(look, tall)
            ActivityScenario.launch(MainActivity::class.java).use {
                waitText(waitFor)
                navigate()
                rule.waitForIdle()
                check(screen, look, mustShow)
            }
        }

    private fun waitText(text: String) = rule.waitUntil(10_000) {
        rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** 数字の途中・数字と単位の間で行が折れている文字（共通の判定 CUT・SPLIT では見つからない） */
    private fun brokenNumbers(skip: (SemanticsNode) -> Boolean = { false }): List<String> {
        val found = mutableListOf<String>()
        PcScreenKit.eachText(rule, skip) { _, r ->
            val t = r.layoutInput.text.text
            val broken = (0 until r.lineCount - 1).any { line ->
                val end = r.getLineEnd(line)
                // 長い説明文（60字超）の「1／件」は読めるので見ない。桁の途中（「12,3／45」）は長さに関係なく拾う
                val tail = if (t.length > 60) NUM_DIGIT else NUM_TAIL
                end in 1 until t.length && t[end - 1] in NUM_HEAD && t[end] in tail
            }
            if (broken) found += "NUMBREAK「$t」"
        }
        return found
    }

    private fun assertClean(all: List<String>) {
        val bad = all.filter {
            val screen = it.substringBefore(' ').replace(Regex("_(dark|light)_\\d+$"), "")
            val rest = it.substringAfter(' ')
            "* $rest" !in allowed && "$screen $rest" !in allowed
        }
        assertTrue("文字の欠け・読めない色の疑い：\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    private val placed = SemanticsMatcher("画面に置かれている") { it.layoutInfo.isPlaced }

    private fun nodes(text: String, sub: Boolean = false) = rule.onAllNodesWithText(text, substring = sub).filter(placed)

    private fun tap(text: String, sub: Boolean = false) {
        val node = nodes(text, sub).onFirst()
        runCatching { node.performScrollTo() }
        node.performClick()
        rule.waitForIdle()
    }

    /** 「根拠を見る」を全部開く（開くと頭の印が ⓘ から ▾ に変わるので、ⓘ が無くなるまで押す） */
    private fun openAll() {
        val n = nodes("ⓘ 根拠を見る")
        var left = n.fetchSemanticsNodes().size
        check(left > 0) { "開ける説明が無い" }
        while (left > 0) {
            runCatching { n[0].performScrollTo() }
            n[0].performClick()
            rule.waitForIdle()
            left--
        }
    }

    /** 入力欄を書き換える */
    private fun type(index: Int, text: String) {
        rule.onAllNodes(hasSetTextAction())[index].performTextReplacement(text)
        rule.waitForIdle()
    }

    private val failText get() = "日本：" + DailyCheckWorker.failReasonJa(SocketTimeoutException("timeout"), showCode = false)

    // ---- 日本株：シグナル ----

    @Test
    fun signal_states() = assertClean(
        shoot("signal_calm", listOf("😴 待機", "確信度 高", "1306はしご：平常"), tall = 1700) { SignalScreen(PcSample.calm, null, PcSample.tpxCalm) } +
            shoot("signal_strong", listOf("🚨 出動", "タイムアウト", "✅到達"), tall = 1900) { SignalScreen(PcSample.strong, null, PcSample.tpxTimeout) } +
            shoot("signal_weak", listOf("⏳ 二番底待ち", "時計進行中"), tall = 1900) { SignalScreen(PcSample.weak, null, PcSample.tpxRunning) }
    )

    @Test
    fun signal_edge() = assertClean(
        shoot("signal_retreat", listOf("⛔ 点灯中だが出動禁止"), tall = 2000) { SignalScreen(PcSample.retreat, null, PcSample.tpxTimeout, "2025-12-15") } +
            shoot("signal_missing", listOf("取得不可", "1306のデータ未取得"), tall = 1600) { SignalScreen(PcSample.missing, null, null) } +
            shoot("signal_loading", listOf("取得しています")) { SignalScreen(null, null) } +
            shoot("signal_error", listOf("取得に失敗しました", "時間切れ")) { SignalScreen(null, failText) }
    )

    /** 「根拠を見る」を全部開いたところ */
    @Test
    fun signal_open() = assertClean(
        shoot("signal_open", listOf("検証167", "検証48 E60"), tall = 2900, navigate = { openAll() }) { SignalScreen(PcSample.strong, null, PcSample.tpxRunning) }
    )

    // ---- 日本株：推移・出動 ----

    @Test
    fun trend() = assertClean(
        shoot("trend", listOf("最新 ", "期間: "), tall = 1100) { TrendScreen(PcSample.strong) } +
            shoot("trend_empty", listOf("推移データがまだありません")) { TrendScreen(null) } +
            // 長押ししたまま（なぞっている最中の見出し）
            shoot("trend_scrub", listOf("日経平均 5日間"), tall = 1100, navigate = {
                rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.55f, 260.dp.toPx())); advanceEventTime(1_000); moveBy(androidx.compose.ui.geometry.Offset(3f, 0f)) }
            }) { TrendScreen(PcSample.strong) }
    )

    @Composable
    private fun Plan(status: com.example.panicpilot.data.MarketStatus?, pos: com.example.panicpilot.data.Position? = null, retreatedAt: String? = null) =
        PlanScreen(status, pos, retreatedAt, {}, {}, {}, {})

    @Test
    fun plan_builder() = assertClean(
        shoot("plan_builder", listOf("出動計画をつくる", "① を実行した"), tall = 1400) { Plan(PcSample.calm) } +
            shoot("plan_builder_long", listOf("億円"), tall = 1400, navigate = { type(0, "999999") }) { Plan(PcSample.calm) } +
            shoot("plan_nodata", listOf("出動計画をつくる"), tall = 1100) { Plan(null) } +
            shoot("plan_locked", listOf("撤退ロック中"), tall = 1600) { Plan(PcSample.retreat, retreatedAt = "2025-12-15") }
    )

    @Test
    fun plan_position() = assertClean(
        shoot("plan_position", listOf("出動中のポジション", "水準到達"), tall = 1100) { Plan(PcSample.strong, PcSample.posJp) } +
            shoot("plan_position_recovered", listOf("高値圏まで回復しました", "未到達"), tall = 1100) { Plan(PcSample.calm, PcSample.posJpSmall) } +
            shoot("plan_position_retreat", listOf("撤退シグナル点灯中"), tall = 1400) { Plan(PcSample.retreat, PcSample.posJp, "2025-12-15") }
    )

    // ---- 日本株：根拠・過去局面・履歴 ----

    @Test
    fun evidence() = assertClean(shoot("evidence", listOf("このアプリのルールの根拠", "テスト通知を出す"), tall = 3400) { EvidenceScreen() })

    @Test
    fun crash() = assertClean(
        shoot("crash_summary", listOf("回のまとめ", "この表の限界"), tall = 1900) { CrashHistoryScreen(PcSample.strong) } +
            shoot("crash_episode", listOf("2025-03-31 関税ショック"), tall = 1900, navigate = { tap("関税ショック") }) { CrashHistoryScreen(PcSample.strong) } +
            // 成績がまだ出そろっていない局面（値なし「—」）
            shoot("crash_latest", listOf("2026-07"), tall = 1900, navigate = { tap("2026-07") }) { CrashHistoryScreen(null) }
    )

    @Test
    fun history_empty() {
        exempted(false)
        assertClean(shoot("history_empty", listOf("未除外です", "まだ通知はありません"), tall = 1200, navigate = { waitText("まだ通知はありません") }) { HistoryScreen() })
    }

    @Test
    fun history_full() {
        PcSample.notifications.forEach { NotifLog.append(context, it) }
        assertClean(shoot("history_full", listOf("除外済みです", "未達"), tall = 1800, navigate = { waitText("未達") }) { HistoryScreen() })
    }

    // ---- 米国株 ----

    @Test
    fun us_signal() = assertClean(
        shoot("us_signal_calm", listOf("待機"), tall = 1700) { UsSignalScreen(PcSample.usCalm, null, null) } +
            shoot("us_signal_strong", listOf("出動"), tall = 1700) { UsSignalScreen(PcSample.usStrong, null, null) } +
            shoot("us_signal_retreat", listOf("出動禁止"), tall = 1800) { UsSignalScreen(PcSample.usRetreat, "2025-12-15", null) } +
            shoot("us_signal_missing", listOf("取得不可"), tall = 1600) { UsSignalScreen(PcSample.usMissing, null, null) } +
            shoot("us_signal_error", listOf("取得に失敗しました")) { UsSignalScreen(null, null, failText.replace("日本", "米国")) }
    )

    @Test
    fun us_signal_open() = assertClean(
        shoot("us_signal_open", listOf("米国"), tall = 2400, navigate = { openAll() }) { UsSignalScreen(PcSample.usStrong, null, null) }
    )

    @Test
    fun us_trend() = assertClean(
        shoot("us_trend", listOf("最新 "), tall = 1100) { UsTrendScreen(PcSample.usStrong) } +
            shoot("us_trend_empty", listOf("推移データがまだありません")) { UsTrendScreen(null) }
    )

    @Composable
    private fun UsPlan(status: com.example.panicpilot.data.UsMarketStatus?, pos: com.example.panicpilot.data.Position? = null, retreatedAt: String? = null) =
        UsPlanScreen(status, pos, retreatedAt, {}, {}, {}, {})

    @Test
    fun us_plan() = assertClean(
        shoot("us_plan_builder", listOf("出動計画をつくる（SPXL）"), tall = 1400) { UsPlan(PcSample.usCalm) } +
            shoot("us_plan_long", listOf("億円"), tall = 1400, navigate = { type(0, "999999") }) { UsPlan(PcSample.usStrong) } +
            shoot("us_plan_locked", listOf("撤退ロック中"), tall = 1600) { UsPlan(PcSample.usRetreat, retreatedAt = "2025-12-15") } +
            shoot("us_plan_position", listOf("出動中のポジション（米国）"), tall = 1200) { UsPlan(PcSample.usStrong, PcSample.posUs) } +
            shoot("us_plan_position_recovered", listOf("出口シグナル点灯中"), tall = 1300) { UsPlan(PcSample.usCalm, PcSample.posUs) } +
            shoot("us_plan_position_retreat", listOf("撤退シグナル点灯中"), tall = 1400) { UsPlan(PcSample.usRetreat, PcSample.posUs, "2025-12-15") }
    )

    @Test
    fun us_evidence() = assertClean(shoot("us_evidence", listOf("検証"), tall = 3000) { UsEvidenceScreen() })

    @Test
    fun us_crash() {
        val eps = UsCrashHistoryData.episodes
        assertClean(
            shoot("us_crash", listOf("過去の点灯局面"), tall = 2200) { UsCrashHistoryScreen(PcSample.usStrong) } +
                // 名前の一番長い局面と、値の欠けがある最新の局面を開いたところ
                shoot("us_crash_open", listOf("SPXL(3倍)"), tall = 2600, navigate = { tap(eps.maxBy { it.name.length }.name, sub = true) }) {
                    UsCrashHistoryScreen(PcSample.usStrong)
                }
        )
    }

    // ---- 金 ----

    @Composable
    private fun GoldScreen(status: com.example.panicpilot.data.GoldStatus?, plan: com.example.panicpilot.data.GoldPlan?) =
        GoldPlanScreen(status, plan, { _, _ -> }, {}, {})

    @Test
    fun gold_plan() = assertClean(
        shoot("gold_setup", listOf("分割購入をはじめる", "取得中またはデータなし"), tall = 1100) { GoldScreen(null, null) } +
            shoot("gold_due", listOf("今日やること", "4回目を買った"), tall = 1200) { GoldScreen(PcSample.gold, PcSample.goldDue) } +
            shoot("gold_wait", listOf("次の購入予定"), tall = 1200) { GoldScreen(PcSample.gold, PcSample.goldWait) } +
            shoot("gold_done", listOf("分割購入は完了しました"), tall = 1200) { GoldScreen(PcSample.gold, PcSample.goldDone) }
    )

    @Test
    fun gold_alloc() = assertClean(
        shoot("gold_alloc_empty", listOf("いまの金額を入れる"), tall = 1200) { GoldAllocScreen(null) { _, _ -> } } +
            shoot("gold_alloc_below", listOf("下限割れ"), tall = 1400) { GoldAllocScreen(PcSample.goldDue) { _, _ -> } } +
            shoot("gold_alloc_in", listOf("バンドの中です"), tall = 1400) { GoldAllocScreen(PcSample.goldWait) { _, _ -> } } +
            shoot("gold_alloc_above", listOf("上限超え"), tall = 1400) { GoldAllocScreen(PcSample.goldDone) { _, _ -> } }
    )

    @Test
    fun gold_evidence() = assertClean(shoot("gold_evidence", listOf("検証"), tall = 2800) { GoldEvidenceScreen() })

    // ---- 設定・本物のアプリ（見出しと2段のタブ） ----

    @Test
    fun settings() = assertClean(shoot("settings", listOf("市場のタブの並び順", "金のタブの並び順"), tall = 2000) { SettingsScreen {} })

    @Test
    fun app_tabs() {
        assertClean(
            shootApp("app_jp", listOf("Be Greedy", "シグナル", "🚨 出動"), "🚨 出動") +
                shootApp("app_us", listOf("Be Greedy", "米国"), "🚨 出動") { tap("米国", sub = true) } +
                shootApp("app_gold", listOf("金スリーブの積み上げ"), "🚨 出動", tall = 1300) { tap("金", sub = true) } +
                shootApp("app_history", listOf("電池最適化の除外"), "🚨 出動", tall = 1300) { tap("履歴"); waitText("まだ通知はありません") } +
                shootApp("app_settings", listOf("市場のタブの並び順"), "🚨 出動") {
                    rule.onNodeWithContentDescription("設定").performClick(); rule.waitForIdle()
                }
        )
    }

    /** 保存が無く、取得にも失敗したところ */
    @Test
    fun app_fetch_error() {
        FakeNet.fail = SocketTimeoutException("timeout")
        assertClean(shootApp("app_error", listOf("取得に失敗しました", "時間切れ"), "取得に失敗しました"))
        assertEquals("失敗した取得は保存しない", null, Storage.load(context).status)
    }

    // ---- 字体 ----

    @Test
    fun uses_phone_font() = assertEquals(emptyList<String>(), PcScreenKit.phoneFontProblems())

    // ---- 陽性対照：わざと壊した見本を見つけられるか、正しい見本を見逃してよいか ----

    @Test
    fun control_finds_broken_texts() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    Column(Modifier.background(Color.White)) {
                        Text("ソーシャル", Modifier.width(40.dp), fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("256件", Modifier.width(30.dp), fontSize = 14.sp)
                        Text("横に切れる金額", Modifier.width(60.dp), fontSize = 14.sp, softWrap = false)
                        Text("下が切れる文字", Modifier.height(8.dp), fontSize = 14.sp)
                        Text("地に溶けた文字", color = Color(0xFFE0E0E0), fontSize = 14.sp)
                        Text("▲+1,234,567円", Modifier.width(50.dp), fontSize = 14.sp)
                        // 重ねて置く箱に2行を入れた見本（縦に並べる枠を忘れた形）
                        Box { Text("重なる上の行", fontSize = 14.sp); Text("重なる下の行", fontSize = 14.sp) }
                        // 正しい見本。これが当たったら見つけすぎ
                        Text("正しい1行", fontSize = 14.sp)
                        Text("累計の説明 12,345円", Modifier.width(90.dp), fontSize = 14.sp)
                    }
                }
            }
            rule.waitForIdle()
            val bitmap = PcScreenKit.capture(rule)
            PcScreenKit.save(bitmap, "control")
            val found = (PcScreenKit.problems(rule, bitmap) + brokenNumbers()).map { it.substringBefore("」") + "」" }.sorted()
            println("PCCONTROL $found")
            assertEquals(
                listOf("CUT「ソーシャル」", "CUT「下が切れる文字」", "CUT「横に切れる金額」", "NUMBREAK「256件」", "NUMBREAK「▲+1,234,567円」",
                    "OVERLAP「重なる上の行」", "PALE「地に溶けた文字」", "SPLIT「256件」").sorted(),
                found.filterNot { it == "PALE「下が切れる文字」" },
            )
        }
    }

    private companion object {
        /** 行の最後がこの字で、次の行の頭が NUM_TAIL なら、数字の途中で折れている */
        val NUM_HEAD = "0123456789,.▲▼+-−±".toSet()
        val NUM_DIGIT = "0123456789,.".toSet()
        val NUM_TAIL = "0123456789,.円%％件本日回票億倍pt銘分時".toSet()
    }
}
