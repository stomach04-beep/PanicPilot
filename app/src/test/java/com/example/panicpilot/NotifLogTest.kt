package com.example.panicpilot

import com.example.panicpilot.data.NotifLog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通知履歴に足すかどうかの判定（LESSON-181 の直しの副作用を抑える）。
 * 通知が切られている間、状態が続く合図は判定のたびに出し直すので、同じ未達を毎回積まないことを確かめる
 */
class NotifLogTest {

    private fun entry(title: String, delivered: Boolean, at: String = "2026-12-10 16:00") =
        NotifLog.Entry(at, title, "本文", delivered)

    @Test
    fun 出せた通知は必ず履歴に足す() {
        val existing = listOf(entry("点灯", delivered = true))
        assertTrue(NotifLog.shouldAppend(existing, entry("点灯", delivered = true)))
        assertTrue(NotifLog.shouldAppend(emptyList(), entry("点灯", delivered = true)))
    }

    @Test
    fun 最初の未達は履歴に足す() {
        assertTrue(NotifLog.shouldAppend(emptyList(), entry("点灯", delivered = false)))
    }

    @Test
    fun 同じ題名の未達が続く間は2件目以降を足さない() {
        // 新しい順。間に別の題名の履歴が挟まっていても、同じ題名の直近が未達なら足さない
        val existing = listOf(
            entry("取得失敗", delivered = false),
            entry("点灯", delivered = false)
        )
        assertFalse(NotifLog.shouldAppend(existing, entry("点灯", delivered = false, at = "2026-12-11 16:00")))
    }

    @Test
    fun 別の題名の未達は別々に1件ずつ残す() {
        val existing = listOf(entry("点灯", delivered = false))
        assertTrue(NotifLog.shouldAppend(existing, entry("2回目の買い増し", delivered = false)))
    }

    @Test
    fun 一度出せた後にまた切られたら新しい未達として足す() {
        val existing = listOf(
            entry("点灯", delivered = true),
            entry("点灯", delivered = false)
        )
        assertTrue(NotifLog.shouldAppend(existing, entry("点灯", delivered = false)))
    }
}
