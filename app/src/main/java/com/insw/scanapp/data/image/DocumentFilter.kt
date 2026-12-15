package com.insw.scanapp.data.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min

enum class DocFilter(val label: String) {
    ORIGINAL("Asli"),
    DOCUMENT("Dokumen"),
    BLACK_WHITE("Hitam-putih")
}

object DocumentFilter {

    // Semua angka ini tebakan awal; setel setelah dicoba pada foto dokumen sungguhan
    private const val BLACK_PCT = 0.01
    private const val WHITE_PCT = 0.80
    private const val THRESHOLD_PCT = 12   // hitam jika piksel < 88% rata-rata lingkungannya
    private const val FLOOR_RATIO =
        0.30f  // hitam juga jika < 30% rata-rata global (cegah bagian dalam blok tebal bolong)
    private const val MAX_PIXELS =
        8_000_000 // batas memori, sekaligus mencegah overflow integral image (Int)

    private const val BLACK = -0x1000000   // 0xFF000000
    private const val WHITE = -0x1          // 0xFFFFFFFF

    /** Mengembalikan src itu sendiri untuk ORIGINAL; selain itu bitmap baru (src tidak diubah). */
    fun apply(src: Bitmap, filter: DocFilter): Bitmap = when (filter) {
        DocFilter.ORIGINAL -> src
        DocFilter.DOCUMENT -> grayscaleLevels(src)
        DocFilter.BLACK_WHITE -> adaptiveThreshold(src)
    }

    private fun luma(p: Int): Int =
        (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000

    // ---- Dokumen: abu-abu + auto-levels ----

    private fun grayscaleLevels(src: Bitmap): Bitmap {
        val (black, white) = autoLevels(src)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)

        val cm = ColorMatrix().apply { setSaturation(0f) }
        if (white - black >= 40) {
            val scale = 255f / (white - black)
            val offset = -black * scale
            cm.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        scale, 0f, 0f, 0f, offset,
                        0f, scale, 0f, 0f, offset,
                        0f, 0f, scale, 0f, offset,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun autoLevels(src: Bitmap): Pair<Int, Int> {
        val longest = max(src.width, src.height)
        val sample = if (longest > 256) {
            Bitmap.createScaledBitmap(
                src,
                max(1, src.width * 256 / longest),
                max(1, src.height * 256 / longest),
                true
            )
        } else src

        val px = IntArray(sample.width * sample.height)
        sample.getPixels(px, 0, sample.width, 0, 0, sample.width, sample.height)
        if (sample !== src) sample.recycle()

        val hist = IntArray(256)
        for (p in px) hist[luma(p)]++

        val whiteRaw = percentile(hist, px.size, WHITE_PCT)
        val white = max(whiteRaw, 120)
        val black = min(percentile(hist, px.size, BLACK_PCT), white - 50).coerceAtLeast(0)
        return black to white
    }

    private fun percentile(hist: IntArray, total: Int, q: Double): Int {
        val target = total * q
        var acc = 0
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= target) return i
        }
        return 255
    }

    // ---- Hitam-putih: threshold adaptif via integral image ----

    private fun adaptiveThreshold(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w.toLong() * h > MAX_PIXELS) return grayscaleLevels(src) // terlalu besar, turun ke filter Dokumen

        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)

        val gray = ByteArray(w * h)
        var sum = 0L
        for (i in px.indices) {
            val g = luma(px[i])
            gray[i] = g.toByte()
            sum += g
        }
        val floor = (sum.toFloat() / px.size * FLOOR_RATIO).toInt()

        // integral[(y) * (w + 1) + x] = jumlah gray pada baris < y dan kolom < x
        val stride = w + 1
        val integral = IntArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0
            val rowBase = y * w
            for (x in 0 until w) {
                rowSum += gray[rowBase + x].toInt() and 0xFF
                integral[(y + 1) * stride + (x + 1)] = integral[y * stride + (x + 1)] + rowSum
            }
        }

        val r = max(7, max(w, h) / 40)
        for (y in 0 until h) {
            val y0 = max(0, y - r)
            val y1 = min(h, y + r + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w, x + r + 1)
                val area = (x1 - x0) * (y1 - y0)
                val windowSum = integral[y1 * stride + x1] - integral[y0 * stride + x1] -
                        integral[y1 * stride + x0] + integral[y0 * stride + x0]
                val g = gray[y * w + x].toInt() and 0xFF
                // g < rata-rata * (1 - T)  <=>  g * area * 100 < jumlah * (100 - T)
                val isInk = g.toLong() * area * 100 < windowSum.toLong() * (100 - THRESHOLD_PCT) ||
                        g < floor
                px[y * w + x] = if (isInk) BLACK else WHITE
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }
}