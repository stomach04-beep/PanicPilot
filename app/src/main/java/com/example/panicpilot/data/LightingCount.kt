package com.example.panicpilot.data

/**
 * 点灯の「数え方」（v2.3.30・2026-12-25 利用者決定 D1225-01）。
 *
 * 点灯と消灯は同じ1本の線（52週高値-15% など）で決まるので、線の際では1日だけ消えて点き直すことがある
 * （2026-12-03 に -14.9% で消灯 → 12-04 に再点灯）。そのたびに「新しい1回」と数えると買いの枠が減る。
 * 決まり：前の点灯のあと、52週高値比が -10% より上に戻った日があって初めて、次の点灯を「新しい1回」と数える。
 * 戻っていなければ「前の点灯の続き」。
 *
 * ここは通知の文を出し分けるためだけに使う。点灯・消灯の判定（MarketStatus.deep）は変えない。
 * Android を持たない純粋な関数なので単体テストで確かめられる。
 */
object LightingCount {

    /** 「新しい1回」と数えるために、前の点灯のあとに戻っている必要がある水準（52週高値比 -10% より上） */
    const val TH_REARM = -0.10

    /**
     * いま続いている点灯が「新しい1回」か。
     * @param history 古い順の日次の記録（最後が今日）。約1年分
     * @return true=新しい1回／false=前の点灯の続き／null=今日が点灯していない・記録が無い（判定しない）
     */
    fun isNewLighting(history: List<HistoryPoint>): Boolean? {
        if (history.isEmpty() || !lit(history.last())) return null
        // いま続いている点灯のかたまりの先頭を探す
        var i = history.size - 1
        while (i > 0 && lit(history[i - 1])) i--
        // かたまりの前の消えていた日を、前の点灯の日に当たるまでさかのぼる
        var j = i - 1
        while (j >= 0 && !lit(history[j])) {
            if (history[j].dd52w > TH_REARM) return true   // -10% より上に戻った日があった
            j--
        }
        // j < 0：記録の範囲（約1年）に前の点灯が無い＝新しい1回
        // j >= 0：前の点灯の日に当たるまで一度も戻っていない＝続き
        return j < 0
    }

    /** その日が点灯していたか（3条件のどれか。MarketStatus.deep と同じ定数を見る HistoryPoint の判定を使う） */
    private fun lit(p: HistoryPoint): Boolean = p.litDd || p.litFast || p.litAdr
}
