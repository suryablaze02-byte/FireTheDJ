package com.autodj.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.autodj.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A FireTheDJ release on GitHub with a Windows download. */
data class Release(val version: String, val notes: List<String>, val apkUrl: String, val sizeBytes: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class NeedsPermission(val release: Release) : UpdateState
    data class Downloading(val release: Release, val read: Long) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val reason: String, val release: Release?) : UpdateState
}

/** Looks for a newer Windows release once a day; "Download" opens its installer in the browser. */
object Updates {
    private const val REPO = "suryablaze02-byte/FireTheDJ"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val _lastChecked = MutableStateFlow(0L)
    val lastChecked: StateFlow<Long> = _lastChecked
    val current: String get() = BuildConfig.VERSION_NAME

    private fun prefs(c: Context) = c.getSharedPreferences("updates", 0)
    fun autoCheckEnabled(c: Context) = prefs(c).getBoolean("auto", true)
    fun setAutoCheck(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()
    fun dismissed(c: Context): String? = prefs(c).getString("dismissed", null)
    fun dismiss(c: Context, version: String) = prefs(c).edit().putString("dismissed", version).apply()

    fun autoCheck(c: Context) {
        _lastChecked.value = prefs(c).getLong("lastChecked", 0)
        if (autoCheckEnabled(c) && System.currentTimeMillis() - _lastChecked.value > DAY_MS) check(c)
    }

    fun check(c: Context) {
        if (_state.value == UpdateState.Checking) return
        _state.value = UpdateState.Checking
        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { latest() } }
            _lastChecked.value = System.currentTimeMillis()
            prefs(c).edit().putLong("lastChecked", _lastChecked.value).apply()
            _state.value = found.fold(
                { r -> if (r != null && newer(r.version, current)) UpdateState.Available(r) else UpdateState.UpToDate },
                {
                    Log.w("AutoDJ", "update check failed", it)
                    UpdateState.Failed("Couldn't reach GitHub. Check the connection and try again.", null)
                },
            )
        }
    }

    fun install(c: Context, release: Release) = c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.apkUrl)))
    fun openInstallPermission(c: Context) = Unit
    fun cancel() = Unit

    /** The latest release's Windows installer, or null when that release has none. */
    private fun latest(): Release? {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val assets = json.getJSONArray("assets")
        val file = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").startsWith("FireTheDJ-Windows-") && it.getString("name").endsWith(".exe") } ?: return null
        val notes = json.optString("body").lines().map { it.trim() }.filter { it.startsWith("- ") || it.startsWith("* ") }.map { it.drop(2).replace("**", "") }.take(6)
        return Release(json.getString("tag_name").removePrefix("v"), notes, file.getString("browser_download_url"), file.optLong("size"))
    }

    internal fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
        return false
    }
}
