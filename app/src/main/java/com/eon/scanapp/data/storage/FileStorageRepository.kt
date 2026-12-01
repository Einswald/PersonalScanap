package com.eon.scanapp.data.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StoredKind(val publicDir: String) {
    DOCUMENT(Environment.DIRECTORY_DOCUMENTS),
    IMAGE(Environment.DIRECTORY_PICTURES)
}

class FileStorageRepository(private val context: Context) {

    fun savePdf(write: (OutputStream) -> Unit): Result<Uri> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        save("Scan_$stamp.pdf", "application/pdf", StoredKind.DOCUMENT, write)
    }

    fun saveJpeg(sourceName: String, write: (OutputStream) -> Unit): Result<Uri> = runCatching {
        val base = sourceName.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(60)
            .ifBlank { "foto" }
        save("${base}_kompres.jpg", "image/jpeg", StoredKind.IMAGE, write)
    }

    fun saveCompressedPdf(sourceName: String, write: (OutputStream) -> Unit): Result<Uri> =
        runCatching {
            val base = sourceName.substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(60)
                .ifBlank { "dokumen" }
            save("${base}_kompres.pdf", "application/pdf", StoredKind.DOCUMENT, write)
        }

    private fun save(
        name: String, mime: String, kind: StoredKind, write: (OutputStream) -> Unit
    ): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveScoped(name, mime, kind, write)
        else saveLegacy(name, mime, kind, write)

    private fun saveScoped(
        name: String, mime: String, kind: StoredKind, write: (OutputStream) -> Unit
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${kind.publicDir}/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = when (kind) {
            StoredKind.DOCUMENT -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            StoredKind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Gagal membuat file")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: throw IOException("Gagal membuka file")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null) // jangan tinggalkan file setengah jadi
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(
        name: String, mime: String, kind: StoredKind, write: (OutputStream) -> Unit
    ): Uri {
        val dir = File(Environment.getExternalStoragePublicDirectory(kind.publicDir), FOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Gagal membuat folder")

        var file = File(dir, name)
        if (file.exists()) {
            val stem = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.')
            var i = 1
            while (file.exists()) {
                file = File(dir, "${stem}_$i.$ext")
                i++
            }
        }
        try {
            FileOutputStream(file).use(write)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private companion object {
        const val FOLDER = "ScanApp"
    }
}