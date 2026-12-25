package com.example.panicpilot.ui.kit

// 横タブの名前を変えたときに、利用者が並べ替えた順を引き継ぐ共通部品（2026-12-25 作成・APP_RULES.md A9）。
// 原本は AndroidStudioProjects\_shared\TabRename.kt.template。
// TabOrder は「タブの名前の並び」を保存しているので、名前を変えるとそのタブだけ既定の位置に戻る。
// そこで、保存してある並びの中の古い名前を新しい名前に書き換えてから読む。
// TabOrder.kt とは別のファイルにしてある（名前を変えたアプリだけに要る部品なので、全アプリへ配り直さずに済む）。
//
// 使い方：rememberTabOrder の直前に1行置く
//   KeepOrderOfRenamedTabs("main", mapOf("古い名前" to "新しい名前"))
//   val order = rememberTabOrder("main", MAIN_TABS)

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

object TabRename {
    /** 保存してある名前の並びの、古い名前を新しい名前に置き換える（画面にも端末にも触らない計算） */
    fun renamed(saved: List<String>, names: Map<String, String>): List<String> =
        saved.map { names[it] ?: it }.distinct()

    /** 端末に保存してある並びを書き換える。並べ替えていない・もう書き換え済みなら何もしない */
    fun apply(context: Context, screen: String, names: Map<String, String>) {
        val saved = TabOrder.loadRaw(context, screen)
        val next = renamed(saved, names)
        // 保存の形（区切り文字）は TabOrder だけが知っているので、書き込みは TabOrder.save に任せる
        if (next != saved) TabOrder.save(context, screen, next, next.indices.toList())
    }
}

/** 最初に描くときに1回だけ、保存済みの並びの古い名前を新しい名前へ書き換える */
@Composable
fun KeepOrderOfRenamedTabs(screen: String, names: Map<String, String>) {
    val context = LocalContext.current
    remember(screen) { TabRename.apply(context, screen, names) }
}
