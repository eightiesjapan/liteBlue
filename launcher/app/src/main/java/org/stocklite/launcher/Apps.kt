package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.Executors

/** [system] = built into Android: can't be uninstalled. */
class AppEntry(val label: String, val component: ComponentName, val icon: ImageBitmap?, val system: Boolean)

/**
 * Installed apps (anything with a launcher icon, except liteBlue itself). Kept current by a package
 * receiver: an app installed or removed while liteBlue runs shows up / disappears at once, no rescan.
 */
object Apps {
    var list by mutableStateOf<List<AppEntry>>(emptyList())
        private set
    var ready by mutableStateOf(false)
        private set

    private const val ICON_PX = 160
    private val worker = Executors.newSingleThreadExecutor()
    private val icons = HashMap<String, Pair<Long, ImageBitmap?>>()   // package -> (lastUpdateTime, icon)
    private var started = false

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (!started) {
            started = true
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = refresh(app)
            }, f, Context.RECEIVER_EXPORTED)
        }
        refresh(app)
    }

    fun refresh(ctx: Context) = worker.execute {
        val t0 = System.nanoTime()
        val pm = ctx.packageManager
        val acts = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val out = ArrayList<AppEntry>()
        val seen = HashSet<String>()
        for (ri in acts) {
            val ai = ri.activityInfo ?: continue
            if (ai.packageName == ctx.packageName) continue
            seen += ai.packageName
            val updated = runCatching { pm.getPackageInfo(ai.packageName, 0).lastUpdateTime }.getOrDefault(0L)
            val key = ai.packageName + "/" + ai.name
            val icon = icons[key]?.takeIf { it.first == updated }?.second ?: runCatching {
                val d = ri.loadIcon(pm)
                val b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, ICON_PX, ICON_PX); d.draw(Canvas(b))
                b.prepareToDraw(); b.asImageBitmap()
            }.getOrNull().also { icons[key] = updated to it }
            out += AppEntry(ri.loadLabel(pm).toString(), ComponentName(ai.packageName, ai.name), icon,
                ai.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0)
        }
        icons.keys.retainAll { it.substringBefore('/') in seen }
        list = out.sortedBy { it.label.lowercase() }
        ready = true
        Own.check()
        Log.i("LiteBlue", "apps: ${out.size} in ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    fun launch(ctx: Context, a: AppEntry): String? = try {
        ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(a.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        null
    } catch (e: Exception) { "Could not open ${a.label}" }

    /** Apps liteBlue plays games with, or needs for its buttons: uninstalling one gets an extra warning. */
    private val needed = mapOf(
        "com.retroarch" to "Most of your games run in it, and its settings would be lost.",
        "com.retroarch.aarch64" to "Most of your games run in it, and its settings would be lost.",
        "com.armsx2" to "Your PlayStation 2 games run in it, and its settings and memory cards could be lost.",
        "me.magnum.melonds" to "Your Nintendo DS games run in it, and its settings would be lost.",
        "org.stocklite.helper" to "The side button and double-tapping Home would stop working.",
    )

    /** X, or a finger held on an app. */
    fun menu(act: Activity, a: AppEntry) { val here = Own.has(a.component.packageName)
        LightAsk.open(a.label, if (emotionScreen) aboutApp(act, a) else "What would you like to do?", listOfNotNull(
            Ask("Open", "Start the app") { if (emotionScreen) AppFly.open(a) else launch(act, a)?.let { Nav.message = it } },
            if (here) Ask("Change it in Systems", "Its name, year, picture and place") { Own.add(act, a) } else Ask("Add to Systems", "Show it next to your consoles, with a picture") { Own.add(act, a) },
            Ask("App info", "Android's page: storage, permissions, notifications") { open(act, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri(a))) },
            if (a.system) null else Ask("Uninstall", "Android asks you first") { uninstall(act, a) },
        ), a.icon) }

    private fun uri(a: AppEntry) = Uri.fromParts("package", a.component.packageName, null)
    private fun open(act: Activity, i: Intent) { try { act.startActivity(i) } catch (e: Exception) { Nav.message = "Android could not open that" } }

    /** Android asks "Do you want to uninstall this app?" itself; the list updates by itself afterwards. */
    private fun uninstall(act: Activity, a: AppEntry) {
        fun go() = open(act, Intent(Intent.ACTION_DELETE, uri(a)))
        val why = needed[a.component.packageName] ?: return go()
        AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("liteBlue needs ${a.label}")
            .setMessage("$why\n\nUninstall it anyway?")
            .setPositiveButton("Uninstall") { _, _ -> go() }
            .setNegativeButton("Keep it", null).show()
            .getButton(AlertDialog.BUTTON_NEGATIVE)?.let { b -> b.isFocusableInTouchMode = true; b.requestFocus() }
    }
}
