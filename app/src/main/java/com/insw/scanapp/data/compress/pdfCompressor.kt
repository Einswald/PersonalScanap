package com.insw.scanapp.data.compress

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.insw.scanapp.data.pdf.JpegPage
import com.insw.scanapp.data.pdf.PdfGenerator
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max

sealed class PdfOutcome {
    class Success(val pages: Int) : PdfOutcome()
    object TargetUnreachable : PdfOutcome()
    class Failed(val message: String) : PdfOutcome()
}

object PdfCompressor {

    private const val BASE_OVERHEAD = 1024L
    private const val PAGE_OVERHEAD = 710L
    private const val MIN_PAGE_BYTES = 2000L
    private const val SAFETY = 0.97
    private const val START_DIM = 2000
    private val LADDER = listOf(1600, 1280, 1024, 800)

    private class TargetUnreachableException : Exception()

    private class OpenedPdf(
        val renderer: PdfRenderer,
        val pfd: ParcelFileDescriptor,
        val temp: File?
    ) {
        fun close() {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
            temp?.delete()
        }
    }

    /** Hasil ditulis ke outFile (milik pemanggil, dihapus oleh pemanggil). */
    fun compress(
        context: Context,
        uri: Uri,
        mode: CompressMode,
        outFile: File,
        onProgress: (done: Int, total: Int) -> Unit
    ): PdfOutcome {
        val opened = try {
            open(context, uri)
        } catch (e: SecurityException) {
            return PdfOutcome.Failed("PDF diproteksi password, belum didukung")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PdfOutcome.Failed("PDF tidak bisa dibuka (rusak atau tidak didukung)")
        }

        try {
            val n = opened.renderer.pageCount
            if (n == 0) return PdfOutcome.Failed("PDF tidak memiliki halaman")

            var remaining = if (mode is CompressMode.TargetSize) {
                (mode.maxBytes * SAFETY).toLong() - BASE_OVERHEAD - 8L * n
            } else 0L

            FileOutputStream(outFile).use { out ->
                PdfGenerator(context).writeJpegPages(n, out) { index ->
                    val page = opened.renderer.openPage(index) // hanya 1 halaman boleh terbuka
                    try {
                        val result = when (mode) {
                            is CompressMode.PresetMode -> {
                                val bmp = renderPage(page, mode.preset.pdfMaxDim)
                                val w = bmp.width
                                val h = bmp.height
                                val jpeg = ImageCompressor.encode(bmp, mode.preset.pdfQuality)
                                bmp.recycle()
                                JpegPage(jpeg, w, h, page.width, page.height)
                            }

                            is CompressMode.TargetSize -> {
                                // Sisa budget dibagi sisa halaman: halaman hemat menyisakan ruang
                                val budget = remaining / (n - index) - PAGE_OVERHEAD
                                if (budget < MIN_PAGE_BYTES) throw TargetUnreachableException()
                                when (val o = ImageCompressor.fitBitmapToBudget(
                                    budget, START_DIM, LADDER
                                ) { dim -> renderPage(page, dim) }) {
                                    is CompressOutcome.Success -> {
                                        remaining -= o.bytes.size + PAGE_OVERHEAD
                                        JpegPage(
                                            o.bytes,
                                            o.width,
                                            o.height,
                                            page.width,
                                            page.height
                                        )
                                    }

                                    CompressOutcome.TargetUnreachable -> throw TargetUnreachableException()
                                    is CompressOutcome.Failed -> throw IOException(o.message)
                                }
                            }
                        }
                        onProgress(index + 1, n)
                        result
                    } finally {
                        page.close()
                    }
                }
            }

            // Overhead struktur PDF hanya perkiraan, jadi ukuran akhir harus diverifikasi
            if (mode is CompressMode.TargetSize && outFile.length() > mode.maxBytes) {
                return PdfOutcome.TargetUnreachable
            }
            return PdfOutcome.Success(n)
        } catch (e: TargetUnreachableException) {
            return PdfOutcome.TargetUnreachable
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            return PdfOutcome.Failed("PDF terlalu besar untuk diproses")
        } catch (e: Exception) {
            return PdfOutcome.Failed(e.message ?: "Gagal mengompres PDF")
        } finally {
            opened.close()
        }
    }

    private fun renderPage(page: PdfRenderer.Page, maxDim: Int): Bitmap {
        val scale = maxDim.toFloat() / max(page.width, page.height)
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (page.height * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE) // PdfRenderer menggambar di atas latar transparan
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bmp
    }

    private fun open(context: Context, uri: Uri): OpenedPdf {
        val direct = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("Tidak bisa membuka file")
        try {
            return OpenedPdf(PdfRenderer(direct), direct, null)
        } catch (e: IllegalArgumentException) {
            direct.close() // fd tidak seekable (mis. stream dari cloud): salin dulu ke cache
        } catch (e: Exception) {
            direct.close()
            throw e
        }

        val temp = File.createTempFile("pdf_src_", ".pdf", context.cacheDir)
        var pfd: ParcelFileDescriptor? = null
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { input.copyTo(it) }
            } ?: throw IOException("Tidak bisa membuka file")
            pfd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
            return OpenedPdf(PdfRenderer(pfd), pfd, temp)
        } catch (e: Exception) {
            runCatching { pfd?.close() }
            temp.delete()
            throw e
        }
    }
}