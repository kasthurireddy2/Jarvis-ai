package com.kasthuri.jarvis.stt.core

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Log-mel features the way NVIDIA NeMo makes them for Conformer models (IndicConformer):
 * 16 kHz audio, pre-emphasis 0.97, 25 ms Hann window, 10 ms hop, 512-point FFT, power
 * spectrum, 80 Slaney mel bands, log with a 2^-24 guard, then each band normalised over time.
 */
class MelFeatures(
    /** Mel filter weights, [bands][fftBins]. */
    private val filters: Array<FloatArray> = slaneyFilters(16_000, 512, 80),
    /** The analysis window, [windowLength]. */
    private val window: FloatArray = hann(400),
) {
    val bands: Int get() = filters.size
    private val fftSize = 512
    private val hop = 160
    private val bins = fftSize / 2 + 1
    private val fft = Fft(fftSize)

    init {
        require(filters.all { it.size == bins }) { "mel filters must have $bins bins" }
        require(window.size <= fftSize)
    }

    /** Number of frames NeMo makes for [samples] samples. */
    fun frames(samples: Int): Int = samples / hop + 1

    /** Features as [bands][frames], normalised per band. */
    fun compute(audio: FloatArray): Array<FloatArray> {
        val n = audio.size
        val x = FloatArray(n)
        if (n > 0) x[0] = audio[0]
        for (i in 1 until n) x[i] = audio[i] - PREEMPHASIS * audio[i - 1]
        val t = frames(n)
        val out = Array(bands) { FloatArray(t) }
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        val power = DoubleArray(bins)
        val pad = fftSize / 2
        val windowStart = (fftSize - window.size) / 2
        for (f in 0 until t) {
            java.util.Arrays.fill(re, 0.0)
            java.util.Arrays.fill(im, 0.0)
            val begin = f * hop - pad
            for (k in window.indices) {
                val at = begin + windowStart + k
                if (at in 0 until n) re[windowStart + k] = (x[at] * window[k]).toDouble()
            }
            fft.transform(re, im)
            for (b in 0 until bins) power[b] = re[b] * re[b] + im[b] * im[b]
            for (m in 0 until bands) {
                val w = filters[m]
                var sum = 0.0
                for (b in 0 until bins) sum += w[b] * power[b]
                out[m][f] = ln(sum + LOG_GUARD).toFloat()
            }
        }
        normalise(out, t)
        return out
    }

    private fun normalise(features: Array<FloatArray>, t: Int) {
        if (t < 2) {
            for (row in features) java.util.Arrays.fill(row, 0f)
            return
        }
        for (row in features) {
            var mean = 0.0
            for (v in row) mean += v
            mean /= t
            var varSum = 0.0
            for (v in row) varSum += (v - mean) * (v - mean)
            val std = sqrt(varSum / (t - 1)) + 1e-5
            for (i in row.indices) row[i] = ((row[i] - mean) / std).toFloat()
        }
    }

    companion object {
        const val PREEMPHASIS = 0.97f
        private val LOG_GUARD = Math.pow(2.0, -24.0)

        /** Symmetric Hann window, as torch.hann_window(n, periodic=False). */
        fun hann(n: Int): FloatArray = FloatArray(n) { (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * it / (n - 1))).toFloat() }

        private fun hzToMel(hz: Double): Double {
            val linear = 200.0 / 3
            val minLog = 1000.0
            return if (hz < minLog) hz / linear else minLog / linear + ln(hz / minLog) / (ln(6.4) / 27.0)
        }

        private fun melToHz(mel: Double): Double {
            val linear = 200.0 / 3
            val minLogMel = 1000.0 / linear
            return if (mel < minLogMel) mel * linear else 1000.0 * kotlin.math.exp((ln(6.4) / 27.0) * (mel - minLogMel))
        }

        /** Mel filters with Slaney scale and Slaney area normalisation, as librosa.filters.mel. */
        fun slaneyFilters(rate: Int, fftSize: Int, bands: Int, low: Double = 0.0, high: Double = rate / 2.0): Array<FloatArray> {
            val bins = fftSize / 2 + 1
            val freqs = DoubleArray(bins) { it * (rate / 2.0) / (bins - 1) }
            val lowMel = hzToMel(low)
            val highMel = hzToMel(high)
            val points = DoubleArray(bands + 2) { melToHz(lowMel + (highMel - lowMel) * it / (bands + 1)) }
            return Array(bands) { m ->
                val left = points[m]
                val centre = points[m + 1]
                val right = points[m + 2]
                val norm = 2.0 / (right - left)
                FloatArray(bins) { b ->
                    val f = freqs[b]
                    val rise = (f - left) / (centre - left)
                    val fall = (right - f) / (right - centre)
                    (max(0.0, min(rise, fall)) * norm).toFloat()
                }
            }
        }

        /**
         * Reads the filters a model pack ships (JSON array of arrays) when present, as either
         * [bands][bins] or [bins][bands]. Returns null when it doesn't look like filters.
         */
        fun filtersFromJson(text: String, bins: Int = 257): Array<FloatArray>? {
            val rows = Json.numberRows(text) ?: return null
            if (rows.isEmpty()) return null
            return when {
                rows.all { it.size == bins } -> rows.toTypedArray()
                rows.size == bins && rows.all { it.size == rows[0].size } ->
                    Array(rows[0].size) { m -> FloatArray(bins) { b -> rows[b][m] } }
                else -> null
            }
        }

        fun windowFromJson(text: String): FloatArray? {
            val rows = Json.numberRows(text) ?: return null
            val flat = if (rows.size == 1) rows[0] else if (rows.all { it.size == 1 }) FloatArray(rows.size) { rows[it][0] } else return null
            return flat.takeIf { it.size in 100..512 }
        }
    }
}
