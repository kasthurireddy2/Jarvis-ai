package com.kasthuri.jarvis.stt.core

/** In-place radix-2 FFT for the short frames speech features need (512 points). */
class Fft(private val n: Int) {
    init {
        require(n > 1 && n and (n - 1) == 0) { "FFT size must be a power of two" }
    }

    private val cos = DoubleArray(n / 2) { kotlin.math.cos(-2.0 * Math.PI * it / n) }
    private val sin = DoubleArray(n / 2) { kotlin.math.sin(-2.0 * Math.PI * it / n) }
    private val reversed = IntArray(n).also { r ->
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** Transforms [re] and [im] (length n) in place. */
    fun transform(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until n) {
            val j = reversed[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cos[k]
                    val wi = sin[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr
                    im[j + half] = im[j] - xi
                    re[j] += xr
                    im[j] += xi
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }
}
