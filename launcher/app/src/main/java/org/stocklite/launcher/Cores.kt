package org.stocklite.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.view.KeyEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * Which emulator plays a system: liteBlue's own choice (assets/systems.txt) or the user's (X on a system).
 * RetroArch keeps its cores in a private folder, but shares it through Android's folder picker: the user allows it once,
 * after that every look is live, so a core downloaded later shows up by itself.
 */
object Cores {
    /**
     * RetroArch comes as two apps: "RetroArch (AArch64)" (website, liteBlue, built into some handhelds) and plain "RetroArch" (Play Store, website).
     * With both there: the user's choice (Setup), else the one that didn't come with the handheld, else the one installed last.
     */
    val RA: String get() {
        val now = android.os.SystemClock.uptimeMillis()
        if (ra == null || now - raAt > 3000) { ra = findRa(); raAt = now }
        return ra!!
    }
    @Volatile private var ra: String? = null; @Volatile private var raAt = 0L
    private val RAS = listOf("com.retroarch.aarch64", "com.retroarch")
    private fun ras() = RAS.mapNotNull { runCatching { app.packageManager.getPackageInfo(it, 0) }.getOrNull() }
    private fun findRa(): String {
        val there = ras()
        if (there.size < 2) return there.firstOrNull()?.packageName ?: RAS[0]
        prefs.getString("retroarch", null)?.let { c -> if (there.any { it.packageName == c }) return c }
        return there.sortedWith(compareBy({ p -> p.applicationInfo?.let { builtIn(it) } == true }, { p -> -p.firstInstallTime })).first().packageName
    }
    /** Both kinds are installed. */
    val twoRetroArchs get() = ras().size > 1
    val retroArchName: String get() = runCatching { app.packageManager.run { getApplicationLabel(getApplicationInfo(RA, 0)).toString() } }.getOrDefault("RetroArch")
    fun switchRetroArch() { val to = RAS.first { it != RA }; prefs.edit().putString("retroarch", to).apply(); ra = null; have = null }
    private val DOCS get() = "$RA.documents"
    private val FOLDER get() = "/data/user/0/$RA/cores"
    private const val END = "_libretro_android.so"
    const val MELON = "app:melonds"; const val ARMSX2 = "app:armsx2"

