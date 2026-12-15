package com.insw.scanapp.data.storage

import android.content.Context

object TempFileCleaner {

    private val PREFIXES = listOf("scan_temp_", "scan_crop_", "pdf_out_", "pdf_src_")
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    /** Hapus sisa file sementara yang tertinggal (proses dimatikan sistem, crash, dsb.). */
    fun cleanStale(context: Context) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && PREFIXES.any { f.name.startsWith(it) } && f.lastModified() < cutoff) {
                f.delete()
            }
        }
    }
}