package io.github.f0c.k10bleplus

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import io.github.f0c.k10bleplus.store.RadioViewModel
import io.github.f0c.k10bleplus.ui.MainScreen
import io.github.f0c.k10bleplus.ui.theme.K10BlePlusTheme
import org.osmdroid.config.Configuration

class MainActivity : AppCompatActivity() {
    private val viewModel: RadioViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPhoneLocation()
        viewModel.ble.attemptAutoReconnect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        Configuration.getInstance().userAgentValue = packageName
        requestRequiredPermissions()

        setContent {
            K10BlePlusTheme {
                MainScreen(vm = viewModel)
            }
        }
    }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}