    private lateinit var app: Context
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("cores", Context.MODE_PRIVATE) }
    private class Known(val offer: List<String>, val more: List<String>)
    private val names = HashMap<String, String>()
    private val known: Map<String, Known> by lazy {
        val out = HashMap<String, Known>()
        runCatching { app.assets.open("cores.txt").bufferedReader().useLines { all -> for (l in all) when {
            l.isEmpty() || l[0] == '#' -> {}
            '|' in l -> l.split('|').let { p -> out[p[0]] = Known(words(p[1]), words(p[2])) }
            else -> names[l.substringBefore('=')] = l.substringAfter('=')
        } } }
        out
    }

    private fun words(s: String) = s.split(' ').filter { it.isNotEmpty() }
    fun init(ctx: Context) { app = ctx.applicationContext }
    val context get() = app

    /** An emulator app from assets/emulator-apps.txt. Its id is "app:<package>". */
    class EmuApp(val systems: List<String>, val pkg: String, val activity: String, val name: String, val action: List<String>, val how: String, val options: List<String>) {
        val id = "app:$pkg"; val needsFolder = how.endsWith("=saf"); val offer = "offer" in options
    }
    private val apps: List<EmuApp> by lazy {
        runCatching { app.assets.open("emulator-apps.txt").bufferedReader().readLines().filter { it.isNotEmpty() && it[0] != '#' }.map { l ->
            val p = l.split('|'); val (pkg, act) = p[1].split('/')
            EmuApp(p[0].split(','), pkg, if (act[0] == '.') pkg + act else act, p[2], p[3].split(',').filter { it.isNotEmpty() }, p[4], words(p[5]))
        } }.onFailure { Log.w("LiteBlue", "emulator apps", it) }.getOrDefault(emptyList())
    }
    /** Apps that can play [d]; melonDS and ARMSX2 set up by liteBlue have their own way in. */
    private fun appsFor(d: SystemDef) = apps.filter { d.id in it.systems && !(it.pkg == "me.magnum.melonds" && melon()) }
    fun appOf(d: SystemDef, id: String) = appsFor(d).firstOrNull { it.id == id }
    fun packageOf(id: String) = when (id) { MELON -> "me.magnum.melonds"; ARMSX2 -> "com.armsx2"; else -> if (id.startsWith("app:")) id.substring(4) else RA }

    /** Starts [game] in an emulator app. */
    fun intent(a: EmuApp, game: Game): Intent {
        val f = java.io.File(game.path)
        val i = Intent().setClassName(a.pkg, a.activity)
        a.action.firstOrNull()?.let { i.action = if ('.' in it) it else "android.intent.action.$it" }
        a.action.drop(1).forEach { i.addCategory("android.intent.category.$it") }
        val uri = when (a.how.substringAfterLast('=')) {
            "saf" -> saf(f)
            "own" -> androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.files", f)
            else -> null
        }
        if (a.how.startsWith("data=")) i.data = uri ?: Uri.fromFile(f)
        else i.putExtra(a.how.removePrefix("extra:").substringBeforeLast('='), uri?.toString() ?: f.path)
        if (a.how.endsWith("=own")) i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if ("keep" in a.options) {
            // Dolphin hands the address on to a second page and closes the first, and Android's permission would end with that one.
            val all = game.discs.ifEmpty { listOf(game.path) }.map { androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.files", java.io.File(it)) }
            for (u in all) app.grantUriPermission(a.pkg, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (all.size > 1) i.clipData = android.content.ClipData.newRawUri("", all[0]).apply { all.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        }
        for (o in a.options) if (o.startsWith("set:")) i.putExtra(o.substring(4).substringBefore('='), o.endsWith("=true"))
        if ("clear" in a.options) i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return i
    }

    /** The file as the app sees it after the user gave it the system's folder (ROMs/<System>) in Android's picker. */
    private fun saf(f: java.io.File): Uri {
        val (vol, top, rest) = shared(f)
        val docs = "com.android.externalstorage.documents"
        return DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri(docs, "$vol:${top.joinToString("/")}"), "$vol:${rest.joinToString("/")}")
    }
    /** Volume, the folder the app must have been given, the whole path. */
    private fun shared(f: java.io.File): Triple<String, List<String>, List<String>> {
        val p = f.path.trim('/').split('/')                          // storage / <card> / ..., storage / emulated / 0 / ...
        val inner = p.getOrNull(1) == "emulated"
        val vol = if (inner) "primary" else p.getOrElse(1) { "" }
        val rest = p.drop(if (inner) 3 else 2)
        // A folder that is on the list for one system: that one, also when the game has a folder of its own inside.
        Setup.folders.firstOrNull { it.system != null && it.system != Setup.MIXED && f.path.startsWith(it.path + "/") }?.let { return Triple(vol, it.path.trim('/').split('/').drop(if (inner) 3 else 2), rest) }
        Setup.folders.filter { it.system == null }.map { it.path }.firstOrNull { f.path.startsWith("$it/") }?.let { r -> val n = r.trim('/').split('/').size - (if (inner) 3 else 2) + 1; if (rest.size > n) return Triple(vol, rest.take(n), rest) }
        val roms = rest.indexOfFirst { it.equals("roms", true) }
        val top = rest.take(if (roms >= 0 && rest.size > roms + 2) roms + 2 else rest.size - 1)
        return Triple(vol, top, rest)
    }
    /** The folder this app must be given once before it can open [g], null = nothing to do (or the user knows). */
    fun folderFor(d: SystemDef, id: String, g: Game): String? {
        val a = appOf(d, id) ?: return null
        if (!a.needsFolder || Setup.told(a.pkg)) return null
        val (vol, top, _) = shared(java.io.File(g.path))
        return (listOf(if (vol == "primary") "Internal storage" else "SD card") + top).joinToString(" / ")
    }

    private fun has(p: String) = runCatching { app.packageManager.getPackageInfo(p, 0); true }.getOrDefault(false)
    val retroArch get() = has(RA)
    /** The melonDS app plays DS games only where the installer has set it up. */
    private fun melon() = has("me.magnum.melonds") && has("org.stocklite.helper") && Launch.global(app, "liteblue_melon") == "1"

    /** Systems only an app plays (Dolphin): the first one on the list that is on this handheld. */
    private fun appOnly(d: SystemDef) = (appsFor(d).firstOrNull { has(it.pkg) }?.id ?: d.core)
    fun standard(d: SystemDef): String = if (d.core.startsWith("app:")) appOnly(d) else if (Setup.patched) (when { d.id == "ps2" -> ARMSX2; d.id == "ds" && melon() -> MELON; else -> d.core }) else best(d)
    /**
     * Without the patch: the best of what is on this handheld. An app the user installed themselves for a system comes first (that is why they got it),
     * then RetroArch, then an app that came with the handheld (those are usually old and never set up).
     */
    private fun best(d: SystemDef): String {
        val mine = appsFor(d).filter { has(it.pkg) }
        if (d.id == "ps2") return if (has("com.armsx2")) ARMSX2 else mine.sortedBy { builtIn(it.pkg) }.firstOrNull()?.id ?: ARMSX2
        if (d.id in APPS_FIRST) mine.firstOrNull { !builtIn(it.pkg) }?.let { return it.id }
        val h = have
        if (Dev.on("log-best")) Log.i("LiteBlue", "best ${d.id}: apps ${mine.map { a -> runCatching { app.packageManager.getApplicationInfo(a.pkg, 0).let { "${a.pkg} flags=${it.flags.toString(16)} ${it.sourceDir}" } }.getOrElse { it.toString() } }}, core ${d.core} there=${h?.contains(d.core)}")
        if (retroArch) {
            if (h == null || d.core in h) return d.core
            (known[d.id]?.offer.orEmpty() + known[d.id]?.more.orEmpty()).firstOrNull { it in h }?.let { return it }
        }
        return mine.firstOrNull()?.id ?: d.core
    }
    /** Systems where an app of its own is clearly the better choice. */
    private val APPS_FIRST = setOf("psp", "ps1", "dc", "sat", "ds", "n64")
    @Volatile private var have: Set<String>? = null          // RetroArch's cores at the last look
    private fun builtIn(p: String) = runCatching { builtIn(app.packageManager.getApplicationInfo(p, 0)) }.onFailure { Log.w("LiteBlue", "built in? $p", it) }.getOrDefault(false)
    /** Came with the handheld: what the user installs lives in /data. (The RG477V's Android doesn't always tell apps the system flag.) */
    private fun builtIn(a: android.content.pm.ApplicationInfo) = a.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 || !a.sourceDir.orEmpty().startsWith("/data/")
    /** The emulator apps on this handheld, the user's own first. */
    fun appNames(): List<String> = (listOfNotNull("com.armsx2".takeIf { has(it) }?.let { it to "ARMSX2" }) + apps.filter { has(it.pkg) }.map { it.pkg to it.name }).distinctBy { it.first }.sortedBy { builtIn(it.first) }.map { it.second }
    fun isThere(id: String) = has(packageOf(id))
    /** The core's name in RetroArch's download list. */
    fun downloadName(core: String): String = downloads[core] ?: name(core)
    private val downloads: Map<String, String> by lazy { runCatching { app.assets.open("core-downloads.txt").bufferedReader().readLines().filter { '=' in it && it[0] != '#' }.associate { it.substringBefore('=') to it.substringAfter('=') } }.getOrDefault(emptyMap()) }
    /** What plays this system now: "app:..." or a core. */
    fun current(d: SystemDef): String = prefs.getString(d.id, null)?.takeIf { usable(d, it) } ?: standard(d)
    /** An app that was uninstalled can't play anything any more: liteBlue's choice takes over. */
    private fun usable(d: SystemDef, id: String) = when { id == MELON -> melon(); id == ARMSX2 -> true; id.startsWith("app:") -> has(id.substring(4)); else -> true }

    /**
     * For starting a game. The user's own core may have been deleted in RetroArch since: then liteBlue's choice plays the
     * game (RetroArch hangs when it is told to use a core it doesn't have).
     */
    fun forLaunch(d: SystemDef): String {
        val id = current(d)
        if (id.startsWith("app:") || (Setup.patched && id == standard(d))) return id
        val have = installed()
        // Without the patch frontBlue's choice may not be there either: then the first core for this system that is.
        if (!Setup.patched && have != null && id !in have) return (listOf(standard(d)) + known[d.id]?.offer.orEmpty() + known[d.id]?.more.orEmpty()).firstOrNull { it in have } ?: id
        return if (have == null || id in have) id else standard(d).also { set(d, it) }
    }
    // ---- one game with its own core

    const val SAME = "same"      // the user said: like all games of the system
    /** The user's choice for one game (from the arcade check's result), null = none. */
    fun chosen(g: Game): String? = prefs.getString("g:" + g.path, null)
    /** What plays just this game, null = like its system. The user's choice goes before the arcade check's. */
    fun own(d: SystemDef, g: Game): String? = (chosen(g) ?: prefs.getString("a:" + g.path, null))?.takeIf { it != SAME && usable(d, it) }
    fun choose(g: Game, id: String) = prefs.edit().putString("g:" + g.path, id).apply()
    /** The arcade check's finds (null = the system's core is right). */
    fun found(list: Map<String, String?>) = prefs.edit().apply { for ((path, id) in list) if (id == null) remove("a:$path") else putString("a:$path", id) }.apply()
    var checked: Boolean
        get() = prefs.getBoolean("arcade checked", false)
        set(v) = prefs.edit().putBoolean("arcade checked", v).apply()

    fun forLaunch(d: SystemDef, g: Game): String {
        val id = own(d, g) ?: return forLaunch(d)
        if (id.startsWith("app:")) return id
        val have = installed()
        return if (have == null || id in have) id else forLaunch(d)
    }
    /** (Without the patch frontBlue's choice can change when an app is installed: what the user picked is always kept.) */
    fun set(d: SystemDef, id: String, picked: Boolean = false) { prefs.edit().apply { if (id == standard(d) && (Setup.patched || !picked)) remove(d.id) else putString(d.id, id) }.apply() }

    fun name(id: String): String = when (id) {
        MELON -> "melonDS"; ARMSX2 -> "ARMSX2"
        else -> if (id.startsWith("app:")) apps.firstOrNull { it.id == id }?.name ?: id.substring(4) else { known; names[id] ?: id }
    }

    // ---- RetroArch's own list of cores

    private fun tree(): Uri? = app.contentResolver.persistedUriPermissions.firstOrNull { it.isReadPermission && it.uri.authority == DOCS }?.uri
    fun allowed() = tree() != null
    /** Android's picker opens on RetroArch's place. (Its provider can't open the cores folder inside it directly.) */
    fun start(): Uri = DocumentsContract.buildRootUri(DOCS, FOLDER.removeSuffix("/cores"))

    /** Back from Android's picker. True = liteBlue can see the cores from now on. */
    fun allow(uri: Uri?): Boolean {
        if (uri == null || uri.authority != DOCS || coresIn(uri) == null) return false
        return runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
    }

    private fun coresIn(tree: Uri): Set<String>? = runCatching {
        val top = DocumentsContract.getTreeDocumentId(tree).trimEnd('/')
        if (top != FOLDER && !FOLDER.startsWith("$top/")) return null
        app.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, FOLDER), null, null, null, null)?.use { c ->
            val col = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val out = HashSet<String>()
            while (c.moveToNext()) c.getString(col)?.let { if (it.endsWith(END)) out += it.removeSuffix(END) }
            out
        }
    }.onFailure { Log.w("LiteBlue", "cores: ${it.javaClass.simpleName}") }.getOrNull()

    /** The cores RetroArch has right now; null = can't be read. Not on the main thread. */
    fun installed(): Set<String>? {
        val t0 = System.nanoTime()
        return tree()?.let { coresIn(it) }.also { have = it; Log.i("LiteBlue", "cores: ${it?.size} in ${(System.nanoTime() - t0) / 1_000_000} ms") }
    }

    class Entry(val id: String, val name: String, val line: String, val ready: Boolean)
    fun entry(d: SystemDef, id: String, have: Set<String>?): Entry {
        val there = if (id.startsWith("app:")) has(packageOf(id)) else have == null || id in have
        return Entry(id, name(id), (if (id.startsWith("app:")) "App" else "RetroArch core") + if (there) "" else "  •  not there", there)
    }

    /** The rows of the pop-up: what is in use / liteBlue's choice first, then what RetroArch has, then what it could download. */
    fun entries(d: SystemDef, have: Set<String>?): List<Entry> {
        val std = standard(d); val k = known[d.id]
        val own = if (d.id == "ds") listOf(std, d.core) else listOf(std)
        fun there(id: String) = if (id.startsWith("app:")) has(packageOf(id)) else have == null || id in have
        fun line(id: String) = when {
            !there(id) -> if (id.startsWith("app:")) "App  •  not installed" else "RetroArch core  •  not downloaded"
            else -> (if (id.startsWith("app:")) "App" else "RetroArch core") + if (id == std) "  •  frontBlue's choice" else ""
        }
        val (hereApps, otherApps) = appsFor(d).filter { it.offer || has(it.pkg) }.map { it.id }.partition { there(it) }
        val first = (own + current(d)).filter { it.isNotEmpty() }.distinct()
        // Not allowed to look: only what liteBlue knows is there.
        val cores = if (have == null) emptyList() else (k?.offer.orEmpty() + k?.more.orEmpty()).filter { it in have }
        val rest = (hereApps + cores + otherApps + if (have == null) emptyList() else k?.offer.orEmpty()).filter { it !in first }.distinct()
        return (first + rest).map { Entry(it, name(it), line(it), there(it)) }
    }
}

