package com.eon.scanapp.ui.compress

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eon.scanapp.data.compress.Preset
import com.eon.scanapp.data.compress.SourceInfo
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressScreen(
    onBack: () -> Unit,
    viewModel: CompressViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { viewModel.onPicked(it) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Kompres Foto") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            OutlinedButton(
                onClick = { picker.launch(arrayOf("image/*")) },
                enabled = !state.isRunning,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.items.isEmpty()) "Pilih Foto" else "Ganti Foto (${state.items.size} dipilih)")
            }

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.usePreset,
                    onClick = { viewModel.setUsePreset(true) },
                    enabled = !state.isRunning,
                    label = { Text("Preset") }
                )
                FilterChip(
                    selected = !state.usePreset,
                    onClick = { viewModel.setUsePreset(false) },
                    enabled = !state.isRunning,
                    label = { Text("Target ukuran") }
                )
            }

            Spacer(Modifier.height(8.dp))

            if (state.usePreset) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Preset.values().forEach { p ->
                        FilterChip(
                            selected = state.preset == p,
                            onClick = { viewModel.setPreset(p) },
                            enabled = !state.isRunning,
                            label = { Text(p.label) }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(presetHint(state.preset), style = MaterialTheme.typography.bodySmall)
            } else {
                OutlinedTextField(
                    value = state.targetKb,
                    onValueChange = viewModel::setTargetKb,
                    label = { Text("Ukuran maksimum (KB)") },
                    singleLine = true,
                    enabled = !state.isRunning,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(200 to "200 KB", 500 to "500 KB", 1024 to "1 MB", 2048 to "2 MB")
                        .forEach { (kb, label) ->
                            FilterChip(
                                selected = state.targetKb == kb.toString(),
                                onClick = { viewModel.setTargetKb(kb.toString()) },
                                enabled = !state.isRunning,
                                label = { Text(label) }
                            )
                        }
                }
            }

            state.message?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (state.isRunning) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(
                    "Memproses ${(state.results.size + 1).coerceAtMost(state.items.size)}/${state.items.size}",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.items, key = { it.uri.toString() }) { item ->
                    ItemRow(item, resultText(item, state.results[item.uri]))
                }
            }

            if (!state.isRunning && state.results.values.any { it is ItemResult.Done }) {
                Text(
                    "Hasil disimpan di Pictures/ScanApp",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Button(
                onClick = viewModel::start,
                enabled = state.items.isNotEmpty() && !state.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
            ) { Text(if (state.isRunning) "Memproses..." else "Kompres") }
        }
    }
}

@Composable
private fun ItemRow(item: SourceInfo, text: String) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun presetHint(p: Preset): String = when (p) {
    Preset.LIGHT -> "Kualitas tinggi, ukuran turun sedikit (maks ${p.maxDim} px)"
    Preset.MEDIUM -> "Seimbang, cocok untuk kirim lewat chat (maks ${p.maxDim} px)"
    Preset.STRONG -> "Ukuran paling kecil, detail teks bisa berkurang (maks ${p.maxDim} px)"
}

private fun resultText(item: SourceInfo, result: ItemResult?): String = when (result) {
    null -> "Ukuran asli: ${formatSize(item.sizeBytes)}"
    is ItemResult.Done -> {
        val pct = if (item.sizeBytes > 0) 100 - (result.newSize * 100 / item.sizeBytes) else 0
        "${formatSize(item.sizeBytes)} → ${formatSize(result.newSize)} (−$pct%) · ${result.maxSide} px, kualitas ${result.quality}"
    }

    ItemResult.NotSmaller -> "Hasil tidak lebih kecil dari aslinya, tidak disimpan"
    ItemResult.AlreadyUnderTarget -> "Sudah di bawah target (${formatSize(item.sizeBytes)}), tidak diubah"
    ItemResult.TargetUnreachable -> "Target tidak tercapai walau kualitas diturunkan ke batas terendah"
    is ItemResult.Failed -> "Gagal: ${result.message}"
}

private fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> "ukuran tidak diketahui"
    bytes >= 1_048_576 -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)
    else -> "${(bytes + 512) / 1024} KB"
}