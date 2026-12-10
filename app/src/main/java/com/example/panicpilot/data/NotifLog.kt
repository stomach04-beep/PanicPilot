package com.example.panicpilot.data

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 通知履歴の保存（JSONファイル1本、最大100件）。
 * NotificationHelper.notify() を通るすべての通知をここに記録するので、
 * 点灯・買い増し・出口・取得失敗警告・テスト通知の全部が履歴に残る。
 * シグナルデータ本体(panicpilot_data.json)とは別ファイルにして、
 * Worker側のデータ保存と競合しないようにしている。
 */
object NotifLog {

    private const val FILE_NAME = "panicpilot_notif_log.json"
    private const val MAX_ENTRIES = 100   // これを超えた古い分は捨てる

    /** 履歴1件分 */
    data class Entry(
        val at: String,          // 通知時刻 yyyy-MM-dd HH:mm（日本時間）
        val title: String,       // 通知タイトル
        val text: String,        // 通知本文
        val delivered: Boolean   // false = 通知が切られていて出せなかった（許可なし・アプリの通知OFF・チャンネルOFF）
    )

    /**
     * この1件を履歴に足すかどうか（Android に触らない純関数。単体テストあり）。
     *
     * 出せた通知は必ず足す。出せなかった通知は「同じ題名の直近の1件がすでに未達」なら足さない。
     * 通知が切られている間、状態が続く合図（点灯・買い増し・はしご・取得失敗）は判定のたびに
     * 出し直しを試みるので、これが無いと毎日同じ「未達」が積み上がり、100件の枠から本物の履歴を押し出す。
     * 一度でも出せた後にまた切られた場合は、新しい未達として1件だけ残る。
     * @param existing いまの履歴（新しい順）
     */
    fun shouldAppend(existing: List<Entry>, entry: Entry): Boolean {
        if (entry.delivered) return true
        val lastSameTitle = existing.firstOrNull { it.title == entry.title } ?: return true
        return lastSameTitle.delivered
    }

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    /** 履歴を読み込む（新しい順に並んでいる） */
    fun load(context: Context): List<Entry> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    at = o.getString("at"),
                    title = o.getString("title"),
                    text = o.getString("text"),
                    delivered = o.optBoolean("delivered", true)
                )
            }
        } catch (e: Exception) {
            emptyList()   // 壊れていたら空扱い（履歴なので失っても本体機能に影響なし）
        }
    }

    /**
     * 先頭（最新）に1件追記する。
     * WorkerスレッドとUIスレッドの両方から呼ばれ得るので @Synchronized で直列化。
     * 同じ題名の未達がすでに先頭側にあるときは足さない（shouldAppend）。
     */
    @Synchronized
    fun append(context: Context, entry: Entry) {
        val existing = load(context)
        if (!shouldAppend(existing, entry)) return
        val list = (listOf(entry) + existing).take(MAX_ENTRIES)
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("at", e.at)
                put("title", e.title)
                put("text", e.text)
                put("delivered", e.delivered)
            })
        }
        // 原子的保存（一時ファイルに書いてからリネーム。書き込み中クラッシュ対策の既知の教訓）
        val f = file(context)
        val tmp = File(f.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(f)) {          // renameTo失敗時のフォールバック
            f.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }
}