/** X on a system: choose what plays its games. Also the arcade check's result, and from there one game. */
object CorePick {
    private const val ASK = "ask"; private const val CHECK = "check"; private const val NOTE = "note:"; private const val GAME = "game:"
    var def by mutableStateOf<SystemDef?>(null); private set
    var shown: SystemDef? = null; private set            // stays while the pop-up fades out
    var game by mutableStateOf<Game?>(null); private set            // one game, null = the whole system
    var result by mutableStateOf<Arcade.Result?>(null); private set // the arcade check's result is on screen
    var busy by mutableStateOf(false); private set
    var rows by mutableStateOf<List<Cores.Entry>>(emptyList()); private set
    var now by mutableStateOf(""); private set           // in use
    var at by mutableIntStateOf(0)
    private var have: Set<String>? = null
    private var fits: Map<String, String> = emptyMap()   // arcade: what each core's list says about this game
    private var looks = 0

    fun open(d: SystemDef, g: Game? = null) {
        d.app?.let { Own.edit(it); return }          // an app of the user's: its name, year and picture
        if (d.id == OwnApp.GROUP) { Nav.message = "These start by themselves. Start on a game: change it"; return }
        result = null; busy = false
        start(d, g)
    }
    private fun start(d: SystemDef, g: Game?) {
        game = g; fits = emptyMap()
        now = if (g == null) Cores.current(d) else Cores.own(d, g) ?: Cores.SAME
        shown = d
        if (!Cores.allowed()) have = null
        fill(d, now); def = d
        look(d)
    }
    /** Before the first game without the patch: the row that lets frontBlue see the cores. */
    fun askFirst(d: SystemDef) { open(d); rows.indexOfFirst { it.id == ASK }.let { if (it >= 0) at = it } }
    fun close() { def = null; looks++ }

