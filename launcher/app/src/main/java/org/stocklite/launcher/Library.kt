package org.stocklite.launcher

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max

/** One system we know about (from assets/systems.txt). */
class SystemDef(
    val folder: String, val id: String, private val ownName: String, private val ownShort: String,
    val core: String, val ssid: String, val year: String, aliases: List<String>, val exts: Set<String>,
    /** The package of an app the user put among the systems (Own.kt), null = a real system. */ val app: String? = null,
) {
    /** As the user calls it: the Mega Drive and the Mega CD have another name in the USA (Settings > Themes > look, "Sega names"). */
    val name: String get() = (if (Themes.sega == Sega.Genesis) USA[id] else null) ?: ownName
    val short: String get() = if (Themes.sega == Sega.Genesis && id in USA && id != "32x") name else ownShort
    val keys: Set<String> = aliases.map { norm(it) }.toSet()
    /** The folder its games' pictures and details are in: all of the user's apps share one, wherever they stand. */
    val media: String get() = if (app != null) OwnApp.GROUP else id
}

private val USA = mapOf("md" to "Genesis", "mcd" to "Sega CD", "32x" to "Genesis 32X")

/** discs: every disc of a multi-disc game in order (first = path), empty for a one-disc game. */
class Game(val path: String, val name: String, val sort: String, val discs: List<String> = emptyList()) {
    /** The package, if this is an app of the user's (Own.kt). */
    val app: String? get() = if (path.startsWith(OwnApp.PRE)) path.removePrefix(OwnApp.PRE) else null
}

/** A system that has games, as shown on screen. */
class SystemEntry(val def: SystemDef, val folder: File, val games: List<Game>) {
    /** What stands under its name. */
    val count: String get() = if (def.app != null) "App" else when (val n = games.size) { 0 -> "No games"; 1 -> "1 game"; else -> "$n games" }
}

private val NINTENDO_DISCS = setOf("iso", "gcm", "ciso", "gcz", "rvz", "wia", "wbfs")
/** The name a game's pictures are kept under: its file's name. "Metroid Prime [GM8E01]/game.iso": the folder's, else all of these would share one picture. */
fun artBase(path: String): String = if (path.startsWith(OwnApp.PRE)) path.removePrefix(OwnApp.PRE) else File(path).let { f -> if (f.nameWithoutExtension.equals("game", true) && f.extension.lowercase(Locale.ROOT) in NINTENDO_DISCS) f.parentFile?.name ?: "game" else f.nameWithoutExtension }

