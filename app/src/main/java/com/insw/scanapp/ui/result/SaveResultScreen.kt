package com.insw.scanapp.ui.result

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.insw.scanapp.data.compress.ImageCompressor
import kotlinx.coroutines.launch

@Composable
fun SaveResultScreen(
    uri: Uri,
    onRename: suspend (String) -> Result<String>,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler { onDone() }

    var name by remember(uri) { mutableStateOf(ImageCompressor.queryInfo(context, uri).name) }
    var showRename by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("PDF tersimpan", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(name, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(
                "Lokasi: Documents/ScanApp",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(32.dp))

            Button(onClick = { openPdf(context, uri) }, modifier = Modifier.fillMaxWidth()) {
                Text("Buka")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { sharePdf(context, uri) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Bagikan")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    input = name.replace(Regex("(?i)\\.pdf$"), "")
                    error = null
                    showRename = true
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Ganti Nama") }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                Text("Scan Lagi")
            }
        }
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { if (!busy) showRename = false },
            title = { Text("Ganti Nama") },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it.take(80)
                        error = null
                    },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    supportingText = { Text(error ?: "Ekstensi .pdf ditambahkan otomatis") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        if (input.isBlank()) {
                            error = "Nama tidak boleh kosong"
                            return@TextButton
                        }
                        busy = true
                        scope.launch {
                            onRename(input)
                                .onSuccess {
                                    name = it
                                    showRename = false
                                }
                                .onFailure { error = it.message ?: "Gagal mengganti nama" }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Menyimpan..." else "Simpan") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showRename = false }) { Text("Batal") }
            }
        )
    }
}

private fun openPdf(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "application/pdf")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Tidak ada aplikasi pembaca PDF", Toast.LENGTH_LONG).show()
    }
}

private fun sharePdf(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Bagikan PDF"))
}