    val title get() = when { result != null && game == null -> "Arcade check"; game != null -> "What should play this game?"; else -> "What should play these games?" }
    val head get() = if (result != null && game == null) "Your ${shown?.name.orEmpty()} games" else game?.name ?: shown?.name.orEmpty()

    /** Asks RetroArch again (a core may have been added or deleted). */
    private fun look(d: SystemDef) {
        val g = game; val arcade = g != null && Arcade.has(d)
        if (!Cores.allowed() && !arcade) return
        val mine = ++looks
        val ctx = Cores.context
        Thread {
            val list = if (Cores.allowed()) Cores.installed() else null
            val says = if (arcade) runCatching { Arcade.fits(ctx, d, g!!) }.getOrDefault(emptyMap()) else emptyMap()
            Art.onMain { if (mine == looks && def == d) {
                have = list; fits = says
                // The core in use was deleted in RetroArch: back to liteBlue's choice.
                val std = Cores.standard(d)
                if (g == null && list != null && !now.startsWith("app:") && now != std && now !in list) { Cores.set(d, std); now = std }
                fill(d, rows.getOrNull(at)?.id)
            } }
        }.start()
    }

    private fun fill(d: SystemDef, focus: String?) {
        var list = Cores.entries(d, have)
        val own = now
        if (game != null) {
            if (own != Cores.SAME && list.none { it.id == own }) list = list + Cores.entry(d, own, have)
            list = list.map { e -> fits[e.id]?.let { Cores.Entry(e.id, e.name, (if (e.ready) "" else "Not downloaded  •  ") + it.replaceFirstChar { c -> if (e.ready) c.uppercaseChar() else c.lowercaseChar() }, e.ready) } ?: e }
            list = listOf(Cores.Entry(Cores.SAME, "Like all ${d.name} games", "Now: " + Cores.name(Cores.current(d)), true)) + list
        } else if (Arcade.has(d)) list = list.take(1) + Cores.Entry(CHECK, if (busy) "Checking…" else "Check my ${if (d.id == "mame") "MAME" else "arcade"} games", if (d.id == "mame") "Finds the MAME version each game needs" else "Finds the core that fits each game", true) + list.drop(1)
        rows = if (!Cores.allowed() && Cores.retroArch) list + Cores.Entry(ASK, "Allow access to more cores", "Tap Use this folder, then Allow (only once)", true) else list
        at = rows.indexOfFirst { it.id == (focus ?: now) }.let { if (it < 0) rows.indexOfFirst { r -> r.id == now } else it }.coerceAtLeast(0)
    }

