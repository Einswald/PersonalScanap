package com.insw.scanapp.ui.compress

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.insw.scanapp.data.compress.CompressMode
import com.insw.scanapp.data.compress.CompressOutcome
import com.insw.scanapp.data.compress.ImageCompressor
import com.insw.scanapp.data.compress.PdfCompressor
import com.insw.scanapp.data.compress.PdfOutcome
import com.insw.scanapp.data.compress.Preset
import com.insw.scanapp.data.compress.SourceInfo
import com.insw.scanapp.data.storage.FileStorageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed class ItemResult {
    data class Done(val savedUri: Uri, val newSize: Long, val detail: String) : ItemResult()
    object NotSmaller : ItemResult()
    object AlreadyUnderTarget : ItemResult()
    object TargetUnreachable : ItemResult()
    data class Failed(val message: String) : ItemResult()
}

data class CompressUiState(
    val items: List<SourceInfo> = emptyList(),
    val usePreset: Boolean = true,
    val preset: Preset = Preset.MEDIUM,
    val targetKb: String = "500",
    val isRunning: Boolean = false,
    val status: String? = null,
    val results: Map<Uri, ItemResult> = emptyMap(),
    val message: String? = null
)

class CompressViewModel(app: Application) : AndroidViewModel(app) {

    private val storage = FileStorageRepository(app)

    private val _state = MutableStateFlow(CompressUiState())
    val state: StateFlow<CompressUiState> = _state.asStateFlow()

    fun onPicked(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.isRunning) return
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                uris.distinct().map { ImageCompressor.queryInfo(getApplication(), it) }
            }
            _state.update { it.copy(items = items, results = emptyMap(), message = null) }
        }
    }

    fun setUsePreset(value: Boolean) = _state.update { it.copy(usePreset = value, message = null) }
    fun setPreset(p: Preset) = _state.update { it.copy(preset = p) }
    fun setTargetKb(text: String) =
        _state.update { it.copy(targetKb = text.filter(Char::isDigit).take(5), message = null) }

    fun start() {
        val s = _state.value
        if (s.isRunning || s.items.isEmpty()) return

        val mode: CompressMode = if (s.usePreset) {
            CompressMode.PresetMode(s.preset)
        } else {
            val kb = s.targetKb.toLongOrNull()
            if (kb == null || kb < MIN_TARGET_KB) {
                _state.update { it.copy(message = "Isi ukuran maksimum minimal $MIN_TARGET_KB KB") }
                return
            }
            CompressMode.TargetSize(kb * 1024)
        }

        _state.update {
            it.copy(
                isRunning = true,
                results = emptyMap(),
                status = null,
                message = null
            )
        }
        viewModelScope.launch {
            for (item in s.items) {
                val result = withContext(Dispatchers.IO) { process(item, mode, this) }
                _state.update {
                    it.copy(
                        results = it.results + (item.uri to result),
                        status = null
                    )
                }
            }
            _state.update { it.copy(isRunning = false, status = null) }
        }
    }

    private fun process(item: SourceInfo, mode: CompressMode, scope: CoroutineScope): ItemResult {
        if (mode is CompressMode.TargetSize && item.sizeBytes in 1..mode.maxBytes) {
            return ItemResult.AlreadyUnderTarget
        }
        return if (item.isPdf) processPdf(item, mode, scope) else processImage(item, mode)
    }

    private fun processImage(item: SourceInfo, mode: CompressMode): ItemResult =
        when (val o = ImageCompressor.compress(getApplication(), item.uri, mode)) {
            is CompressOutcome.Failed -> ItemResult.Failed(o.message)
            CompressOutcome.TargetUnreachable -> ItemResult.TargetUnreachable
            is CompressOutcome.Success -> {
                if (item.sizeBytes > 0 && o.bytes.size >= item.sizeBytes) {
                    ItemResult.NotSmaller
                } else {
                    storage.saveJpeg(item.name) { out -> out.write(o.bytes) }.fold(
                        onSuccess = {
                            ItemResult.Done(
                                it,
                                o.bytes.size.toLong(),
                                "${o.maxSide} px, kualitas ${o.quality}"
                            )
                        },
                        onFailure = { ItemResult.Failed(it.message ?: "Gagal menyimpan") }
                    )
                }
            }
        }

    private fun processPdf(
        item: SourceInfo,
        mode: CompressMode,
        scope: CoroutineScope
    ): ItemResult {
        val ctx = getApplication<Application>()
        // Hasil ditulis ke cache dulu supaya ukuran akhir diketahui sebelum menyimpan
        val temp = File(ctx.cacheDir, "pdf_out_${System.nanoTime()}.pdf")
        try {
            val outcome = PdfCompressor.compress(ctx, item.uri, mode, temp) { done, total ->
                scope.ensureActive() // berhenti kalau layar ditutup
                _state.update { it.copy(status = "Halaman $done/$total") }
            }
            return when (outcome) {
                PdfOutcome.TargetUnreachable -> ItemResult.TargetUnreachable
                is PdfOutcome.Failed -> ItemResult.Failed(outcome.message)
                is PdfOutcome.Success -> {
                    val size = temp.length()
                    if (item.sizeBytes > 0 && size >= item.sizeBytes) {
                        ItemResult.NotSmaller
                    } else {
                        storage.saveCompressedPdf(item.name) { out ->
                            temp.inputStream().use { it.copyTo(out) }
                        }.fold(
                            onSuccess = { ItemResult.Done(it, size, "${outcome.pages} halaman") },
                            onFailure = { ItemResult.Failed(it.message ?: "Gagal menyimpan") }
                        )
                    }
                }
            }
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val MIN_TARGET_KB = 20L
    }
}