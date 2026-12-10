package com.example.panicpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「状態が続いている間は1回だけ」通知の判定を、日々の流れで確かめる（v2.3.7） */
class EpisodeNotifierTest {

    /**
     * 1日分の判定を回し、通知を出そうとしたら true を返す。
     * @param canPost 通知を出せる状態か（false＝通知が切られていて出せない）
     */
    private fun run(
        set: MutableSet<String>, key: String, active: Boolean, day: String, canPost: Boolean = true
    ): Boolean {
        var fired = false
        EpisodeNotifier.episode(set, key, active, day) { fired = true; canPost }
        return fired
    }

    @Test
    fun `通知が切られていて出せなかった回は印を付けず次の回にやり直す`() {
        val set = mutableSetOf<String>()
        assertTrue(run(set, "deep", true, "2026-10-01", canPost = false))
        assertFalse("ep:deep" in set)
        assertTrue(run(set, "deep", true, "2026-10-02", canPost = false))   // 翌日も試す
        assertFalse("ep:deep" in set)
        assertTrue(run(set, "deep", true, "2026-10-03"))                    // 通知を戻した＝鳴る
        assertTrue("ep:deep" in set)
        assertFalse(run(set, "deep", true, "2026-10-04"))                   // 以後は1回だけ
    }

    @Test
    fun `出せないまま状態から外れたら遅れては鳴らない`() {
        val set = mutableSetOf<String>()
        assertTrue(run(set, "fill2", true, "2026-10-01", canPost = false))
        assertFalse(run(set, "fill2", false, "2026-10-02"))   // 水準より上に戻った
        assertTrue(set.isEmpty())
    }

    @Test
    fun `出せなかった回は旧方式の古い印も残して同じ判定をやり直す`() {
        val set = mutableSetOf("deep:2026-07-29")
        assertTrue(run(set, "deep", true, "2026-09-26", canPost = false))
        assertEquals(setOf("deep:2026-07-29"), set)
        assertTrue(run(set, "deep", true, "2026-09-27"))
        assertEquals(setOf("ep:deep"), set)
    }

    @Test
    fun `撤退は出せなかったら印を残しラインを割っている間だけやり直す`() {
        val set = mutableSetOf<String>()
        // 割れた日：通知が切られていて出せなかった
        EpisodeNotifier.settlePending(set, "retreat", active = true, attempted = true, posted = false)
        assertTrue(EpisodeNotifier.shouldRetry(set, "retreat", active = true))
        // 翌日も出せない → 印は残る
        EpisodeNotifier.settlePending(set, "retreat", active = true, attempted = true, posted = false)
        assertEquals(setOf("pend:retreat"), set)
        // 通知を戻した → 出せたので印を外す。以後はやり直さない
        EpisodeNotifier.settlePending(set, "retreat", active = true, attempted = true, posted = true)
        assertFalse(EpisodeNotifier.shouldRetry(set, "retreat", active = true))
        // 試みていない回（すでに通知済み）は何も足さない
        EpisodeNotifier.settlePending(set, "retreat", active = true, attempted = false, posted = false)
        assertTrue(set.isEmpty())
    }

    @Test
    fun `撤退ラインより上に戻ったらやり直しの印を捨てる`() {
        val set = mutableSetOf("pend:retreat", "pend:us_retreat")
        assertFalse(EpisodeNotifier.shouldRetry(set, "retreat", active = false))
        EpisodeNotifier.settlePending(set, "retreat", active = false, attempted = false, posted = false)
        assertEquals(setOf("pend:us_retreat"), set)   // 米国側の印には触らない
    }

    @Test
    fun `点灯が続く間は初日の1回だけ鳴る`() {
        val set = mutableSetOf<String>()
        assertTrue(run(set, "deep", true, "2026-10-01"))
        assertFalse(run(set, "deep", true, "2026-10-02"))
        assertFalse(run(set, "deep", true, "2026-10-05"))
        assertTrue("ep:deep" in set)
    }

    @Test
    fun `消灯してから再点灯したらもう1回鳴る`() {
        val set = mutableSetOf<String>()
        assertTrue(run(set, "deep", true, "2026-10-01"))
        assertFalse(run(set, "deep", false, "2026-10-02"))   // 消灯＝エピソード終了
        assertFalse("ep:deep" in set)
        assertTrue(run(set, "deep", true, "2026-10-03"))     // 再点灯
    }

    @Test
    fun `種類ごとに別々に数える`() {
        val set = mutableSetOf<String>()
        assertTrue(run(set, "fill2", true, "2026-10-01"))
        assertTrue(run(set, "fill3", true, "2026-10-01"))
        assertFalse(run(set, "fill2", true, "2026-10-02"))
        // "deep" と "deep_locked"、"deep" と "us_deep" は前方一致で混ざらない
        assertTrue(run(set, "deep", true, "2026-10-02"))
        assertTrue(run(set, "deep_locked", true, "2026-10-02"))
        assertTrue(run(set, "us_deep", true, "2026-10-02"))
    }

    @Test
    fun `更新直後は旧方式の直近の印を通知済みとみなし二重に鳴らさない`() {
        val set = mutableSetOf("deep:2026-09-24")
        assertFalse(run(set, "deep", true, "2026-09-25"))
        assertTrue("ep:deep" in set)
        assertFalse("旧方式の印は片づく", set.any { it.startsWith("deep:") })
        assertFalse(run(set, "deep", true, "2026-09-26"))
    }

    @Test
    fun `旧方式の古い印は新しい点灯を止めない`() {
        // 実機に残っていた 2026-07-29 の印。2か月後の新しい点灯は鳴らす
        val set = mutableSetOf("deep:2026-07-29")
        assertTrue(run(set, "deep", true, "2026-09-26"))
    }

    @Test
    fun `消灯中は旧方式の印も片づける`() {
        val set = mutableSetOf("deep:2026-07-29", "off_deep:2026-07-30")
        assertFalse(run(set, "deep", false, "2026-09-26"))
        assertEquals(setOf("off_deep:2026-07-30"), set)   // 別の種類の印には触らない
    }
}