    /** Goes through all arcade games, then shows what came out. */
    private fun check(d: SystemDef) {
        if (busy) return
        busy = true; fill(d, CHECK)
        val mine = ++looks; val ctx = Cores.context; val list = Library.systems
        Thread {
            val r = runCatching { Arcade.check(ctx, list, d) }.onFailure { Log.w("LiteBlue", "arcade check", it) }.getOrNull()
            Art.onMain {
                busy = false
                if (r != null) Cores.checked = true
                if (mine == looks && def == d) { if (r == null) { Nav.message = "The check didn't work"; fill(d, CHECK) } else show(r) }
            }
        }.start()
    }

    private fun show(r: Arcade.Result) {
        game = null; result = r; now = ""
        rows = (if (r.total == 0) listOf(Cores.Entry(NOTE, "No games yet", "Put them in ROMs/${shown?.folder.orEmpty()}", true)) else emptyList()) +
            r.plays.map { (core, n) -> Cores.Entry(NOTE + core, if (n == 1) "1 game ready" else "$n games ready", "Plays with ${Cores.name(core)}", true) } +
            (r.problems.take(60) + r.picked.take(60)).map { Cores.Entry(GAME + it.game.path, it.game.name, it.why, true) }
        at = if (r.problems.isEmpty()) 0 else r.plays.size
    }

