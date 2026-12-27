package org.stocklite.launcher

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * New versions, looked up on the project's release page: once a day in the background, or with A in Settings. Nothing about the user is sent.
 * Without the patch frontBlue updates itself: it downloads the new version, checks it, and Android asks before it installs it (and only takes one
 * signed with our key). With the patch the PC installer updates everything together, so frontBlue only says that a new liteBlue is out.
 */
object Updates {
    private const val PAGE = "https://api.github.com/repos/eightiesjapan/liteBlue/releases?per_page=20"
    private const val DAY = 24 * 3600_000L
    private const val DONE = "org.stocklite.launcher.UPDATE_RESULT"

    /** A newer version. [url] is empty for liteBlue (updated from the PC). */
    class New(val version: String, val news: String, val url: String, val size: Long, val sha256: String)
    sealed interface State {
        data object Idle : State
        data object Looking : State
        data object Latest : State
        data class Loading(val part: Float) : State
        data object Installing : State
        data class Failed(val why: String) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    var new by mutableStateOf<New?>(null); private set

    private lateinit var app: Context
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    @Volatile private var run = 0                 // a stopped download sees that it is no longer the current one
    private var wantsPermission = false
    private var listening = false

    fun init(ctx: Context) { app = ctx.applicationContext }

    /** frontBlue came to the front. */
    fun front(act: Activity) {
        if (Setup.fresh) return
        // Freshly updated: said once.
        val before = prefs.getInt("code", 0)
        if (before != BuildConfig.VERSION_CODE) {
            prefs.edit().putInt("code", BuildConfig.VERSION_CODE).apply()
            File(app.cacheDir, "update").deleteRecursively()
            if (before in 1 until BuildConfig.VERSION_CODE && !Setup.patched) Nav.message = "frontBlue is up to date now: ${BuildConfig.VERSION_NAME}"
        }
        // Android's own question may have been closed without an answer.
        if (state == State.Installing) state = State.Idle
        if (wantsPermission) { wantsPermission = false; if (app.packageManager.canRequestPackageInstalls()) get(act) }
        else if (state == State.Idle && new == null && !busy()) {
            // abs: the clock of a handheld without Wi-Fi can be months off
            if (kotlin.math.abs(System.currentTimeMillis() - prefs.getLong("looked", 0)) > DAY && online()) look(quiet = true)
        }
    }
    /** The PC installer is at work right now. */
    private fun busy() = Launch.global(app, "liteblue_busy") == "1"

    fun mine(): String = if (Setup.patched) Launch.global(app, "liteblue_version").orEmpty().ifEmpty { BuildConfig.VERSION_NAME } else BuildConfig.VERSION_NAME

    /** A on the row in Settings. */
    fun press(act: Activity) {
        when {
            state is State.Loading -> { run++; state = State.Idle }
            state == State.Looking || state == State.Installing -> {}
            new == null -> look(quiet = false)
            Setup.patched -> Nav.message = "Download it on your PC and run install.bat"
            else -> get(act)
        }
    }

    // ---- looking

    private fun look(quiet: Boolean) {
        if (!online()) { if (!quiet) state = State.Failed("No internet. Connect to Wi-Fi first"); return }
        val patched = Setup.patched; val mine = mine()
        if (!quiet) state = State.Looking
        Thread {
            val r = runCatching { newest(JSONArray(open(page()).use { it.readBytes().decodeToString() }), patched) }
            Art.onMain {
                r.onSuccess { n ->
                    prefs.edit().putLong("looked", System.currentTimeMillis()).apply()
                    new = n?.takeIf { compare(it.version, mine) > 0 }
                    if (state == State.Looking) state = if (new == null) State.Latest else State.Idle
                }.onFailure {
                    Log.w("LiteBlue", "updates: ${it.javaClass.simpleName} ${it.message}")
                    if (!quiet) state = State.Failed("Could not look for updates. Try again later")
                }
            }
        }.start()
    }

    /** The newest release: for the patch the release itself, else the newest one that has frontBlue-<version>.apk. */
    internal fun newest(list: JSONArray, patched: Boolean): New? {
        var best: New? = null
        for (i in 0 until list.length()) {
            val rel = list.getJSONObject(i)
            if (rel.optBoolean("draft")) continue
            val news = news(rel.optString("body"))
            var n: New? = null
            if (patched) Regex("v?(\\d+(?:\\.\\d+){1,3})").matchEntire(rel.optString("tag_name"))?.let { n = New(it.groupValues[1], news, "", 0, "") }
            else {
                val files = rel.optJSONArray("assets") ?: continue
                for (k in 0 until files.length()) {
                    val f = files.getJSONObject(k)
                    val v = Regex("frontBlue-(\\d+(?:\\.\\d+){1,3})\\.apk").matchEntire(f.optString("name")) ?: continue
                    n = New(v.groupValues[1], news, f.getString("browser_download_url"), f.optLong("size"), f.optString("digest").removePrefix("sha256:"))
                }
            }
            val x = n ?: continue
            if (best == null || compare(x.version, best.version) > 0) best = x
        }
        return best
    }

