package org.stocklite.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.io.File

/**
 * frontBlue is one app for two kinds of handhelds. Where the liteBlue patch has set everything up ([patched]) it works by itself: the ROMs folder,
 * the BIOS files, the cores. On its own (GammaOS, stock Android, ...) the user connects things here: Settings > Games and emulators. It then copies
 * nothing without asking, and never refuses a game for good: people keep their BIOS files and cores where they like.
 */
object Setup {
    /** A folder the user chose. [system] = its games are all for this system, null = one folder per system inside. */
    class Folder(val path: String, val system: String?)
    /** [Folder.system] of a folder with loose games: every file is sorted by what it is. */
    const val MIXED = "*"

    /** Set up by the liteBlue patch (or being set up right now). Dev flag "standalone" = behave as if not. */
    var patched by mutableStateOf(true); private set
    var folders by mutableStateOf<List<Folder>>(emptyList()); private set
    var row by mutableIntStateOf(0)

    private lateinit var app: Context
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("setup", Context.MODE_PRIVATE) }

    fun init(ctx: Context) {
        app = ctx.applicationContext
        look()
        folders = prefs.getStringSet("folders", null).orEmpty().map { l -> l.split('\n').let { Folder(it[0], it.getOrNull(1)) } }.sortedBy { it.path }
    }
    /** Looked at again whenever frontBlue comes to the front: the patch may have been installed since. */
    fun look() {
        val p = !Dev.on("standalone") && (!Launch.global(app, "liteblue_version").isNullOrEmpty() || Launch.global(app, "liteblue_busy") == "1")
        if (p != patched) { patched = p; Library.foldersChanged() }
    }

    /** The first start without the patch: frontBlue finds everything itself ([First]), once. */
    fun first() {
        if (patched) return
        pictures()
        if (shown || prefs.getBoolean("seen", false) && !Dev.on("first-question")) return
        shown = true
        Nav.goHome(); if (First.page == null) First.begin()
    }
    fun seen() = prefs.edit().putBoolean("seen", true).apply()
    /** Without files access yet, and nothing set up: the welcome page does the asking. */
    val fresh get() = !patched && !prefs.getBoolean("seen", false)
    /** An app that needs its games folder once: the user knows. */
    fun told(pkg: String) = prefs.getBoolean("told $pkg", false)
    fun tell(pkg: String) = prefs.edit().putBoolean("told $pkg", true).apply()

    /** RetroArch hangs when it is told to use a core it doesn't have, so frontBlue asks to see the cores before the first game. Only once. */
    var askedCores: Boolean
        get() = prefs.getBoolean("asked cores", false)
        set(v) = prefs.edit().putBoolean("asked cores", v).apply()

    // ---- folders

    private fun save(list: List<Folder>) {
        folders = list.sortedBy { it.path }
        prefs.edit().putStringSet("folders", folders.map { if (it.system == null) it.path else it.path + "\n" + it.system }.toSet()).apply()
        Library.foldersChanged()
    }

    internal fun add(act: Activity, then: () -> Unit = {}) = Picker.openFolders("Where are your games?") { f -> Thread {
        val inside = f.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { Library.systemFor(it.name) }.distinct()
        val self = Library.systemFor(f.name)
        Art.onMain {
            Picker.close()
            when {
                inside.isNotEmpty() -> { put(Folder(f.path, null)); Nav.message = if (inside.size == 1) "1 system found: ${inside[0].name}" else "${inside.size} systems found" }
                self != null -> { put(Folder(f.path, self.id)); Nav.message = "Added for ${self.name}" }
                // A folder with a name frontBlue doesn't know: the user says what is in it.
                else -> ask(act, "Which system are the games in \"${f.name}\" for?", Library.allSystems().sortedBy { it.name.lowercase() }
                    .map { d -> d.name to { put(Folder(f.path, d.id)); Nav.message = "Added for ${d.name}"; then() } })
            }
            if (inside.isNotEmpty() || self != null) then()
        }
    }.start() }
    private fun put(f: Folder) = addAll(listOf(f))
    internal fun addAll(new: List<Folder>) = save(folders.filter { f -> new.none { it.path == f.path && (it.system == MIXED) == (f.system == MIXED) } } + new)
    /** The setup page is on screen. */
    internal fun onPage() = Nav.tab == Tab.Settings && Nav.settingsPage == 9

    private fun remove(act: Activity, f: Folder) = ask(act, "Take \"${File(f.path).name}\" off the list? Your files stay where they are.",
        listOf("Keep it" to {}, "Take it off" to { save(folders - f) }))

    /** "SD card / Games / SNES" */
    fun nice(path: String): String {
        val p = path.trim('/').split('/')
        val inner = p.getOrNull(1) == "emulated"
        return (listOf(if (inner) "Internal storage" else "SD card") + p.drop(if (inner) 3 else 2)).joinToString("  /  ")
    }

    // ---- the page

    class Line(val title: String, val text: String, val action: String, val run: (Activity) -> Unit)

    fun lines(): List<Line> = buildList {
        val s = Scan.status
        add(if (s == null) Line("Scan for games", "Finds the games on your SD card and internal storage", "A  Scan") { Scan.press(it) }
            else Line("Looking for games", s, "A  Stop") { Scan.press(it) })
        // Found by itself: a folder called ROMs at the top of the card or the internal storage.
        for (r in Library.autoRoots()) if (folders.none { it.path == r.path }) add(Line(nice(r.path), "Found by itself, one folder for each system", "", {}))
        val loose = folders.filter { it.system == MIXED }
        if (loose.isNotEmpty()) add(Line("Loose games", (if (loose.size == 1) nice(loose[0].path) else "Found in ${loose.size} folders") + ", sorted by system", "A  Remove") { act ->
            ask(act, "Take the loose games off the list? Your files stay where they are.", listOf("Keep them" to {}, "Take them off" to { save(folders - loose.toSet()) })) })
        for (f in folders - loose.toSet()) add(Line(nice(f.path), if (!File(f.path).isDirectory) "Not there right now (is the SD card in?)" else if (f.system == null) "One folder for each system"
            else "Games for ${Library.allSystems().firstOrNull { it.id == f.system }?.name ?: f.system}", "A  Remove") { remove(it, f) })
        add(Line("Add a games folder yourself", "Your ROMs folder, or the folder of just one system", "A  Choose") { add(it) })
        if (Cores.twoRetroArchs) add(Line("Playing with ${Cores.retroArchName}", "You have two RetroArchs. frontBlue uses this one", "A  Switch") { Cores.switchRetroArch(); Nav.message = "Now playing with ${Cores.retroArchName}" })
        if (!Cores.retroArch) add(Line("RetroArch is not installed", "Most systems need it. Get it from retroarch.com, open it once and download your cores", "", {}))
        else if (Cores.allowed()) add(Line("RetroArch cores", "frontBlue sees which cores you have. Press X on a system to pick one", "", {}))
        else add(Line("Let frontBlue see your RetroArch cores", "Android asks once: Use this folder, then Allow", "A  Allow") { askedCores = true; (it as? MainActivity)?.askForCores() })
        add(Line("BIOS files", "frontBlue finds them on your card. \"Check everything again\" copies new ones", "", {}))
        if (!isHome()) add(Line("Make frontBlue your Home screen", "The handheld then starts straight into it", "A  Open") {
            try { it.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) } catch (e: Exception) { Nav.message = "Android could not open that" } })
        add(Line("Check everything again", "Games, emulators, cores and BIOS files, like on the first start", "A  Check") { First.look() })
    }

    private fun isHome() = app.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == app.packageName

    fun onKey(act: Activity?, code: Int, repeat: Int): Boolean {
        val n = lines().size
        row = row.coerceIn(0, n - 1)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) row-- else if (repeat == 0) row = n - 1
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < n - 1) row++ else if (repeat == 0) row = 0
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (repeat == 0) act?.let { lines().getOrNull(row)?.run?.invoke(it) }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
            else -> return false
        }
        return true
    }

    // ---- system pictures

    /** The app for people without the patch brings the system pictures along (assets/pictures); the patch copies them itself.
     *  After an update the pictures that changed are replaced; the user's own ones are elsewhere (art/mine) and stay. */
    fun pictures() {
        if (unpacking) return
        unpacking = true
        val done = prefs.getInt("pictures", 0) == BuildConfig.VERSION_CODE       // this version's pictures are all there: only fill gaps
        Thread {
            runCatching {
                val from = app.assets; val art = app.getExternalFilesDir("art") ?: return@runCatching
                var n = 0; var failed = false
                for (kind in listOf("logos", "systems", "hardware")) for (name in from.list("pictures/$kind").orEmpty()) {
                    val to = File(File(art, kind).apply { mkdirs() }, name)
                    if (done && to.isFile) continue
                    val new = from.open("pictures/$kind/$name").use { it.readBytes() }
                    // The same picture is not written again: its small copies stay good.
                    if (to.isFile && to.length() == new.size.toLong() && to.readBytes().contentEquals(new)) continue
                    val part = File(to.path + ".part")
                    part.writeBytes(new)
                    if (!part.renameTo(to)) { part.delete(); failed = true; continue }
                    n++
                    // The same system's older picture with another ending would win or stay behind.
                    val id = name.substringBeforeLast('.')
                    for (e in listOf("jpg", "jpeg", "png", "webp")) File(to.parentFile, "$id.$e").let { if (it != to) it.delete() }
                }
                if (!failed) prefs.edit().putInt("pictures", BuildConfig.VERSION_CODE).apply()
                if (n > 0) { Log.i("LiteBlue", "system pictures: $n unpacked"); Art.changed(null) }
            }.onFailure { Log.w("LiteBlue", "system pictures", it) }
        }.start()
    }
    private var unpacking = false
    private var shown = false
}

@Composable
internal fun SetupPage(u: Units) {
    val ctx = LocalContext.current
    Library.checkedAt; Library.systems          // read again when the folders were looked at (card in or out)
    val lines = Setup.lines()
    val at = Setup.row.coerceIn(0, lines.size - 1)
    Heading(u, 80f, 26f, "Games and emulators")
    val first = (at - 3).coerceIn(0, (lines.size - 6).coerceAtLeast(0))
    lines.drop(first).take(6).forEachIndexed { k, l ->
        val i = first + k
        SettingRow(u, 86f + k * 92f, l.title, l.text, l.action, i == at, h = 84f) { if (Setup.row == i) l.run(ctx as Activity) else Setup.row = i }
    }
    BasicText("B  Back" + if (lines.size > 6) "          ${at + 1} / ${lines.size}" else "", Modifier.offset(x = u.dp(80f), y = u.dp(660f)).width(u.dp(620f)), style = style(u, 20f, color = C.text2))
}
