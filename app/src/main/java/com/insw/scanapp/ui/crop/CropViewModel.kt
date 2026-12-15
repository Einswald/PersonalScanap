package com.insw.scanapp.ui.crop

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.insw.scanapp.data.image.DocFilter
import com.insw.scanapp.data.image.DocumentFilter
import com.insw.scanapp.data.pdf.BitmapLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

sealed class CropLoadState {
    object Loading : CropLoadState()
    data class Ready(val bitmap: Bitmap) : CropLoadState()
    data class Error(val message: String) : CropLoadState()
}

class CropViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow<CropLoadState>(CropLoadState.Loading)
    val state: StateFlow<CropLoadState> = _state.asStateFlow()

    private val _filter = MutableStateFlow(DocFilter.ORIGINAL)
    val filter: StateFlow<DocFilter> = _filter.asStateFlow()

    /** Pratinjau berfilter (versi kecil dari gambar). Null kalau filter Asli atau belum selesai dihitung. */
    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    private var loadedUri: Uri? = null
    private var previewJob: Job? = null

    fun load(uri: Uri, initialFilter: DocFilter) {
        if (loadedUri == uri) return
        loadedUri = uri
        _filter.value = initialFilter
        _preview.value = null
        _state.value = CropLoadState.Loading
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) { BitmapLoader.load(getApplication(), uri) }
            _state.value = if (bmp != null) CropLoadState.Ready(bmp)
            else CropLoadState.Error("Gagal membuka gambar")
            refreshPreview()
        }
    }

    fun setFilter(f: DocFilter) {
        _filter.value = f
        refreshPreview()
    }

    private fun refreshPreview() {
        previewJob?.cancel()
        val ready = _state.value as? CropLoadState.Ready
        val f = _filter.value
        if (ready == null || f == DocFilter.ORIGINAL) {
            _preview.value = null
            return
        }
        previewJob = viewModelScope.launch {
            // Bitmap pratinjau tidak di-recycle: bisa saja masih digambar oleh Compose
            _preview.value = withContext(Dispatchers.Default) { buildPreview(ready.bitmap, f) }
        }
    }

    private fun buildPreview(src: Bitmap, f: DocFilter): Bitmap {
        val longest = max(src.width, src.height)
        val small = if (longest > PREVIEW_DIM) {
            Bitmap.createScaledBitmap(
                src,
                max(1, src.width * PREVIEW_DIM / longest),
                max(1, src.height * PREVIEW_DIM / longest),
                true
            )
        } else src
        val out = DocumentFilter.apply(small, f)
        if (small !== src && small !== out) small.recycle()
        return out
    }

    /** region = fraksi 0..1 terhadap gambar (left, top, right, bottom). Filter diterapkan pada resolusi penuh. */
    suspend fun cropToCache(region: Rect): Result<Uri> {
        val ready = _state.value as? CropLoadState.Ready
            ?: return Result.failure(IllegalStateException("Gambar belum siap"))
        val filter = _filter.value

        return withContext(Dispatchers.IO) {
            runCatching {
                val src = ready.bitmap
                val x = (region.left * src.width).roundToInt().coerceIn(0, src.width - 1)
                val y = (region.top * src.height).roundToInt().coerceIn(0, src.height - 1)
                val w = (region.width * src.width).roundToInt().coerceIn(1, src.width - x)
                val h = (region.height * src.height).roundToInt().coerceIn(1, src.height - y)

                val cropped = Bitmap.createBitmap(src, x, y, w, h)
                val filtered = DocumentFilter.apply(cropped, filter)
                if (filtered !== cropped && cropped !== src) cropped.recycle()

                val file = File(
                    getApplication<Application>().cacheDir,
                    "scan_crop_${System.currentTimeMillis()}.jpg"
                )
                try {
                    val ok = FileOutputStream(file).use {
                        filtered.compress(Bitmap.CompressFormat.JPEG, 90, it)
                    }
                    if (!ok) throw IOException("Gagal menyimpan hasil crop")
                } catch (e: Exception) {
                    file.delete()
                    throw e
                } finally {
                    if (filtered !== src) filtered.recycle()
                }
                Uri.fromFile(file)
            }
        }
    }

    private companion object {
        const val PREVIEW_DIM = 900
    }
}