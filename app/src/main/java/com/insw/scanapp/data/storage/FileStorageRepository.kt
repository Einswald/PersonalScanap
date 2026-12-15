package com.insw.scanapp.data.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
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

    fun renamePdf(uri: Uri, newName: String): Result<Uri> = runCatching {
        val name = sanitizePdfName(newName) ?: throw IOException("Nama tidak valid")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) renameScoped(uri, name)
        else renameLegacy(uri, name)
    }

    private fun renameScoped(uri: Uri, name: String): Uri {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
        val rows = try {
            context.contentResolver.update(uri, values, null, null)
        } catch (e: Exception) {
            throw IOException("Nama sudah dipakai atau tidak bisa diganti")
        }
        if (rows == 0) throw IOException("Gagal mengganti nama")
        return uri // URI MediaStore tidak berubah
    }

    @Suppress("DEPRECATION")
    private fun renameLegacy(uri: Uri, name: String): Uri {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(StoredKind.DOCUMENT.publicDir),
            FOLDER
        )
        val currentName = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: throw IOException("File tidak ditemukan")

        val from = File(dir, currentName)
        val to = File(dir, name)
        if (from.name == to.name) return uri
        // Penyimpanan eksternal tidak membedakan huruf besar/kecil: "ktp" -> "KTP" bukan bentrok
        if (!from.name.equals(to.name, ignoreCase = true) && to.exists()) {
            throw IOException("Nama sudah dipakai")
        }
        if (!from.exists() || !from.renameTo(to)) throw IOException("Gagal mengganti nama")

        MediaScannerConnection.scanFile(
            context,
            arrayOf(from.absolutePath, to.absolutePath),
            arrayOf("application/pdf", "application/pdf"),
            null
        )
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", to)
    }

    fun savePdf(displayName: String? = null, write: (OutputStream) -> Unit): Result<Uri> =
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val name = sanitizePdfName(displayName) ?: "Scan_$stamp.pdf"
            save(name, "application/pdf", StoredKind.DOCUMENT, write)
        }

    private fun sanitizePdfName(input: String?): String? {
        val cleaned = input.orEmpty()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .replace(Regex("(?i)\\.pdf$"), "")
            .trim()
            .trimStart('.')
            .trimEnd('.', ' ')
            .take(80)
            .trim()
        return if (cleaned.isBlank()) null else "$cleaned.pdf"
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