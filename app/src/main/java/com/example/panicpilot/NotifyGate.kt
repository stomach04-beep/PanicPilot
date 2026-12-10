package com.example.panicpilot

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 通知の関所 — 「いま本当に通知を出せるか」の判定と、出せたかどうかを返す送信（LESSON-181）。
 *
 * === なぜ必要か（実際に起きた事故）===
 * 通知が切られている（アプリの通知OFF・Android 13+ の許可なし・チャンネルOFF）と、
 * notify() は何も言わずに捨てられる。それなのに呼び出し側が「今日は鳴らした」「この出来事は通知済み」
 * を記録すると、通知を戻しても同じ出来事は二度と鳴らない。沈黙監視の時計もリセットされる。
 * PnlSentiment v2.0 で最初に塞ぎ（判定の純関数 isDeliverable はそこから）、2026-10-18 の網羅点検で
 * MacroAlert・HealthBoard・SectorHeatmap・PanicPilot・AirdropRadar・GalaxyBatteryAlert・TransitWatch の
 * 7本に同じ穴が見つかったため、送信まで含めて正本にした（手本は InvestorCalendar の posted）。
 *
 * === 使い方 ===
 *  ・送る:     if (NotifyGate.post(context, id, notification)) { 通知済みを記録 }
 *              ← 戻り値が true のときだけ「通知済み」「回数」「最終通知時刻」を書く
 *  ・前もって: 判定の中で「今日は鳴らした」を書いてしまう作りなら、判定を回す前に
 *              if (!NotifyGate.canPost(context, channelId)) return
 *  ・画面表示: 設定画面の注意書きは blockedReason(...)
 *
 * === 単一の真実の源 ===
 * このファイルの原本は `AndroidStudioProjects\_shared\NotifyGate.kt.template`。
 * 直すときは原本を直す（各アプリで直接編集しない）。lesson_lint.py の SHARED-COPY が原本との違いを見張る。
 */
object NotifyGate {

    /** NotificationManager.IMPORTANCE_NONE と同じ値（判定の純関数に android 依存を持ち込まないため自前で定義） */
    const val IMPORTANCE_NONE = 0

    /** チャンネルがまだ作られていない／取得できないときに渡す番兵 */
    const val IMPORTANCE_UNKNOWN = -1000

    /**
     * 実際に画面に出せる状態かどうか（Android API を使わない純関数。端末なしのユニットテスト用）。
     * @param appEnabled  areNotificationsEnabled() と実行時の許可を両方満たすか
     * @param channelImportance チャンネルの importance（無ければ IMPORTANCE_UNKNOWN）
     */
    fun isDeliverable(appEnabled: Boolean, channelImportance: Int): Boolean {
        if (!appEnabled) return false
        // チャンネルが取れない＝作成前。送る直前に作られるので送信は許す
        if (channelImportance == IMPORTANCE_UNKNOWN) return true
        return channelImportance != IMPORTANCE_NONE
    }

    /** 送れない理由の日本語（設定画面にそのまま出す。送れるときは空文字） */
    fun blockedReason(appEnabled: Boolean, channelImportance: Int): String = when {
        !appEnabled -> "このアプリの通知がOFFになっています（端末の設定でONにしてください）"
        channelImportance == IMPORTANCE_NONE ->
            "通知チャンネル「出動シグナル通知」がOFF（重要度なし）になっています"
        else -> ""
    }

    /**
     * いま通知を表示できる状態かを返す（端末の状態を読んで isDeliverable に渡す）。
     * @param channelId 送る先のチャンネル。null ならチャンネルの確認はしない
     */
    fun canPost(context: Context, channelId: String? = null): Boolean {
        // ① アプリ単位の通知OFF ② Android 13 以降の実行時の許可
        val appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        if (channelId == null) return isDeliverable(appEnabled, IMPORTANCE_UNKNOWN)
        // ③ 送り先のチャンネルが個別に OFF にされていないか
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager?.getNotificationChannel(channelId)
        if (!isDeliverable(appEnabled, channel?.importance ?: IMPORTANCE_UNKNOWN)) return false
        // ④ チャンネルのまとまり（グループ）ごと切られていないか
        val groupId = channel?.group ?: return true
        return manager.getNotificationChannelGroup(groupId)?.isBlocked != true
    }

    /**
     * 通知を送り、実際に出せる状態だったかを返す。
     * false のときは呼び出し側で「通知済み」を記録しないこと（次の回でもう一度試せるように）
     */
    fun post(context: Context, id: Int, notification: Notification): Boolean {
        if (!canPost(context, notification.channelId)) return false
        return try {
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        } catch (e: SecurityException) {
            // 確認のあとで許可が取り消された場合
            false
        }
    }
}
