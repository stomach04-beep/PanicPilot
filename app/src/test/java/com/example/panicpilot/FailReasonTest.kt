package com.example.panicpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 取得失敗の通知に入れる理由を日本語にする（v2.3.20）。
 * 通知に英単語が出ないこと（HTTP と数字だけは可）を確かめる
 */
class FailReasonTest {

    /** HTTP を除いて英字が1文字も無いか */
    private fun assertNoEnglish(s: String) {
        assertFalse("英字が残っている: $s", s.replace("HTTP", "").any { it in 'A'..'Z' || it in 'a'..'z' })
        assertTrue("100字を超えた: $s", s.length <= 100)
    }

    @Test
    fun 時間切れは日本語になる() {
        val r = DailyCheckWorker.failReasonJa(SocketTimeoutException("timeout"))
        assertEquals("時間切れ（相手の応答が遅い）", r)
        assertNoEnglish(r)
    }

    @Test
    fun 住所を引けないのは日本語になる() {
        val r = DailyCheckWorker.failReasonJa(UnknownHostException("query1.finance.yahoo.com"))
        assertEquals("接続できない（ネットが切れているか、住所を引けない）", r)
        assertNoEnglish(r)
    }

    @Test
    fun その他の通信エラーは日本語になる() {
        val r = DailyCheckWorker.failReasonJa(IOException("Connection reset"))
        assertEquals("接続できない（ネットか相手のサーバーの不調）", r)
        assertNoEnglish(r)
    }

    @Test
    fun 再試行の束は先頭の日本語を残して中身から分類する() {
        // YahooChart.httpGet が投げる実際の形
        val e = IllegalStateException("3回とも失敗 [SocketTimeoutException: timeout / SocketTimeoutException: timeout / HTTP 429]")
        val r = DailyCheckWorker.failReasonJa(e)
        assertEquals("3回とも失敗：時間切れ（相手の応答が遅い）", r)
        assertNoEnglish(r)
    }

    @Test
    fun HTTPの応答コードは番号を残す() {
        val r = DailyCheckWorker.failReasonJa(IllegalStateException("HTTP 404: https://example.com/data.js"))
        assertEquals("相手のサーバーの応答が異常（HTTP 404）", r)
        assertNoEnglish(r)
    }

    @Test
    fun causeの連鎖もたどる() {
        val r = DailyCheckWorker.failReasonJa(RuntimeException("wrap", SocketTimeoutException("Read timed out")))
        assertEquals("時間切れ（相手の応答が遅い）", r)
    }

    @Test
    fun 英字を含む先頭は付けずに形の異常と分類する() {
        val r = DailyCheckWorker.failReasonJa(IllegalArgumentException("S&P500の行数不足: 120行（ソース障害の可能性）"))
        assertEquals("データの形が想定と違う（形式が変わった可能性）", r)
        assertNoEnglish(r)
    }

    @Test
    fun 分類できないものは想定外() {
        val r = DailyCheckWorker.failReasonJa(IllegalStateException("something odd"))
        assertEquals("想定外のエラー（詳しくはログ）", r)
        assertNoEnglish(r)
    }

    /**
     * 画面の経路（MainActivity.screenFailReason → failReasonJa）でも、
     * 未知の英語の例外は生の文を一切含まず、決まった日本語の文になる（2026-12-10 B12・APP_RULES H1）
     */
    @Test
    fun 画面向け_未知の英語の例外は生の文を含まない決まった文() {
        val raw = "Unexpected token at offset 42 in payload"
        val r = DailyCheckWorker.failReasonJa(IllegalStateException(raw))
        assertEquals("想定外のエラー（詳しくはログ）", r)
        assertFalse("生の文が混ざっている: $r", r.contains(raw))
        assertFalse("型名が混ざっている: $r", r.contains("IllegalStateException"))
        assertNoEnglish(r)
    }

    /** message が null の Error（Exception でない Throwable）でも決まった文になる */
    @Test
    fun 画面向け_messageの無いErrorも決まった文() {
        val r = DailyCheckWorker.failReasonJa(StackOverflowError())
        assertEquals("想定外のエラー（詳しくはログ）", r)
        assertNoEnglish(r)
    }

    /** 画面向け（showCode=false）は HTTP の番号を出さない（APP_RULES H1「エラー番号は画面に出さない」） */
    @Test
    fun 画面向け_HTTPの番号は出さない() {
        val r = DailyCheckWorker.failReasonJa(IllegalStateException("3回とも失敗 [HTTP 429]"), showCode = false)
        assertEquals("3回とも失敗：相手のサーバーの応答が異常", r)
        assertFalse("番号が混ざっている: $r", r.contains("429") || r.contains("HTTP"))
    }
}
