package com.example.panicpilot.pcscreen

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.panicpilot.ui.kit.TabOrder
import com.example.panicpilot.ui.kit.TabRename
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** タブの名前を変えても、利用者が並べ替えた順が残るか（TabRename・2026-12-25） */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TabRenameTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val names = mapOf("出動" to "買い計画")

    @Test
    fun 並べ替えた位置が残る() {
        TabOrder.save(context, "t", listOf("A", "B", "出動"), listOf(2, 1, 0))
        TabRename.apply(context, "t", names)
        assertEquals(listOf(2, 1, 0), TabOrder.load(context, "t", listOf("A", "B", "買い計画")))
        // 2回目は何も変えない
        TabRename.apply(context, "t", names)
        assertEquals(listOf("買い計画", "B", "A"), TabOrder.loadRaw(context, "t"))
    }

    @Test
    fun 並べ替えていなければ何も保存しない() {
        TabRename.apply(context, "none", names)
        assertFalse(TabOrder.prefs(context).contains("none"))
    }
}
