package com.eon.scanapp.ui.compress

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eon.scanapp.data.compress.CompressMode
import com.eon.scanapp.data.compress.CompressOutcome
import com.eon.scanapp.data.compress.ImageCompressor
import com.eon.scanapp.data.compress.Preset
import com.eon.scanapp.data.compress.SourceInfo
import com.eon.scanapp.data.storage.FileStorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class ItemResult {
    data class Done(val savedUri: Uri, val newSize: Long, val quality: Int, val maxSide: Int) : ItemResult()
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

        _state.update { it.copy(isRunning = true, results = emptyMap(), message = null) }
        viewModelScope.launch {
            for (item in s.items) {
                val result = withContext(Dispatchers.IO) { process(item, mode) }
                _state.update { it.copy(results = it.results + (item.uri to result)) }
            }
            _state.update { it.copy(isRunning = false) }
        }
    }

    private fun process(item: SourceInfo, mode: CompressMode): ItemResult {
        if (mode is CompressMode.TargetSize && item.sizeBytes in 1..mode.maxBytes) {
            return ItemResult.AlreadyUnderTarget
        }
        return when (val o = ImageCompressor.compress(getApplication(), item.uri, mode)) {
            is CompressOutcome.Failed -> ItemResult.Failed(o.message)
            CompressOutcome.TargetUnreachable -> ItemResult.TargetUnreachable
            is CompressOutcome.Success -> {
                if (item.sizeBytes > 0 && o.bytes.size >= item.sizeBytes) {
                    ItemResult.NotSmaller
                } else {
                    storage.saveJpeg(item.name) { out -> out.write(o.bytes) }.fold(
                        onSuccess = { ItemResult.Done(it, o.bytes.size.toLong(), o.quality, o.maxSide) },
                        onFailure = { ItemResult.Failed(it.message ?: "Gagal menyimpan") }
                    )
                }
            }
        }
    }

    private companion object {
        const val MIN_TARGET_KB = 20L
    }
}