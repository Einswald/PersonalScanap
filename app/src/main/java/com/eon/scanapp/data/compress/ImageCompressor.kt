package com.eon.scanapp.data.compress

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import com.eon.scanapp.data.pdf.BitmapLoader
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

enum class Preset(val label: String, val quality: Int, val maxDim: Int) {
    LIGHT("Ringan", 85, 2560),
    MEDIUM("Sedang", 75, 1600),
    STRONG("Tinggi", 60, 1024)
}

sealed class CompressMode {
    data class PresetMode(val preset: Preset) : CompressMode()
    data class TargetSize(val maxBytes: Long) : CompressMode()
}

sealed class CompressOutcome {
    class Success(val bytes: ByteArray, val quality: Int, val maxSide: Int) : CompressOutcome()
    object TargetUnreachable : CompressOutcome()
    class Failed(val message: String) : CompressOutcome()
}

data class SourceInfo(val uri: Uri, val name: String, val sizeBytes: Long)

object ImageCompressor {

    private const val QUALITY_MAX = 95
    private const val QUALITY_FLOOR = 50
    private const val QUALITY_MIN = 30
    private const val START_CAP = 3000
    private val LADDER = listOf(2400, 1920, 1600, 1280, 1024, 800, 640, 480)

    fun queryInfo(context: Context, uri: Uri): SourceInfo {
        var name = "foto"
        var size = -1L
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) c.getString(ni)?.let { name = it }
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        if (size <= 0) {
            size =
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }
        return SourceInfo(uri, name, size)
    }

    fun compress(context: Context, uri: Uri, mode: CompressMode): CompressOutcome = try {
        when (mode) {
            is CompressMode.PresetMode -> withPreset(context, uri, mode.preset)
            is CompressMode.TargetSize -> toTarget(context, uri, mode.maxBytes)
        }
    } catch (e: OutOfMemoryError) {
        CompressOutcome.Failed("Gambar terlalu besar untuk diproses")
    } catch (e: Exception) {
        CompressOutcome.Failed(e.message ?: "Gagal mengompres")
    }

    private fun withPreset(context: Context, uri: Uri, preset: Preset): CompressOutcome {
        val bmp = loadFlat(context, uri, preset.maxDim)
            ?: return CompressOutcome.Failed("Gagal membaca gambar")
        try {
            val side = max(bmp.width, bmp.height)
            return CompressOutcome.Success(encode(bmp, preset.quality), preset.quality, side)
        } finally {
            bmp.recycle()
        }
    }

    private fun toTarget(context: Context, uri: Uri, maxBytes: Long): CompressOutcome {
        val source = sourceMaxSide(context, uri)
            ?: return CompressOutcome.Failed("Gagal membaca gambar")
        val start = min(source, START_CAP)
        val dims = (listOf(start) + LADDER.filter { it < start }).distinct()

        // Utamakan resolusi setinggi mungkin pada kualitas lantai
        for (dim in dims) {
            val bmp = loadFlat(context, uri, dim)
                ?: return CompressOutcome.Failed("Gagal membaca gambar")
            try {
                val atFloor = encode(bmp, QUALITY_FLOOR)
                if (atFloor.size <= maxBytes) {
                    return bestUnder(bmp, maxBytes, QUALITY_FLOOR, atFloor, QUALITY_MAX)
                }
            } finally {
                bmp.recycle()
            }
        }

        // Upaya terakhir: resolusi terkecil, kualitas di bawah lantai
        val bmp = loadFlat(context, uri, dims.last())
            ?: return CompressOutcome.Failed("Gagal membaca gambar")
        try {
            val atMin = encode(bmp, QUALITY_MIN)
            return if (atMin.size <= maxBytes) {
                bestUnder(bmp, maxBytes, QUALITY_MIN, atMin, QUALITY_FLOOR - 1)
            } else {
                CompressOutcome.TargetUnreachable
            }
        } finally {
            bmp.recycle()
        }
    }

    /** Pencarian biner: kualitas tertinggi di [loQ, hiQ] yang hasilnya masih <= maxBytes. */
    private fun bestUnder(
        bmp: Bitmap, maxBytes: Long, loQ: Int, loBytes: ByteArray, hiQ: Int
    ): CompressOutcome.Success {
        var lo = loQ
        var hi = hiQ
        var best = loBytes
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            val bytes = encode(bmp, mid)
            if (bytes.size <= maxBytes) {
                lo = mid
                best = bytes
            } else {
                hi = mid - 1
            }
        }
        return CompressOutcome.Success(best, lo, max(bmp.width, bmp.height))
    }

    private fun encode(bmp: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return out.toByteArray()
    }

    /** Gambar transparan (PNG) diberi latar putih, kalau tidak JPEG-nya jadi berlatar hitam. */
    private fun loadFlat(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val src = BitmapLoader.load(context, uri, maxDim) ?: return null
        if (!src.hasAlpha()) return src
        val flat = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, 0f, 0f, null)
        }
        src.recycle()
        return flat
    }

    private fun sourceMaxSide(context: Context, uri: Uri): Int? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)
            ?.use { BitmapFactory.decodeStream(it, null, o) }
        return if (o.outWidth > 0 && o.outHeight > 0) max(o.outWidth, o.outHeight) else null
    }
}