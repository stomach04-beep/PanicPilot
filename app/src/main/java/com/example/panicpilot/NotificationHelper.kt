package com.example.panicpilot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.example.panicpilot.data.NotifLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 通知まわり。チャンネルIDはバージョン付き
 * （設定を変えたいときは _v2 に上げて作り直す既知の教訓）
 */
object NotificationHelper {

    private const val CHANNEL_ID = "panic_signal_v1"

    fun createChannel(context: Context) {
        val ch = NotificationChannel(
            CHANNEL_ID,
            "出動シグナル通知",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "パニック買いの点灯・買い増し・出口の通知"
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(ch)
    }

    /**
     * 通知を出し、実際に出せたかを返す（LESSON-181）。
     * 出せるかの判定は NotifyGate に寄せてある（許可・アプリの通知OFF・チャンネルOFF・グループOFF）。
     * 戻り値が false のとき、呼び出し元は「通知済み」の印を付けないこと
     * （付けると、通知を戻しても同じ合図が二度と鳴らない）。
     *
     * 出せても出せなくても通知履歴（NotifLog）に残すので、出せなかったことに後から気づける。
     * 出せない間は呼び出し元が判定のたびに出し直すが、同じ題名の未達は NotifLog 側で1件にまとめる
     * （履歴が毎日増え続けない）。
     */
    fun notify(context: Context, id: Int, title: String, text: String): Boolean {
        val intent = Intent(context, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_dip_buy)
            .setColor(android.graphics.Color.parseColor("#FFAB00"))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        // 関所を通して送る（出せない状態なら false が返り、通知は出ない）
        val posted = NotifyGate.post(context, id, n)

        // ─── 通知履歴に記録（日本時間）。出せなかった場合も「未達」として残す ───
        val jstNow = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.JAPAN)
            .apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") }
            .format(Date())
        NotifLog.append(context, NotifLog.Entry(jstNow, title, text, posted))
        return posted
    }
}
