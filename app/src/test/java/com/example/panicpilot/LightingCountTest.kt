package com.example.panicpilot

import com.example.panicpilot.data.HistoryPoint
import com.example.panicpilot.data.LightingCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 点灯の数え方（D1225-01）の試験。実際の2026年10〜12月の並びを小さくした見本で確かめる */
class LightingCountTest {

    // 52週高値比だけで点灯を作る（5日リターンと騰落レシオは点灯しない値）
    private fun day(dd: Double, ret5: Double = 0.0) = HistoryPoint("d", dd, ret5, 100.0)

    @Test
    fun 記録が空や今日が消灯なら判定しない() {
        assertNull(LightingCount.isNewLighting(emptyList()))
        assertNull(LightingCount.isNewLighting(listOf(day(-0.16), day(-0.12))))
    }

    @Test
    fun 前の点灯が記録に無ければ新しい1回() {
        assertEquals(true, LightingCount.isNewLighting(listOf(day(-0.05), day(-0.12), day(-0.16))))
        // 記録の最初からずっと点灯していても、前の点灯が見えないので新しい1回
        assertEquals(true, LightingCount.isNewLighting(listOf(day(-0.16), day(-0.17))))
    }

    @Test
    fun 線の際で1日だけ消えて点き直したら続き() {
        // 2026-12-03 に -14.9% で消灯 → 12-04 に -17.2% で再点灯
        val h = listOf(day(-0.05), day(-0.156), day(-0.20), day(-0.149), day(-0.172))
        assertEquals(false, LightingCount.isNewLighting(h))
    }

    @Test
    fun マイナス10パーセントより上に戻ってから点いたら新しい1回() {
        // 2026-10-15 に5日-8%で点灯 → 10-16 に -9.7% で消灯 → 11-05 に -15.6% で点灯
        val h = listOf(day(-0.05), day(-0.11, ret5 = -0.08), day(-0.097), day(-0.12), day(-0.156))
        assertEquals(true, LightingCount.isNewLighting(h))
    }

    @Test
    fun ちょうどマイナス10パーセントは戻ったと数えない() {
        val h = listOf(day(-0.16), day(-0.10), day(-0.16))
        assertEquals(false, LightingCount.isNewLighting(h))
    }

    @Test
    fun 続きの点灯が何日続いても続きのまま() {
        val h = listOf(day(-0.16), day(-0.149), day(-0.16), day(-0.17), day(-0.18))
        assertEquals(false, LightingCount.isNewLighting(h))
    }
}
