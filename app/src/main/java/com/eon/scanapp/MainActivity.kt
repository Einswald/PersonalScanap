package com.eon.scanapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.eon.scanapp.data.storage.TempFileCleaner
import com.eon.scanapp.ui.ScanSessionViewModel
import com.eon.scanapp.ui.navigation.AppNavHost
import com.eon.scanapp.ui.theme.ScanAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val session: ScanSessionViewModel by viewModels()

    private val legacyStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Hanya saat start baru, bukan saat Activity dibuat ulang (rotasi) agar sesi yang berjalan aman
        if (savedInstanceState == null) {
            lifecycleScope.launch(Dispatchers.IO) { TempFileCleaner.cleanStale(applicationContext) }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        setContent {
            ScanAppTheme {
                AppNavHost(session)
            }
        }
    }
}