    /** The first real sentence of the release text. */
    private fun news(body: String) = body.lines().map { it.trim().trimStart('-', '*', ' ').replace("**", "").replace("`", "") }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") && !it.startsWith("<") }.orEmpty()

    internal fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0); if (d != 0) return d }
        return 0
    }

    // ---- downloading and installing

    private fun get(act: Activity) {
        val n = new ?: return
        if (!app.packageManager.canRequestPackageInstalls()) {
            // Android's rule, once: this app may install apps. Coming back with a yes goes straight on.
            wantsPermission = true
            Nav.message = "Allow it once, then go back"
            try { act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) }
            catch (e: Exception) { wantsPermission = false; state = State.Failed("Android could not open that") }
            return
        }
        val me = ++run
        state = State.Loading(0f)
        Thread {
            val dir = File(app.cacheDir, "update").apply { mkdirs() }
            val apk = File(dir, "frontBlue-${n.version}.apk")
            val why: String? = try {
                if (!(apk.isFile && right(apk, n))) load(n, apk, me)
                if (run != me) return@Thread
                if (!right(apk, n)) { apk.delete(); "The download was not complete. Try again" }
                else if (!newer(apk)) { apk.delete(); "That file is not a newer frontBlue" }
                else null
            } catch (e: Exception) {
                Log.w("LiteBlue", "update: ${e.javaClass.simpleName} ${e.message}")
                if (dir.usableSpace < n.size * 2) "Not enough free space" else "The download stopped. Check Wi-Fi and try again"
            }
            if (run != me) return@Thread
            Art.onMain { state = if (why == null) State.Installing else State.Failed(why) }
            if (why == null) try { install(apk) } catch (e: Exception) {
                Log.w("LiteBlue", "update install: ${e.javaClass.simpleName} ${e.message}")
                Art.onMain { state = State.Failed("Android could not install it") }
            }
        }.start()
    }

    private fun load(n: New, to: File, me: Int) {
        val part = File(to.path + ".part")
        open(n.url).use { i -> part.outputStream().use { o ->
            val buf = ByteArray(128 * 1024); var got = 0L; var shown = -1
            while (true) {
                val k = i.read(buf); if (k < 0) break
                if (run != me) { part.delete(); return }
                o.write(buf, 0, k); got += k
                val p = if (n.size > 0) (got * 100 / n.size).toInt().coerceIn(0, 100) else 0
                if (p != shown) { shown = p; Art.onMain { if (run == me && state is State.Loading) state = State.Loading(p / 100f) } }
            }
        } }
        to.delete(); part.renameTo(to)
    }

    /** Complete, and the very file that was published. */
    private fun right(f: File, n: New): Boolean {
        if (n.size > 0 && f.length() != n.size) return false
        if (n.sha256.isEmpty()) return true
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(128 * 1024); while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k) } }
        return md.digest().joinToString("") { "%02x".format(it) }.equals(n.sha256, ignoreCase = true)
    }
    private fun newer(f: File): Boolean {
        val p = app.packageManager.getPackageArchiveInfo(f.path, 0) ?: return false
        return p.packageName == app.packageName && p.longVersionCode > BuildConfig.VERSION_CODE
    }

    /** Hands the file to Android. Its question comes back as an intent to open; after a yes Android closes frontBlue and replaces it. */
    private fun install(apk: File) {
        listen()
        val pi = app.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(app.packageName); setSize(apk.length()) })
        pi.openSession(id).use { s ->
            s.openWrite("frontBlue", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            s.commit(PendingIntent.getBroadcast(app, id, Intent(DONE).setPackage(app.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
    }

    private fun listen() {
        if (listening) return
        listening = true
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let {
                        try { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { state = State.Failed("Android could not install it") }
                    }
                    PackageInstaller.STATUS_SUCCESS -> state = State.Idle
                    PackageInstaller.STATUS_FAILURE_ABORTED -> state = State.Idle       // "Cancel"
                    else -> { Log.w("LiteBlue", "update refused: $s ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                        state = State.Failed(if (s == PackageInstaller.STATUS_FAILURE_STORAGE) "Not enough free space" else "Android could not install it") }
                }
            }
        }, IntentFilter(DONE), Context.RECEIVER_NOT_EXPORTED)
    }

    // ---- the network

    /** Dev flag "update-test": a stand-in for the release page, put into the app's folder over USB. The file still has to be signed with our key. */
    private fun page() = if (Dev.on("update-test")) Uri.fromFile(File(app.getExternalFilesDir(null), "update-test.json")).toString() else PAGE

    private fun open(url: String): InputStream {
        val c = URL(url).openConnection().apply { connectTimeout = 15_000; readTimeout = 40_000; setRequestProperty("User-Agent", "frontBlue") }
        if (c is HttpURLConnection) {
            if (c.responseCode != 200) { val code = c.responseCode; c.disconnect(); throw java.io.IOException("answer $code") }
        } else if (!Dev.on("update-test")) throw java.io.IOException("not a web address")
        return c.getInputStream()
    }

    private fun online(): Boolean {
        if (Dev.on("update-test")) return true
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
