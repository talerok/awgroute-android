package io.awgroute

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.awgroute.presentation.AwgViewModel
import io.awgroute.presentation.Request
import kotlinx.coroutines.launch

abstract class RouteActivity : ComponentActivity() {
    protected val model: AwgViewModel by viewModels {
        val client = graph
        viewModelFactory { initializer { AwgViewModel(client) } }
    }

    private val notifications = registerForActivityResult(RequestPermission()) { requestConsent() }
    private val lan = registerForActivityResult(RequestPermission()) { allowed ->
        if (!allowed) graph.notifyUser("Без разрешения Android блокирует доступ к локальной сети")
    }
    private val profilePicker = registerForActivityResult(OpenDocument()) { it?.let { model.addProfile(it.toString()) } }
    private val profileFallback = registerForActivityResult(GetContent()) { it?.let { model.addProfile(it.toString()) } }
    private val rulesPicker = registerForActivityResult(OpenDocument()) { it?.let { model.readRules(it.toString()) } }
    private val rulesFallback = registerForActivityResult(GetContent()) { it?.let { model.readRules(it.toString()) } }
    private val rulesWriter = registerForActivityResult(CreateDocument("application/json")) {
        it?.let { model.writeRules(it.toString()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.effects.collect { request ->
                    when (request) {
                        Request.CONNECT -> connect()
                        Request.PROFILE -> pick(false)
                        Request.READ_RULES -> pick(true)
                        Request.WRITE_RULES -> exportRules()
                        Request.VPN_SETTINGS -> openVpnSettings()
                        Request.WIDGET, Request.TILE -> shortcut(request)
                    }
                }
            }
        }
        lifecycleScope.launch {
            graph.settings.collect { current ->
                if (Build.VERSION.SDK_INT >= 37 && current != null && graph.tunnel.value.running &&
                    needsLocalAccess(current) && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) lan.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        graph.recoverOnForeground()
    }

    protected open fun shortcut(request: Request) = Unit

    private fun openVpnSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_VPN_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            graph.notifyUser("Откройте настройки VPN в системном меню устройства")
        }
    }

    private fun connect() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        else requestConsent()
    }

    private fun requestConsent() = startActivity(Intent(this, ConsentActivity::class.java))

    private fun canPick(action: String, mime: String): Boolean =
        Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).resolveActivity(packageManager) != null

    private fun pick(rules: Boolean) {
        try {
            when {
                canPick(Intent.ACTION_OPEN_DOCUMENT, "*/*") ->
                    (if (rules) rulesPicker else profilePicker).launch(arrayOf("*/*"))
                canPick(Intent.ACTION_GET_CONTENT, "*/*") ->
                    (if (rules) rulesFallback else profileFallback).launch("*/*")
                else -> missingPicker()
            }
        } catch (_: ActivityNotFoundException) {
            missingPicker()
        }
    }

    private fun missingPicker() {
        graph.notifyUser("Нет файлового менеджера для открытия документа")
    }

    private fun exportRules() {
        try {
            if (canPick(Intent.ACTION_CREATE_DOCUMENT, "application/json")) rulesWriter.launch("rules.json")
            else missingPicker()
        } catch (_: ActivityNotFoundException) {
            missingPicker()
        }
    }
}
