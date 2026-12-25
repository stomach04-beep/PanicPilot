package com.example.panicpilot

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.panicpilot.data.GoldFetcher
import com.example.panicpilot.data.GoldPlan
import com.example.panicpilot.data.GoldStatus
import com.example.panicpilot.data.MarketFetcher
import com.example.panicpilot.data.MarketFetcherUs
import com.example.panicpilot.data.MarketStatus
import com.example.panicpilot.data.Position
import com.example.panicpilot.data.Storage
import com.example.panicpilot.data.TopixFetcher
import com.example.panicpilot.data.TopixLadderStatus
import com.example.panicpilot.data.UsMarketStatus
import com.example.panicpilot.ui.CrashHistoryScreen
import com.example.panicpilot.ui.EvidenceScreen
import com.example.panicpilot.ui.GoldAllocScreen
import com.example.panicpilot.ui.GoldEvidenceScreen
import com.example.panicpilot.ui.GoldPlanScreen
import com.example.panicpilot.ui.HistoryScreen
import com.example.panicpilot.ui.PlanScreen
import com.example.panicpilot.ui.SignalScreen
import com.example.panicpilot.ui.TrendScreen
import com.example.panicpilot.ui.UsCrashHistoryScreen
import com.example.panicpilot.ui.UsEvidenceScreen
import com.example.panicpilot.ui.UsPlanScreen
import com.example.panicpilot.ui.UsSignalScreen
import com.example.panicpilot.ui.UsTrendScreen
import com.example.panicpilot.ui.SettingsScreen
import com.example.panicpilot.ui.kit.GearButton
import com.example.panicpilot.ui.kit.HeaderAppIcon
import com.example.panicpilot.ui.kit.HeaderBackdrop
import com.example.panicpilot.ui.kit.HeaderDivider
import com.example.panicpilot.ui.kit.ScreenHeader
import com.example.panicpilot.ui.kit.KeepOrderOfRenamedTabs
import com.example.panicpilot.ui.kit.rememberTabOrder
import com.example.panicpilot.ui.kit.TabOrderLongPress
import androidx.compose.ui.res.painterResource
import com.example.panicpilot.ui.theme.PanicPilotTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    // 通知権限のリクエスト（Android 13+）
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            PanicPilotTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }
}

/**
 * 画面に出す取得失敗の理由を作る（2026-12-10 横断点検 B12・APP_RULES H1）。
 * 例外の生の文（英語の e.message）は画面に出さず、型名つきで Log.w にだけ残す。
 * 画面の文は通知と同じ DailyCheckWorker.failReasonJa（日本語の決まった文）を使う＝通知と画面で理由の言い方をそろえる。
 * runCatching は取り消し（CancellationException）まで捕まえるので、それは投げ直して止めを効かせる
 */
private fun screenFailReason(where: String, t: Throwable): String {
    if (t is CancellationException) throw t
    Log.w("MainActivity", "${where}の取得失敗の原文: ${DailyCheckWorker.rawReason(t)}", t)
    // 画面では HTTP の番号も出さない（決まり H1。番号は上の Log.w の原文に残る）
    return DailyCheckWorker.failReasonJa(t, showCode = false)
}

/*
 * 4本のタブの列の名前（既定の並び。番号がそのまま「元の番号」＝AppRoot の when が振り分けに使う番号）。
 * 名前がそのまま並び順の保存の目印になるので、文字（絵文字を含む）を変えない（TabOrder・2026-12-13）
 */
