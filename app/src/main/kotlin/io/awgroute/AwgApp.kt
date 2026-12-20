package io.awgroute

import android.content.Intent
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class AwgApp : RouteApplication() {
    override fun homeIntent() = Intent(this, MainActivity::class.java)

    override fun onCreate() {
        super.onCreate()
        io.launch {
            combine(settings, tunnel) { data, state -> data to state }.collect { (data, state) ->
                runCatching { TunnelWidget.render(this@AwgApp, data, state) }
            }
        }
    }
}
