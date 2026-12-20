package io.awgroute

import android.content.Context
import io.awgroute.domain.Launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only a random profile id and a lifecycle reason. No profile contents. */
internal class SessionIntentStore(private val context: Context) {
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val preferences by lazy { context.getSharedPreferences("vpn-session", Context.MODE_PRIVATE) }

    suspend fun savedId() = withContext(io) { preferences.getString("profile", null) }

    // The result of commit() must be checked before the service starts.
    @android.annotation.SuppressLint("ApplySharedPref", "UseKtx")
    suspend fun save(id: String?, reason: Launch) = withContext(io) {
        check(preferences.edit().putString("profile", id).putString("reason", reason.name).commit())
    }
}
