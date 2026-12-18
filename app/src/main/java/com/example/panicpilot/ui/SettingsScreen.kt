package com.example.panicpilot.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.panicpilot.GOLD_TABS
import com.example.panicpilot.JP_TABS
import com.example.panicpilot.MARKET_TABS
import com.example.panicpilot.US_TABS
import com.example.panicpilot.ui.kit.ScreenHeader
import com.example.panicpilot.ui.kit.TabOrderCard

/**
 * 設定画面（2026-12-13 新設）。見出しの歯車から開く1段深い画面（APP_RULES A5）。
 * 中身は4本のタブの列（市場／日本株／米国株／金）の並び順のカードだけ。
 * 押した瞬間に保存され、主画面へ戻るとその並びで出る（共通部品 TabOrder・APP_RULES A9）
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    // 端末の戻る操作でも主画面へ戻す（これが無いとアプリが閉じる）
    BackHandler { onBack() }

    // Scaffold を通さない画面なので、時計・ナビゲーションバーと重ならないよう systemBarsPadding で囲む
    Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
        // 見出し（戻る矢印つき）。下の境目の線は ScreenHeader が引く
        ScreenHeader(title = "設定", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // screen の名前は主画面の rememberTabOrder と同じにする（違うと並びが反映されない）
            TabOrderCard("market", MARKET_TABS, title = "市場のタブの並び順")
            TabOrderCard("jp", JP_TABS, title = "日本株のタブの並び順")
            TabOrderCard("us", US_TABS, title = "米国株のタブの並び順")
            TabOrderCard("gold", GOLD_TABS, title = "金のタブの並び順")
        }
    }
}
