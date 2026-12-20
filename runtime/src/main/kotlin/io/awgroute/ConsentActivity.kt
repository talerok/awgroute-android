package io.awgroute

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.lifecycle.lifecycleScope
import io.awgroute.domain.*
import kotlinx.coroutines.*

fun Context.needsLocalAccess(settings: Settings): Boolean {
    if (Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    ) return false
    return settings.needsLan
}

class ConsentActivity : ComponentActivity() {
    private val localPermission = registerForActivityResult(RequestPermission()) { allowed ->
        if (allowed) prepareVpn() else {
            graph.notifyUser("Для локального сервера или прямого доступа к LAN нужно разрешение на локальную сеть")
            finish()
        }
    }

    private fun prepareVpn() {
        val intent = VpnService.prepare(this)
        if (intent == null) startTunnel() else request.launch(intent)
    }

    private val request = registerForActivityResult(StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startTunnel() else {
            graph.notifyUser("Android не разрешил запуск VPN")
            finish()
        }
    }

    private fun startTunnel() {
        graph.command(TunnelService.START)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        lifecycleScope.launch {
            val settings = withContext(Dispatchers.IO) { runCatching { graph.store.load() }.getOrNull() }
            if (settings?.selected == null) {
                startActivity(graph.homeIntent())
                finish()
            } else if (Build.VERSION.SDK_INT >= 37 && needsLocalAccess(settings)) {
                localPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else prepareVpn()
        }
    }
}