    /** Not a core or an app: a row that does or says something else. */
    fun special(e: Cores.Entry) = e.id == ASK || e.id == CHECK || e.id == Cores.SAME || e.id.startsWith(NOTE) || e.id.startsWith(GAME)

    fun use(act: Activity, i: Int) {
        val d = def ?: return
        val e = rows.getOrNull(i) ?: return
        at = i
        val g = game
        when {
            e.id == ASK -> (act as? MainActivity)?.askForCores()
            e.id == CHECK -> check(d)
            e.id.startsWith(NOTE) -> {}
            e.id.startsWith(GAME) -> result?.let { it.problems + it.picked }?.firstOrNull { GAME + it.game.path == e.id }?.let { start(it.def, it.game) }
            !e.ready -> {}
            g != null -> { Cores.choose(g, e.id); now = e.id; Library.refresh() }
            else -> { Cores.set(d, e.id, picked = true); now = e.id; Library.refresh(); if (Arcade.has(d)) Arcade.again(Cores.context, Library.systems) }
        }
    }

    /** Back from Android's folder picker. */
    fun answered(uri: Uri?) {
        val ok = Cores.allow(uri)
        Log.i("LiteBlue", "cores folder: $ok")
        if (uri != null && !ok) Nav.message = "That is not RetroArch's cores folder"
        if (result != null && game == null) return
        def?.let { d -> if (ok) { at = 0; fill(d, now); look(d) } }
    }

    fun foot(d: SystemDef, e: Cores.Entry?): String {
        val r = result
        return when {
            r != null && game == null -> if (e != null && e.id.startsWith(GAME)) "A shows every core and what it says about this game." else if (r.problems.isEmpty()) "Every game has a core that fits. New games are checked by themselves." else
                "${if (r.problems.size == 1) "1 game needs" else "${r.problems.size} games need"} a look, see below. New games are checked by themselves."
            e == null -> ""
            e.id == CHECK -> "Looks inside every arcade zip and compares it with the game list of each core. Your games are not changed."
            e.id == Cores.SAME -> "Follows what you choose with X on ${d.name}."
            !e.ready && e.id.startsWith("app:") -> "Install the app, for example from the Play Store. Then press X here again."
            !e.ready -> "To add it, open RetroArch: Load Core > Download a Core. Then come back here."
            e.id.startsWith("app:") && Cores.appOf(d, e.id)?.needsFolder == true -> "First time: open ${e.name} and choose ${if (Setup.patched) "your ROMs/${d.folder} folder" else "the folder with these games"} in it. An app has its own saves and buttons."
            e.id.startsWith("app:") -> "An app has its own saves, buttons and settings. RetroArch's hotkeys don't work in it."
            else -> "Your hotkeys stay the same. Each core has its own saves, button layout and shader."
        }
    }
    fun keys(e: Cores.Entry?): String {
        val b = if (game != null) "B  Back" else "B  Close"
        return when {
            e == null || !e.ready || e.id == now || e.id.startsWith(NOTE) -> b
            e.id == CHECK -> "A  Check     $b"
            e.id == ASK || e.id.startsWith(GAME) -> "A  Open     $b"
            else -> "A  Use this     $b"
        }
    }