/** 1段目：市場（0=日本 1=米国 2=金） */
val MARKET_TABS = listOf("🇯🇵 日本", "🇺🇸 米国", "🥇 金")
/** 2段目：日本株の機能タブ */
val JP_TABS = listOf("シグナル", "推移", "買い計画", "根拠", "過去局面", "履歴")
/** 2段目：米国株の機能タブ */
val US_TABS = listOf("シグナル", "推移", "買い計画", "根拠", "過去局面", "履歴")
/** 2段目：金の機能タブ */
val GOLD_TABS = listOf("計画", "配分", "根拠")

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // ─── 状態: 保存値をまず表示し、裏で最新を取得（未接続でも最終値が見える教訓） ───
    var status by remember { mutableStateOf<MarketStatus?>(null) }
    var position by remember { mutableStateOf<Position?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    // v2.0: タブを「市場（日本/米国）→ 機能」の2階層に。タブ位置は市場ごとに別々に覚える
    // 2026-12-13：4本のタブの列はそれぞれ並び順を入れ替えられる作り（TabOrder・screen は market/jp/us/gold）。
    // xxOrder は「表示の位置 → 元の番号」。market・xxTab は元の番号のまま持ち、中身の when は元の番号で振り分ける。
    // 開いた直後はそれぞれの列の左端のタブ
    val marketOrder = rememberTabOrder("market", MARKET_TABS)
    // 改名したタブの位置を、利用者が並べ替えた順のまま引き継ぐ（2026-12-25）
    KeepOrderOfRenamedTabs("jp", mapOf("出動" to "買い計画"))
    val jpOrder = rememberTabOrder("jp", JP_TABS)
    // 改名したタブの位置を、利用者が並べ替えた順のまま引き継ぐ（2026-12-25）
    KeepOrderOfRenamedTabs("us", mapOf("出動" to "買い計画"))
    val usOrder = rememberTabOrder("us", US_TABS)
    val goldOrder = rememberTabOrder("gold", GOLD_TABS)
    var market by remember { mutableIntStateOf(marketOrder.first()) }   // 0=日本 1=米国 2=金
    var jpTab by remember { mutableIntStateOf(jpOrder.first()) }
    var usTab by remember { mutableIntStateOf(usOrder.first()) }
    var goldTab by remember { mutableIntStateOf(goldOrder.first()) }
    // 設定画面を開いているか（見出しの歯車で開く1段深い画面。戻ると直前のタブのまま・APP_RULES A5）
    var showSettings by remember { mutableStateOf(false) }
    // 撤退ライン割れの日（null なら通常運用）。設定・解除するのは DailyCheckWorker だけ
    var retreatedAt by remember { mutableStateOf<String?>(null) }

    // ─── 米国市場（v1.9）。日本側と同じ設計を並行で持つ ───
    var usStatus by remember { mutableStateOf<UsMarketStatus?>(null) }
    var usPosition by remember { mutableStateOf<Position?>(null) }
    var usLastError by remember { mutableStateOf<String?>(null) }
    var usRetreatedAt by remember { mutableStateOf<String?>(null) }

    // ─── TOPIX（1306）はしご（v2.2・検証48）。日経レバ用シグナルとは別枠 ───
    var tpxStatus by remember { mutableStateOf<TopixLadderStatus?>(null) }

    // ─── 金スリーブ（v2.3）。点灯シグナルは持たない＝分割の執行と配分の維持だけ ───
    var goldStatus by remember { mutableStateOf<GoldStatus?>(null) }
    var goldPlan by remember { mutableStateOf<GoldPlan?>(null) }

    fun persist() {
        // 通知まわりの記録（通知済みキー・前回の点灯レベル）は画面側では触らず、
        // 読み込んだ値をそのまま書き戻す（消灯通知の判定材料を消さないため）
        val saved = Storage.load(context)
        Storage.save(
            context,
            saved.copy(status = status, position = position,
                       usStatus = usStatus, usPosition = usPosition,
                       tpxStatus = tpxStatus ?: saved.tpxStatus,
                       goldStatus = goldStatus ?: saved.goldStatus,
                       goldPlan = goldPlan)
        )
    }

    fun refresh() {
        if (loading) return
        loading = true
        scope.launch {
            // 日本と米国は独立に取得（片方の失敗がもう片方を殺さない）
            val jpResult = withContext(Dispatchers.IO) {
                runCatching { MarketFetcher.fetch() }
            }
            val usResult = withContext(Dispatchers.IO) {
                runCatching { MarketFetcherUs.fetch() }
            }
            // 1306はしご（失敗しても他を巻き込まない fail-soft）
            val tpxResult = withContext(Dispatchers.IO) {
                runCatching { TopixFetcher.fetch() }
            }
            jpResult.onSuccess {
                status = it
                lastError = null
            }.onFailure { lastError = screenFailReason("日本", it) }
            usResult.onSuccess {
                usStatus = it
                usLastError = null
            }.onFailure { usLastError = screenFailReason("米国", it) }
            // 金ETF（314A）も独立取得。失敗しても他を巻き込まない fail-soft
            val goldResult = withContext(Dispatchers.IO) {
                runCatching { GoldFetcher.fetch() }
            }
            tpxResult.onSuccess { tpxStatus = it }
            goldResult.onSuccess { goldStatus = it }
            if (jpResult.isSuccess || usResult.isSuccess ||
                tpxResult.isSuccess || goldResult.isSuccess) persist()
            loading = false
        }
    }

    // 起動時: 保存値を読み込み→最新取得
    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { Storage.load(context) }
        status = saved.status
        position = saved.position
        retreatedAt = saved.retreatedAt
        usStatus = saved.usStatus
        usPosition = saved.usPosition
        usRetreatedAt = saved.usRetreatedAt
        tpxStatus = saved.tpxStatus
        goldStatus = saved.goldStatus
        goldPlan = saved.goldPlan
        refresh()
    }

    // 設定画面は主画面と入れ替える（状態は AppRoot が持ったままなので、戻るとタブ位置も保たれる）
    if (showSettings) {
        SettingsScreen(onBack = { showSettings = false })
        return
    }

    Scaffold(
        topBar = {
            // 2026-10-23 表示の決まり UiKit: TopAppBar をやめ、背景と同じ色の見出し1段（ScreenHeader）に。
            // TopAppBar が自分でしていたステータスバーぶんの余白は statusBarsPadding で付ける。
            // 読み込み中はタイトルを書き換えず、見出しの下の細い進捗バーで示す
            // 見出しの後ろに Gemini で描いた絵を敷く（2026-11-01 案3-3）。statusBarsPadding は入れ物の側へ移した。
            // 下の2段のタブは UiKit の ScreenTabs でなく自前の TabRow で中身側にあるので、絵の中には入れていない
            // 雄牛の絵が右上の更新・設定ボタンとかぶるので、ボタン2つぶん手前（左）へ寄せる（2026-11-01 ユーザー指示）
            HeaderBackdrop(
                art = painterResource(R.drawable.header_backdrop),
                // ボタンの後ろに敷くぼかしが下のタブへはみ出し、右端の「金」が薄くなるので、見出しの範囲で切る（2026-12-22）
                modifier = Modifier.statusBarsPadding().clipToBounds(),
                artEndPadding = 96.dp,
            ) {
                ScreenHeader(
                    // アプリ名は v2.1 で「Be Greedy」に改名（バフェットの格言
                    // "Be greedy when others are fearful" ＝他人が恐れているときこそ貪欲に）
                    title = "Be Greedy",
                    // 見出しの直下にタブの列が2段あるので、線は2段目のタブの下の1本だけにする
                    divider = false,
                    // 名前の左にアプリアイコン。絵の上に置くので見出し自身の背景は塗らない
                    leading = { HeaderAppIcon(painterResource(R.mipmap.ic_launcher)) },
                    transparent = true,
                    actions = {
                        IconButton(onClick = { refresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "更新")
                        }
                        // 2026-12-13：設定画面（タブの並び順）への入口
                        GearButton(onClick = { showSettings = true })
                    }
                )
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            // ─── 1段目: 市場切替（日本 / 米国） ───
            // 1段目と2段目の間には線を入れない（境目の線は2段目の下だけ）
            // 並べ替えに対応：名前は並べ替えた順に回し、選択・押したときの番号は元の番号（market）で扱う
            // どの段もタブを長押しして、そのまま左右に動かすと並びが入れ替わる（APP_RULES.md A9）。
            // 各タブに slot(表示の位置) を付けて、実際の位置を長押しの部品へ知らせる
            TabOrderLongPress("market", MARKET_TABS) { slot ->
                TabRow(selectedTabIndex = marketOrder.indexOf(market), divider = {}) {
                    marketOrder.forEachIndexed { pos, i ->
                        Tab(selected = market == i, onClick = { market = i }, modifier = slot(pos),
                            text = { Text(MARKET_TABS[i]) })
                    }
                }
            }
            // ─── 2段目: 市場ごとの機能タブ ───
            if (market == 0) {
                TabOrderLongPress("jp", JP_TABS) { slot ->
                    ScrollableTabRow(selectedTabIndex = jpOrder.indexOf(jpTab), edgePadding = 8.dp,
                        divider = { HeaderDivider() }) {   // 見出しの塊と中身の境目の線
                        jpOrder.forEachIndexed { pos, i ->
                            Tab(selected = jpTab == i, onClick = { jpTab = i }, modifier = slot(pos),
                                text = { Text(JP_TABS[i]) })
                        }
                    }
                }
                PullArea(loading, onRefresh = { refresh() }) {
                when (jpTab) {
                    0 -> SignalScreen(status, lastError, tpxStatus, retreatedAt)
                    1 -> TrendScreen(status)
                    2 -> PlanScreen(
                        status = status,
                        position = position,
                        retreatedAt = retreatedAt,
                        onStart = { budget ->
                            val s = status ?: return@PlanScreen
                            val jst = TimeZone.getTimeZone("Asia/Tokyo")
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.JAPAN)
                                .apply { timeZone = jst }.format(Date())
                            position = Position(
                                entryDate = today,
                                baseIndex = s.indexLast,
                                budgetYen = budget
                            )
                            persist()
                        },
                        onFill2 = { position = position?.copy(fill2Done = true); persist() },
                        onFill3 = { position = position?.copy(fill3Done = true); persist() },
                        onClose = { position = null; persist() }
                    )
                    3 -> EvidenceScreen()
                    4 -> CrashHistoryScreen(status)
                    5 -> HistoryScreen()
                }
                } // PullArea の終わり（日本）
            } else if (market == 1) {
                TabOrderLongPress("us", US_TABS) { slot ->
                    ScrollableTabRow(selectedTabIndex = usOrder.indexOf(usTab), edgePadding = 8.dp,
                        divider = { HeaderDivider() }) {   // 見出しの塊と中身の境目の線
                        usOrder.forEachIndexed { pos, i ->
                            Tab(selected = usTab == i, onClick = { usTab = i }, modifier = slot(pos),
                                text = { Text(US_TABS[i]) })
                        }
                    }
                }
                PullArea(loading, onRefresh = { refresh() }) {
                when (usTab) {
                    0 -> UsSignalScreen(usStatus, usRetreatedAt, usLastError)
                    1 -> UsTrendScreen(usStatus)
                    2 -> UsPlanScreen(
                        status = usStatus,
                        position = usPosition,
                        retreatedAt = usRetreatedAt,
                        onStart = { budget ->
                            val s = usStatus ?: return@UsPlanScreen
                            val jst = TimeZone.getTimeZone("Asia/Tokyo")
                            val today = SimpleDateFormat("yyyy-MM-dd", Locale.JAPAN)
                                .apply { timeZone = jst }.format(Date())
                            usPosition = Position(
                                entryDate = today,
                                baseIndex = s.indexLast,
                                budgetYen = budget
                            )
                            persist()
                        },
                        onFill2 = { usPosition = usPosition?.copy(fill2Done = true); persist() },
                        onFill3 = { usPosition = usPosition?.copy(fill3Done = true); persist() },
                        onClose = { usPosition = null; persist() }
                    )
                    3 -> UsEvidenceScreen()
                    4 -> UsCrashHistoryScreen(usStatus)
                    5 -> HistoryScreen()   // 履歴は日米共通（全通知を1つのログに記録している）
                }
                } // PullArea の終わり（米国）
            } else {
                // ─── 金スリーブ（v2.3）───
                // 日米と違い「シグナル」タブが無い。金のタイミングルールは24本総当たり＋
                // プラセボ検定で全部棄却されたので、当てにいく画面をあえて作っていない
                TabOrderLongPress("gold", GOLD_TABS) { slot ->
                    ScrollableTabRow(selectedTabIndex = goldOrder.indexOf(goldTab), edgePadding = 8.dp,
                        divider = { HeaderDivider() }) {   // 見出しの塊と中身の境目の線
                        goldOrder.forEachIndexed { pos, i ->
                            Tab(selected = goldTab == i, onClick = { goldTab = i }, modifier = slot(pos),
                                text = { Text(GOLD_TABS[i]) })
                        }
                    }
                }
                PullArea(loading, onRefresh = { refresh() }) {
                when (goldTab) {
                    0 -> GoldPlanScreen(
                        status = goldStatus,
                        plan = goldPlan,
                        onStart = { target, months ->
                            goldPlan = GoldPlan(
                                startDate = GoldPlan.todayJst(),
                                targetYen = target,
                                months = months
                            )
                            persist()
                        },
                        onBuyDone = { amount ->
                            goldPlan = goldPlan?.let {
                                it.copy(
                                    doneCount = (it.doneCount + 1).coerceAtMost(it.months),
                                    investedYen = it.investedYen + amount,
                                    // 買った分は保有額にも足しておく（配分タブの手入力を減らす）
                                    holdingYen = it.holdingYen + amount
                                )
                            }
                            persist()
                        },
                        onReset = { goldPlan = null; persist() }
                    )
                    1 -> GoldAllocScreen(
                        plan = goldPlan,
                        onUpdateAmounts = { risk, hold ->
                            goldPlan = goldPlan?.copy(riskAssetYen = risk, holdingYen = hold)
                                ?: GoldPlan(
                                    startDate = GoldPlan.todayJst(),
                                    targetYen = 0L, months = GoldPlan.MONTHS_MAX,
                                    riskAssetYen = risk, holdingYen = hold
                                )
                            persist()
                        }
                    )
                    2 -> GoldEvidenceScreen()
                }
                } // PullArea の終わり（金）
            }
        }
    }
}

/**
 * 2026-11-29 v2.3.21：タブの中身を下に引いて更新（UI_REFERENCE 39章の14・標準の PullToRefreshBox）。
 * 呼ぶのは右上の更新ボタンと同じ refresh()（日本・米国・1306・金をまとめて取り直す。取得中は何もしない）。
 * 上から降りる輪は「引いたとき」だけ出す（起動時の自動取得は従来どおり見出し下の細い帯だけ）。
 * 各タブの中身は縦にスクロールできる列なので、どのタブでも上端から引ける
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullArea(loading: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(loading) { if (!loading) pulled = false }
    PullToRefreshBox(
        isRefreshing = pulled && loading,
        onRefresh = { if (!loading) { pulled = true; onRefresh() } },
        modifier = Modifier.fillMaxSize()
    ) {
        content()
    }
}
