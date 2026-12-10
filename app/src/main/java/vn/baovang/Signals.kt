package vn.baovang

import kotlin.math.*

class Bar(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Double)
class Result(val now: List<String>, val prev: List<String>)

object Signals {
    private fun ema(b: List<Bar>, len: Int): DoubleArray {
        val a = 2.0 / (len + 1)
        val e = DoubleArray(b.size)
        e[0] = b[0].c
        for (i in 1 until b.size) e[i] = a * b[i].c + (1 - a) * e[i - 1]
        return e
    }

    fun compute(b: List<Bar>): Result {
        val n = b.size - 1
        // NWE vẽ lại, giống 2.pine (i = 0 là nến mới nhất)
        val m = min(4899, n - 1)
        val rad = min(m, 48)
        val w = DoubleArray(rad + 1) { exp(-(it * it) / 128.0) }
        val y = DoubleArray(m + 1)
        var sae = 0.0
        for (i in 0..m) {
            var s = 0.0
            var sw = 0.0
            for (j in max(0, i - rad)..min(m, i + rad)) {
                val k = w[abs(i - j)]
                s += b[n - j].c * k
                sw += k
            }
            y[i] = s / sw
            sae += abs(b[n - i].c - y[i])
        }
        sae = sae / m * 3.0
        val e34 = ema(b, 34)
        val e100 = ema(b, 100)
        fun at(i: Int): List<String> {
            val out = ArrayList<String>()
            for ((len, e) in listOf(34 to e34, 100 to e100)) {
                var ban = false
                var mua = false
                for (d in doubleArrayOf(sae, -sae)) {
                    val eN = e[n - i]
                    val eC = e[n - i - 1]
                    val bN = y[i] + d
                    val bC = y[i + 1] + d
                    if (eC <= bC && eN > bN) ban = true
                    if (eC >= bC && eN < bN) mua = true
                }
                if (ban) out.add("BÁN $len")
                if (mua) out.add("MUA $len")
            }
            return out
        }
        return Result(at(0), at(1))
    }
}