    /** B in a game opened from the check's result goes back to it, with that game looked at again. */
    private fun back() { val r = result; if (r != null && game != null) { val path = game?.path; show(r); rows.indexOfFirst { it.id == GAME + path }.let { if (it >= 0) at = it }
        // The user may have chosen a core for it: look again.
        val mine = ++looks; val ctx = Cores.context; val list = Library.systems
        Thread { val n = runCatching { Arcade.check(ctx, list, shown) }.getOrNull(); Art.onMain { if (n != null && mine == looks && def != null && game == null) { val keep = at; show(n); at = keep.coerceIn(0, rows.size - 1) } } }.start()
    } else close() }

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val n = rows.size
        // Emotion's dark choice only stops at what can be chosen.
        if (emotionScreen && n > 0 && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
            val by = if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1; var i = at + by
            while (true) { if (i !in 0 until n) { if (repeat > 0) return; i = Math.floorMod(i, n) }; if (rows[i].ready || i == at) break; i += by }
            at = i; return
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (at > 0) at-- else if (repeat == 0 && n > 0) at = n - 1
            KeyEvent.KEYCODE_DPAD_DOWN -> if (at < n - 1) at++ else if (repeat == 0) at = 0
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (repeat == 0) use(act, at)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (repeat == 0) back()
            KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) close()
        }
    }
}
private const val ROW_H = 68f
private const val ROW_GAP = 8f

@Composable
internal fun CorePopup(u: Units) {
    val act = LocalContext.current as? Activity
    val look = LocalLook.current
    val open = CorePick.def != null
    val p by animateFloatAsState(if (open) 1f else 0f, if (look.motion == Motion.None) snap() else tween(if (open) 240 else 160, easing = FastOutSlowInEasing), label = "cores")
    if (!open && p == 0f) return
    val d = CorePick.shown ?: return
    val rows = CorePick.rows; val at = CorePick.at.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
    val scroll = rememberScrollState()
    val view = minOf(rows.size * (ROW_H + ROW_GAP) - ROW_GAP, 4.5f * (ROW_H + ROW_GAP))
    LaunchedEffect(at, rows.size) {
        val to = u.px(at * (ROW_H + ROW_GAP) - (view - ROW_H) / 2).toInt().coerceAtLeast(0)
        if (look.motion == Motion.None) scroll.scrollTo(to) else scroll.animateScrollTo(to, tween(160))
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = p }.background(Color(0xB3080A0E)).pointerInput(Unit) { detectTapGestures { CorePick.close() } }, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(u.dp(20f))
        Column(Modifier.width(u.dp(620f)).graphicsLayer { if (look.full) { val s = 0.94f + 0.06f * p; scaleX = s; scaleY = s } }
            .clip(shape).background(C.bar).border(u.dp(1f), C.divider, shape).pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = u.dp(28f), vertical = u.dp(24f))) {
            BasicText(CorePick.head.uppercase(), style = style(u, 18f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(CorePick.title, Modifier.padding(top = u.dp(4f), bottom = u.dp(18f)), style = style(u, 28f, FontWeight.Bold), maxLines = 1)
            Column(Modifier.fillMaxWidth().height(u.dp(view)).scrollFade(u, scroll).verticalScroll(scroll)) {
                rows.forEachIndexed { i, e -> CoreRow(u, e, focus = i == at, used = e.id == CorePick.now, last = i == rows.size - 1) { act?.let { CorePick.use(it, i) } } }
            }
            val e = rows.getOrNull(at)
            BasicText(CorePick.foot(d, e), Modifier.padding(top = u.dp(18f)).height(u.dp(52f)), style = style(u, 18f, color = C.text2).copy(lineHeight = u.sp(25f)), maxLines = 2)
            BasicText(CorePick.keys(e),
                Modifier.padding(top = u.dp(10f)), style = style(u, 20f))
        }
    }
}