fun norm(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

private const val TAG = "LiteBlue"

/**
 * The game index. Start-up reads only the SQLite index (fast); the folder check runs afterwards on a
 * background thread and swaps the list in place when something changed.
 */
object Library {
    var systems by mutableStateOf<List<SystemEntry>>(emptyList())
        private set
    var ready by mutableStateOf(false)
        private set
    /** Favourite games (file paths). */
    var faves by mutableStateOf<Set<String>>(emptySet())
        private set
    /** All favourites that still exist, A-Z, each with its system. */
    val faveItems by derivedStateOf {
        val f = faves
        systems.flatMap { s -> s.games.filter { it.path in f }.map { s to it } }.sortedBy { it.second.sort }
    }

    fun isFave(path: String) = path in faves

    fun toggleFave(path: String): Boolean {
        val on = path !in faves
        faves = if (on) faves + path else faves - path
        worker.execute { db.setFave(path, on) }
        return on
    }

    /** Played games (file paths), last one first. */
    var recent by mutableStateOf<List<String>>(emptyList())
        private set
    /** The last 20 of them that still exist, each with its system. */
    val recentItems by derivedStateOf {
        val r = recent
        if (r.isEmpty()) emptyList() else {
            val at = r.withIndex().associate { (i, p) -> p to i }
            systems.flatMap { s -> s.games.filter { it.path in at }.map { s to it } }.sortedBy { at.getValue(it.second.path) }.take(20)
        }
    }
    private var justPlayed: String? = null

    /** A game was started: saved at once, but the list on screen changes only when the game covers it ([showPlayed]). */
    fun played(path: String) { justPlayed = path; val mates = systems.firstOrNull { s -> s.games.any { it.path == path } }?.games?.mapTo(HashSet()) { it.path } ?: emptySet<String>()
        // Counting must never get in the way of the game.
        worker.execute { runCatching { db.setRecent(path, true); db.addStart(path, mates) }.onFailure { Log.w(TAG, "counting a start", it) } } }
    fun showPlayed() {
        val p = justPlayed ?: return
        justPlayed = null
        if (recent.firstOrNull() != p) recent = listOf(p) + (recent - p)
        Nav.recent = 0
        worker.execute { runCatching { starts = db.readStarts() }.onFailure { Log.w(TAG, "starts", it) } }
    }

    /** How often a game was started from frontBlue, and its place among the last [COLUMNS] of its system (-1 = no longer one of them): the columns of the Emotion theme. */
    class Start(val n: Int, val spot: Int)
    /** Never more columns than this in one system (the handheld has to stay smooth): then the game not played for the longest time makes room. */
    const val COLUMNS = 60
    var starts by mutableStateOf<Map<String, Start>>(emptyMap())
        private set
    fun forgetRecent(path: String) { recent = recent - path; worker.execute { db.setRecent(path, false) } }

    private lateinit var defs: List<SystemDef>
    private val names by lazy { FolderNames(defs) }
    private lateinit var db: Db
    private var appCtx: Context? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var started = false

    private var lastCheck = 0L
    /** When the folders were last looked at (clock time), for the Settings row. */
    var checkedAt by mutableStateOf(0L)
        private set
    /** Called on the worker as soon as the index is read (before the UI shows it): used to pre-load pictures. */
    var onIndex: ((List<SystemEntry>) -> Unit)? = null

    fun start(ctx: Context) {
        if (started) {
            // Back to the front (e.g. after a game): cheap folder-time check, at most once every 2 s.
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastCheck > 2000) { lastCheck = now; refresh(names = true) }
            return
        }
        lastCheck = android.os.SystemClock.uptimeMillis()
        started = true
        val app = ctx.applicationContext
        appCtx = app
        // SD card mounted / removed (at boot the card often mounts after liteBlue has started): look again.
        val f = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_MEDIA_MOUNTED)
            addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(android.content.Intent.ACTION_MEDIA_EJECT)
            addAction(android.content.Intent.ACTION_MEDIA_REMOVED)
            addDataScheme("file")
        }
        app.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                Log.i(TAG, "storage: ${i.action} ${i.data}")
                refresh(names = true)
            }
        }, f, Context.RECEIVER_EXPORTED)
        defs = loadDefs(app)
        db = Db(app)
        worker.execute {
            val t0 = System.nanoTime()
            faves = db.readFaves(); recent = db.readRecent(); starts = db.readStarts()
            val cached = db.readAll(defs)
            if (cached.isNotEmpty()) { onIndex?.invoke(cached); systems = cached; ready = true }
            Log.i(TAG, "index read: ${cached.sumOf { it.games.size }} games in ${(System.nanoTime() - t0) / 1_000_000} ms")
            scan(names = true)
        }
    }

    /** An app of the user's joined, left or changed (Own.kt). */
    fun appsChanged(then: (() -> Unit)? = null) { if (started) worker.execute { val l = db.readAll(defs); main.post { show(l); then?.invoke() } } }

    /** Looks for new and removed games. [names] = also compare the names in every folder (see [stamp]); without it only the folder times, for the check every 20 s. */
    fun refresh(names: Boolean = false) { if (started) worker.execute { scan(names = names) } }

    /** Looks like a file ("game.sfc"); "Dr. Mario" and "Set v1.2" are folders. */
    private val ENDING = Regex("\\.(?=[0-9]*[A-Za-z])[A-Za-z0-9]{1,5}$")
    /** Folder time when its names were last compared. */
    private val seenTime = HashMap<String, Long>()
    /**
     * What a folder looks like: its time and the names in it (and in the folders inside). The time alone is not enough: Windows
     * doesn't change a folder's time on an exFAT card when games are copied into it with a card reader (2026-12-30).
     * null = nothing to do ([names] off and the same time as before) or the folder can't be read just now.
     */
    private fun stamp(dir: File, names: Boolean): Long? {
        val time = dir.lastModified()
        if (!names && seenTime[dir.path] == time) return null
        fun hash(s: String): Long { var h = -3750763034362895579L; for (c in s) h = (h xor c.code.toLong()) * 1099511628211L; return h xor (h ushr 29) }
        var sum = time + 2          // another number = every folder is read once more after an update of frontBlue
        for (n in dir.list() ?: return null) {
            sum += hash(n)
            if (!ENDING.containsMatchIn(n)) File(dir, n).list()?.forEach { sum += hash("$n/$it") }      // a folder for each game
        }
        seenTime[dir.path] = time
        return sum
    }

    /** The user's own name for a game in the list (null = back to the file name). The file is never renamed. */
    fun setName(path: String, name: String?) = worker.execute { db.setName(path, name); publish(db.readAll(defs)) }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Swaps the list on the main thread, keeping the focus on the same game. */
    private fun publish(list: List<SystemEntry>) = main.post { show(list) }
    private fun show(read: List<SystemEntry>) {
        val list = inOrder(read)          // the order may have changed since it was read
        val was = systems.getOrNull(Nav.sys)?.def?.id
        Nav.keepFocus(systems, list); systems = list; ready = true
        // The systems shown may change (only the ones with games are): stay on the same one.
        if (was != null) list.indexOfFirst { it.def.id == was }.let { if (it >= 0) Nav.sys = it else { Nav.sys = Nav.sys.coerceIn(0, (list.size - 1).coerceAtLeast(0)); Nav.screen = Screen.Systems } }
    }

    /** The systems in order [o]. The same year or number of games: newest first, then as in systems.txt. No year = last. */
    fun inOrder(list: List<SystemEntry>, o: Order = Themes.order): List<SystemEntry> {
        val newest = list.sortedByDescending { it.def.year.ifEmpty { "0000" } }
        return when (o) {
            Order.Newest -> newest
            Order.Oldest -> list.sortedBy { it.def.year.ifEmpty { "9999" } }
            Order.Name -> list.sortedBy { it.def.name.lowercase(Locale.ROOT) }
            Order.Games -> newest.sortedByDescending { it.games.size }
        }.sortedBy { it.def.id != OwnApp.GROUP }          // Android Games is always the first (user): its games are from all years
    }
    /** The user picked another order: shown at once, the focus stays on the same system. */
    fun reorder() { if (systems.isNotEmpty()) show(systems) }

    private fun loadDefs(ctx: Context): List<SystemDef> =
        ctx.assets.open("systems.txt").bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { l ->
                val p = l.split('|')
                SystemDef(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7].split(','), p[8].split(',').filter { it.isNotEmpty() }.toSet())
            }

    fun allSystems(): List<SystemDef> = if (started) defs else emptyList()
    /** Every system there is, in the user's order, also the ones without games (Settings > Controls). */
    fun every(): List<SystemEntry> = inOrder(allSystems().map { d -> systems.firstOrNull { it.def.id == d.id } ?: SystemEntry(d, File(d.folder), emptyList()) })
    fun systemFor(folder: String): SystemDef? = if (started) names.find(folder) else null
    /** The user changed the games folders (Setup): everything is read again, quietly. */
    fun foldersChanged() { if (started) worker.execute { scan(full = true, quiet = true) } }

    /** On the main thread, when everything asked of the list so far is done. */
    fun afterwards(f: () -> Unit) { if (started) worker.execute { main.post(f) } else main.post(f) }

    /** Folders with one folder for each system inside: the ones found by themselves, then the user's own. */
    fun romRoots(): List<File> = (autoRoots() + Setup.folders.filter { it.system == null }.map { File(it.path) }).distinctBy { it.path }

    /** ROMs folders: SD cards first, then internal storage. Any upper/lower case. */
    fun autoRoots(): List<File> {
        val out = ArrayList<File>()
        val vols = File("/storage").listFiles().orEmpty()
            .filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.name != "sdcard0" }
            .sortedBy { it.name } + listOf(Environment.getExternalStorageDirectory())
        for (v in vols) v.listFiles()?.firstOrNull { it.isDirectory && it.name.equals("roms", true) }?.let { out += it }
        return out
    }

    /** Paths of storage volumes that are present but not mounted yet (e.g. an SD card still being checked at boot). */
    private fun waitingVolumes(): List<String> {
        val sm = appCtx?.getSystemService(android.os.storage.StorageManager::class.java) ?: return emptyList()
        return sm.storageVolumes.filter { it.state != Environment.MEDIA_MOUNTED && it.state != Environment.MEDIA_MOUNTED_READ_ONLY
                && it.state != Environment.MEDIA_REMOVED && it.state != Environment.MEDIA_BAD_REMOVAL }
            .mapNotNull { v -> v.uuid?.let { "/storage/$it" } }
    }

    private fun scan(full: Boolean = false, quiet: Boolean = false, names: Boolean = false) {
        val t0 = System.nanoTime()
        val roots = romRoots()
        val known = db.folderTimes()
        val found = LinkedHashMap<String, Pair<SystemDef, File>>()   // folder path -> system
        for (root in roots) for (dir in root.listFiles().orEmpty()) {
            if (!dir.isDirectory) continue
            val d = this.names.find(dir.name) ?: continue
            found[dir.path] = d to dir
        }
        // Folders the user gave a system by hand.
        for (f in Setup.folders) if (f.system != null && f.system != Setup.MIXED) defs.firstOrNull { it.id == f.system }?.let { d -> File(f.path).takeIf { it.isDirectory }?.let { found[f.path] = d to it } }
        var changed = false
        var added = 0
        for ((path, pair) in found) {
            val mark = stamp(pair.second, names || full) ?: continue
            if (!full && known[path] == mark) continue
            val games = listGames(pair.first, pair.second)
            db.replaceFolder(pair.first.folder, path, games, mark)
            added += db.markSeen(games)
            changed = true
        }
        // Folders with games of several systems in them: sorted by what each file is. Kept as one entry per system ("path\nid") and one for the folder ("path\n*").
        val mixed = HashSet<String>()
        for (f in Setup.folders) if (f.system == Setup.MIXED) {
            val dir = File(f.path); if (!dir.isDirectory) continue
            val mark = f.path + "\n*"; val mtime = stamp(dir, names || full)
            if (mtime == null || !full && known[mark] == mtime) { mixed += known.keys.filter { it.startsWith(f.path + "\n") }; continue }
            for ((d, files) in sortOut(dir)) {
                val key = f.path + "\n" + d.id; val games = listGames(d, dir, files)
                db.replaceFolder(d.folder, key, games, mtime); added += db.markSeen(games); mixed += key
            }
            db.replaceFolder("*", mark, emptyList(), mtime); mixed += mark; changed = true
        }
        // A folder on a card the phone knows but hasn't mounted yet (boot) stays in the index; a card that is gone drops.
        val waiting = waitingVolumes()
        for (path in known.keys - found.keys - mixed) {
            if (waiting.any { path.startsWith(it + "/") || path.startsWith(it + "\n") }) continue
            db.dropFolder(path); changed = true
        }
        if (changed || !ready) {
            val list = db.readAll(defs)
            if (ready) publish(list) else { systems = list; ready = true }
            appCtx?.let { Arcade.again(it, list) }
        }
        if (!Setup.patched && Cores.allowed()) Cores.installed()          // frontBlue's choice depends on what is there
        Bios.look(if (changed) db.readAll(defs) else systems)
        val firstTime = known.isEmpty()
        if (First.page != null) {} else if (added > 0 && !firstTime) main.post {
            Nav.message = (if (added == 1) "1 new game found" else "$added new games found") + "  •  art: Settings > Artwork"
        } else if (full && !quiet) main.post { Nav.message = "No new games" }
        checkedAt = System.currentTimeMillis()
        if (changed || full || names) Log.i(TAG, "folder check: ${found.size} folders, changed=$changed, new games=$added, ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    /** Games in a folder that is not on the list yet (Scan). */
    fun gamesIn(def: SystemDef, dir: File): List<Game> = listGames(def, dir)
    /** The games in a folder nobody named, by system. */
    fun sortOut(dir: File): Map<SystemDef, List<File>> {
        val files = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") && Sniff.maybe(it.name) && it.isFile }
        if (files.isEmpty()) return emptyMap()
        val hidden = parts(files)
        val out = LinkedHashMap<SystemDef, ArrayList<File>>()
        for (f in files) if (f.name.lowercase(Locale.ROOT) !in hidden) Sniff.system(f)?.let { id -> defs.firstOrNull { it.id == id } }?.let { out.getOrPut(it) { ArrayList() } += f }
        return out
    }

    // Folders inside a system's folder that hold no games.
    private val NO_GAMES = "bios media images image videos video manuals manual covers boxart box2d box3d screenshots saves save states savestates cheats downloaded_images downloaded_media imgs textures".split(' ').toSet()

    /** Files of a system's folder. Many people keep every game in a folder of its own (PSX/Final Fantasy VII/...): those are looked into as well. */
    private fun filesOf(def: SystemDef, dir: File): List<File> {
        val all = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }
        val files = all.filter { it.isFile }
        if (Arcade.has(def) || def.id == "dos") return files             // folders there belong to the games themselves
        val more = all.filter { it.name.lowercase(Locale.ROOT) !in NO_GAMES && it.name.substringAfterLast('.', "").lowercase(Locale.ROOT) !in def.exts && it.isDirectory }
            .flatMap { d -> d.listFiles().orEmpty().filter { f -> !f.name.startsWith(".") && f.extension.lowercase(Locale.ROOT) in def.exts && f.isFile }
                // A lone .bin or .img in there is a part of something, unless it is a disc.
                .let { l -> val main = l.filter { it.extension.lowercase(Locale.ROOT) !in Scan.WEAK }; if (main.isNotEmpty()) l else l.filter { Sniff.system(it) == def.id } } }
        return files + more
    }

    private fun parts(files: List<File>): Set<String> {
        val hidden = HashSet<String>()
        // Files that a .cue / .gdi / .m3u points at are parts of one game, not games of their own.
        for (f in files) {
            val e = f.extension.lowercase(Locale.ROOT)
            if (e != "cue" && e != "gdi" && e != "m3u") continue
            runCatching {
                f.useLines { lines ->
                    lines.forEach { line ->
                        val t = line.trim()
                        val name = when {
                            e == "cue" && t.startsWith("FILE", true) -> t.substringAfter('"', "").substringBefore('"', "")
                            e == "gdi" -> Regex("\\S+\\.(bin|raw)", RegexOption.IGNORE_CASE).find(t)?.value
                            e == "m3u" && t.isNotEmpty() && !t.startsWith("#") -> t
                            else -> null
                        }
                        if (!name.isNullOrEmpty()) hidden += File(name.replace('\\', '/')).name.lowercase(Locale.ROOT)
                    }
                }
            }
        }
        return hidden
    }

    private fun listGames(def: SystemDef, dir: File, only: List<File>? = null): List<Game> {
        val files = (only ?: filesOf(def, dir)).let { l -> if (Arcade.has(def)) l.filter { !Arcade.extra(it.nameWithoutExtension) } else l }
        // Each folder on its own: "track01.bin" of one game must not hide another's.
        val hidden = if (only != null) emptyMap() else files.groupBy { it.parent }.mapValues { parts(it.value) }
        val games = if (only != null) files else files.filter { it.extension.lowercase(Locale.ROOT) in def.exts && it.name.lowercase(Locale.ROOT) !in hidden[it.parent].orEmpty() }
        // "X (Disc 1)", "X (Disc 2)" ... = one game: listed once (disc 1), all discs kept for the launch (.m3u).
        val groups = LinkedHashMap<String, ArrayList<Pair<Int, File>>>()
        val named = HashMap<File, String>()
        for (f in games) {
            val by = if (f.parentFile != dir && NUMBERED.matches(f.nameWithoutExtension)) byFolder(def, f) else null
            if (by != null) named[f] = by
            val two = by != null && f.name.startsWith("disc2", true)
            if (by != null && (two || f.name.startsWith("game", true))) { groups.getOrPut("\u0001" + f.parent) { ArrayList() } += (if (two) 2 else 1) to f; continue }
            val m = DISC.find(f.nameWithoutExtension)
            val key = if (m == null) "\u0000" + f.path else
                f.nameWithoutExtension.removeRange(m.range).lowercase(Locale.ROOT) + "." + f.extension.lowercase(Locale.ROOT)
            groups.getOrPut(key) { ArrayList() } += (m?.groupValues?.get(2)?.toIntOrNull() ?: 0) to f
        }
        val titles = if (Arcade.has(def)) appCtx?.let { Arcade.titles(it, games) }.orEmpty() else emptyMap()
        return groups.values.map { list ->
            val sorted = list.sortedBy { it.first }
            val first = sorted.first().second
            val n = titles[first] ?: cleanName(named[first] ?: first.nameWithoutExtension)
            Game(first.path, n, sortKey(n), if (sorted.size > 1) sorted.map { it.second.path } else emptyList())
        }
    }

    /** GameCube and Wii: files often have the disc's number (RMCE01) or just "game" as their name, the game's name is on the folder. */
    private val NUMBERED = Regex("[A-Z0-9]{6}|game|disc2", RegexOption.IGNORE_CASE)
    internal fun numbered(f: File) = NUMBERED.matches(f.nameWithoutExtension) && f.extension.lowercase(Locale.ROOT) in NINTENDO_DISCS
    private fun byFolder(def: SystemDef, f: File) = if (def.id == "gc" || def.id == "wii") f.parentFile?.name else null

    private val DISC = Regex("\\s*[(\\[]\\s*(disc|disk|cd)\\s*(\\d+)(\\s*of\\s*\\d+)?\\s*[)\\]]", RegexOption.IGNORE_CASE)

    /** "Primal Rage (USA) [!]" -> "Primal Rage" */
    fun cleanName(raw: String): String {
        val s = raw.replace('_', ' ').replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").trim()
        return s.ifEmpty { raw }
    }

    /** By name without "the"; numbers by their value ("Mega Man 2" before "Mega Man 10"). */
    fun sortKey(n: String) = n.lowercase(Locale.ROOT).removePrefix("the ").replace(DIGITS) { it.value.padStart(9, '0') }
    private val DIGITS = Regex("[0-9]+")

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "index.db", null, 9) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL("CREATE TABLE folders(path TEXT PRIMARY KEY, system TEXT NOT NULL, mtime INTEGER NOT NULL)")
            d.execSQL("CREATE TABLE games(path TEXT PRIMARY KEY, folder TEXT NOT NULL, name TEXT NOT NULL, sort TEXT NOT NULL, discs TEXT)")
            d.execSQL("CREATE INDEX games_folder ON games(folder, sort)")
            onUpgrade(d, 1, 2)
        }
        override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {
            // Faves are kept by path even if the game file disappears for a while (SD card out).
            if (o < 2) d.execSQL("CREATE TABLE IF NOT EXISTS faves(path TEXT PRIMARY KEY, added INTEGER NOT NULL)")
            // v3: multi-disc games (other discs, newline separated). Folders forgotten so every folder is read again.
            if (o < 3) {
                runCatching { d.execSQL("ALTER TABLE games ADD COLUMN discs TEXT") }   // fails harmlessly on a new DB
                d.execSQL("DELETE FROM folders")
            }
            // v4: names = the user's own names; seen = every game ever listed, so "new" means really new (not a card put back).
            if (o < 4) {
                d.execSQL("CREATE TABLE IF NOT EXISTS names(path TEXT PRIMARY KEY, name TEXT NOT NULL)")
                d.execSQL("CREATE TABLE IF NOT EXISTS seen(path TEXT PRIMARY KEY)")
                d.execSQL("INSERT OR IGNORE INTO seen SELECT path FROM games")
            }
            // v5: arcade games by their real titles: every folder is read again.
            if (o < 5) d.execSQL("DELETE FROM folders")
            // v7: BIOS and board files of arcade games are no longer listed: every folder is read again.
            if (o < 9) d.execSQL("DELETE FROM folders")      // v9: Atari 5200 is a system of its own
            // v6: played games, by path like the faves.
            if (o < 6) d.execSQL("CREATE TABLE IF NOT EXISTS recent(path TEXT PRIMARY KEY, at INTEGER NOT NULL)")
            // v8: how often each game was started (at = order of the last start, spot = its place among the last [COLUMNS]).
            if (o < 8) d.execSQL("CREATE TABLE IF NOT EXISTS starts(path TEXT PRIMARY KEY, n INTEGER NOT NULL, at INTEGER NOT NULL, spot INTEGER NOT NULL)")
        }

        fun readFaves(): Set<String> = readableDatabase.rawQuery("SELECT path FROM faves", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

        fun readRecent(): List<String> = readableDatabase.rawQuery("SELECT path FROM recent ORDER BY at DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        /** The number goes up with every start instead of being the clock: that is wrong on a handheld without Wi-Fi. */
        fun setRecent(path: String, on: Boolean) {
            if (!on) { writableDatabase.delete("recent", "path=?", arrayOf(path)); return }
            writableDatabase.execSQL("INSERT OR REPLACE INTO recent(path, at) VALUES(?, (SELECT IFNULL(MAX(at), 0) + 1 FROM recent))", arrayOf(path))
            writableDatabase.execSQL("DELETE FROM recent WHERE path NOT IN (SELECT path FROM recent ORDER BY at DESC LIMIT 100)")
        }

        fun readStarts(): Map<String, Start> = readableDatabase.rawQuery("SELECT path, n, spot FROM starts", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), Start(c.getInt(1), c.getInt(2))) }
        }
        /** One more start. [mates] = the games of its system: they share [COLUMNS] places. A game keeps its place; a new one takes a free one, or that of the game not played for the longest time. */
        fun addStart(path: String, mates: Set<String>) {
            val d = writableDatabase; d.beginTransaction()
            try {
                val spots = HashMap<String, Int>(); val order = ArrayList<String>(); var n = 0; var last = 0
                d.rawQuery("SELECT path, n, at, spot FROM starts ORDER BY at", null).use { c -> while (c.moveToNext()) { val p = c.getString(0); last = max(last, c.getInt(2)); if (p == path) n = c.getInt(1); if (p == path || p in mates) { order += p; spots[p] = c.getInt(3) } } }
                var spot = spots[path] ?: -1
                if (spot < 0) {
                    val used = spots.values.toHashSet(); val old = order.firstOrNull { spots.getValue(it) >= 0 }
                    spot = (0 until COLUMNS).firstOrNull { it !in used } ?: spots.getValue(old!!).also { d.execSQL("UPDATE starts SET spot=-1 WHERE path=?", arrayOf(old)) }
                }
                d.execSQL("INSERT OR REPLACE INTO starts(path, n, at, spot) VALUES(?, ?, ?, ?)", arrayOf<Any>(path, n + 1, last + 1, spot))
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
        }

        fun setFave(path: String, on: Boolean) {
            if (on) writableDatabase.insertWithOnConflict("faves", null, ContentValues().apply {
                put("path", path); put("added", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_REPLACE)
            else writableDatabase.delete("faves", "path=?", arrayOf(path))
        }
        fun setName(path: String, name: String?) {
            if (name == null) writableDatabase.delete("names", "path=?", arrayOf(path))
            else writableDatabase.insertWithOnConflict("names", null, ContentValues().apply { put("path", path); put("name", name) }, SQLiteDatabase.CONFLICT_REPLACE)
        }

        /** Remembers these games; returns how many were never listed before. */
        fun markSeen(games: List<Game>): Int {
            val d = writableDatabase
            var n = 0
            d.beginTransaction()
            try {
                val st = d.compileStatement("INSERT OR IGNORE INTO seen(path) VALUES(?)")
                for (g in games) { st.bindString(1, g.path); if (st.executeInsert() != -1L) n++ }
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
            return n
        }

        override fun onConfigure(d: SQLiteDatabase) { d.enableWriteAheadLogging() }

        fun folderTimes(): Map<String, Long> = readableDatabase.rawQuery("SELECT path, mtime FROM folders", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) }
        }

        fun replaceFolder(system: String, path: String, games: List<Game>, mtime: Long) {
            val d = writableDatabase
            d.beginTransaction()
            try {
                d.delete("games", "folder=?", arrayOf(path))
                val st = d.compileStatement("INSERT OR REPLACE INTO games(path, folder, name, sort, discs) VALUES(?,?,?,?,?)")
                for (g in games) {
                    st.bindString(1, g.path); st.bindString(2, path); st.bindString(3, g.name); st.bindString(4, g.sort)
                    if (g.discs.isEmpty()) st.bindNull(5) else st.bindString(5, g.discs.joinToString("\n"))
                    st.executeInsert()
                }
                d.insertWithOnConflict("folders", null, ContentValues().apply {
                    put("path", path); put("system", system); put("mtime", mtime)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
        }

        fun dropFolder(path: String) {
            writableDatabase.delete("games", "folder=?", arrayOf(path))
            writableDatabase.delete("folders", "path=?", arrayOf(path))
        }

        fun readAll(defs: List<SystemDef>): List<SystemEntry> {
            val folders = readableDatabase.rawQuery("SELECT path, system FROM folders", null).use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) }
            }
            val names = readableDatabase.rawQuery("SELECT path, name FROM names", null).use { c ->
                buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
            }
            val games = HashMap<String, ArrayList<Game>>()
            readableDatabase.rawQuery("SELECT folder, path, name, sort, discs FROM games ORDER BY sort", null).use { c ->
                while (c.moveToNext()) {
                    val own = names[c.getString(1)]
                    games.getOrPut(c.getString(0)) { ArrayList() } +=
                        Game(c.getString(1), own ?: c.getString(2), own?.let { sortKey(it) } ?: c.getString(3), c.getString(4)?.split('\n') ?: emptyList())
                }
            }
            // Same system in two places (SD + internal) = one entry, games merged.
            val merged = LinkedHashMap<String, Pair<File, ArrayList<Game>>>()
            for ((path, sys) in folders) {
                val list = games[path] ?: continue
                if (Dev.on("nocard") && !path.startsWith("/storage/emulated/")) continue      // for tests: as if the SD card had no games
                val e = merged.getOrPut(sys) { File(path.substringBefore('\n')) to ArrayList() }
                e.second += list
            }
            // Only systems with games are shown (user, 2026-12-26). A folder that gets its first games: its system appears by itself.
            val only = Dev.flags.firstOrNull { it.startsWith("only=") }?.substringAfter('=')?.split(',')      // dev flag "only=ps1,snes": pretend there are no others
            return defs.filter { !merged[it.folder]?.second.isNullOrEmpty() && (only == null || it.id in only) }.map { d ->
                val e = merged[d.folder]
                SystemEntry(d, e?.first ?: File(d.folder), e?.second?.sortedBy { it.sort } ?: emptyList())
            }.let { l -> inOrder(l + Own.entries().filter { only == null || it.def.id in only }) }
        }
    }
}