@Composable
private fun CoreRow(u: Units, e: Cores.Entry, focus: Boolean, used: Boolean, last: Boolean, tap: () -> Unit) {
    val shape = RoundedCornerShape(u.dp(12f))
    val click = remember { mutableStateOf(tap) }.also { it.value = tap }
    Box(Modifier.padding(bottom = u.dp(if (last) 0f else ROW_GAP)).fillMaxWidth().height(u.dp(ROW_H)).clip(shape).background(if (focus) C.focus else C.panel)
        .then(if (focus) Modifier.border(u.dp(2f), C.blue, shape) else Modifier).pointerInput(Unit) { detectTapGestures { click.value() } }) {
        // The icon says at a glance what opens: RetroArch, or the app itself.
        val pkg = when { e.id.startsWith("note:app:") -> Cores.packageOf(e.id.substring(5)); e.id == Cores.SAME -> Cores.packageOf(CorePick.shown?.let { Cores.current(it) }.orEmpty()); else -> Cores.packageOf(e.id) }
        Apps.list.firstOrNull { it.component.packageName == pkg }?.icon?.let {
            androidx.compose.foundation.Image(it, null, Modifier.align(Alignment.CenterStart).offset(x = u.dp(16f)).size(u.dp(42f)).graphicsLayer { alpha = if (e.ready || used) 1f else 0.4f })
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = u.dp(74f)).width(u.dp(380f)).graphicsLayer { alpha = if (e.ready || used) 1f else 0.5f }) {
            BasicText(e.name, style = style(u, 22f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(e.line, Modifier.padding(top = u.dp(1f)), style = style(u, 16f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (used) Box(Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-18f)).size(u.dp(84f), u.dp(30f)).clip(RoundedCornerShape(u.dp(15f))).background(C.blue), contentAlignment = Alignment.Center) {
            BasicText("In use", style = style(u, 16f, FontWeight.Bold))
        }
    }
}

/** X on an app, in the style of the pop-up with the cores (Emotion has its own dark one). */
@Composable
internal fun AskPopup(u: Units) {
    val look = LocalLook.current
    val open = LightAsk.title != null
    val p by animateFloatAsState(if (open) 1f else 0f, if (look.motion == Motion.None) snap() else tween(if (open) 240 else 160, easing = FastOutSlowInEasing), label = "ask")
    if (!open && p == 0f) return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = p }.background(Color(0xB3080A0E)).pointerInput(Unit) { detectTapGestures { LightAsk.close() } }, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(u.dp(20f))
        Column(Modifier.width(u.dp(620f)).graphicsLayer { if (look.full) { val s = 0.94f + 0.06f * p; scaleX = s; scaleY = s } }
            .clip(shape).background(C.bar).border(u.dp(1f), C.divider, shape).pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = u.dp(28f), vertical = u.dp(24f))) {
            Box(Modifier.fillMaxWidth().padding(bottom = u.dp(18f))) {
                LightAsk.icon?.let { androidx.compose.foundation.Image(it, null, Modifier.align(Alignment.CenterStart).size(u.dp(56f))) }
                Column(Modifier.padding(start = u.dp(if (LightAsk.icon != null) 74f else 0f))) {
                    BasicText(LightAsk.shown.uppercase(), style = style(u, 18f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(LightAsk.ask, Modifier.padding(top = u.dp(4f)), style = style(u, 28f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            LightAsk.rows.forEachIndexed { i, r ->
                val focus = i == LightAsk.at; val round = RoundedCornerShape(u.dp(12f))
                Column(Modifier.padding(bottom = u.dp(if (i == LightAsk.rows.size - 1) 0f else ROW_GAP)).fillMaxWidth().height(u.dp(ROW_H)).clip(round).background(if (focus) C.focus else C.panel)
                    .then(if (focus) Modifier.border(u.dp(2f), C.blue, round) else Modifier).pointerInput(i) { detectTapGestures { LightAsk.use(i) } }
                    .padding(horizontal = u.dp(22f)), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                    BasicText(r.name, style = style(u, 22f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(r.line, Modifier.padding(top = u.dp(1f)), style = style(u, 16f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            BasicText("A  Choose     B  Close", Modifier.padding(top = u.dp(18f)), style = style(u, 20f))
        }
    }
}
