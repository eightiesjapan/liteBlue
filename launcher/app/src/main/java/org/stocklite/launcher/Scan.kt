package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Environment
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Locale

/**
 * "Scan for games": looks through the SD card and the internal storage for folders with games and offers them. Only reads.
 * A folder counts when its name is a system's name and games of that system are in it (also with a folder for each game). Everything else is
 * looked at file by file ([Sniff]), so loose games and mixed folders are found as well.
 */
object Scan {
    /** What the scan is doing right now, null = not running. */
    var status by mutableStateOf<String?>(null); private set
    @Volatile private var stop = false
    /** For the first start's page: the folder being looked at and the games found so far. */
    var where by mutableStateOf(""); private set
    var games by mutableStateOf(0); private set
    @Volatile private var told = 0L
    /** Not more than ten times a second. */
    fun at(folder: String, found: Int = -1) { val t = System.nanoTime(); if (t - told < 100_000_000L) return; told = t; Art.onMain { where = folder; if (found >= 0) games = found } }
    fun quietNow() { Art.onMain { where = "" } }

    /** A folder's system = null: one folder for each system inside; MIXED: loose games, sorted by what they are. */
    private class Find(val folders: List<Setup.Folder>, val what: String, val games: Int, val systems: Int)
    private class Hit(val dir: File, val def: SystemDef, val games: Int, val byName: Boolean)

    // Endings that PC games and tools have as well: in a folder with a very short name ("PS", "DOS") they prove nothing.
    internal val WEAK = "bin exe bat com conf info rom img ima ins elf gz cmd lst cfg".split(' ').toSet()
    private val SKIP = ("android retroarch bios dcim pictures movies music alarms notifications ringtones podcasts recordings audiobooks lost.dir " +
        "saves states savestates screenshots system$ dosbox").split(' ').toSet() + setOf("system volume information", "\$recycle.bin")
    private const val DEEP = 6

    fun press(act: Activity) {
        if (status != null) { stop = true; return }
        stop = false; status = "Starting"
        Thread {
            val t0 = System.nanoTime()
            val finds = runCatching { look() }.onFailure { Log.w("LiteBlue", "scan", it) }.getOrDefault(emptyList())
            Log.i("LiteBlue", "scan for games: ${finds.size} finds, ${(System.nanoTime() - t0) / 1_000_000} ms, stopped=$stop")
            Art.onMain {
                status = null
                when {
                    stop -> Nav.message = "Scan stopped"
                    finds.isEmpty() -> Nav.message = "No new games folders found"
                    act.isFinishing || act.isDestroyed || !Setup.onPage() -> Nav.message = "Games found. Scan again in Settings > Games and emulators to add them"
                    else -> show(act, finds)
                }
            }
        }.start()
    }

    /** For the first start: the same look, everything found is taken. Not on the main thread. */
    fun quiet(): List<Setup.Folder> {
        stop = false; Art.onMain { status = "Starting"; where = ""; games = Library.systems.sumOf { it.games.size } }
        val l = runCatching { look() }.onFailure { Log.w("LiteBlue", "scan", it) }.getOrDefault(emptyList())
        Art.onMain { status = null; where = "" }
        return l.flatMap { it.folders }
    }

    private fun look(): List<Find> {
        val cards = File("/storage").listFiles().orEmpty().filter { it.isDirectory && it.canRead() && it.name != "emulated" && it.name != "self" && it.name != "sdcard0" }.sortedBy { it.name }
        val roots = Library.romRoots().map { it.path }.toSet()
        val own = Setup.folders.filter { it.system != null && it.system != Setup.MIXED }.map { it.path }.toSet()
        val sorted = Setup.folders.filter { it.system == Setup.MIXED }.map { it.path }.toSet()
        val base = Library.systems.sumOf { it.games.size }; val found = java.util.concurrent.atomic.AtomicInteger(base)
        val hits = java.util.Collections.synchronizedList(ArrayList<Hit>()); val doubtful = java.util.Collections.synchronizedSet(HashSet<String>())   // parents of a folder with a system's name but other files in it
        fun loose(d: File) { if (d.path !in sorted) for ((def, files) in Library.sortOut(d)) { hits += Hit(d, def, files.size, false); found.addAndGet(files.size) } }
        // Four folders at a time: an SD card answers several questions at once much faster than one after the other.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4); val open = java.util.concurrent.atomic.AtomicInteger(1); val done = java.util.concurrent.CountDownLatch(1)
        fun ready() { if (open.decrementAndGet() == 0) done.countDown() }
        fun go(what: () -> Unit) { open.incrementAndGet(); pool.execute { try { what() } catch (e: Exception) { Log.w("LiteBlue", "scan", e) } finally { ready() } } }
        fun walk(dir: File, depth: Int) {
            for (d in dir.listFiles().orEmpty()) {
                if (stop) return
                if (d.name.startsWith(".") || d.name.lowercase(Locale.ROOT) in SKIP) continue
                // A name with a normal file ending is not even looked at (unless it is a system's name, there are none like that).
                val end = d.name.substringAfterLast('.', ""); if (end.length in 1..5 && end.all { it.isLetterOrDigit() } && !end.all { it.isDigit() } || !d.isDirectory) continue
                val named = Library.systemFor(d.name)
                if (d.path in own || named != null && dir.path in roots) continue      // already on the list
                at(d.name, found.get())
                if (depth <= 2) { val n = hits.size; Art.onMain { if (status != null) status = d.name + if (n > 0) "  •  $n found" else "" } }
                if (named != null) {
                    val games = Library.gamesIn(named, d)
                    if (games.isNotEmpty() && (norm(d.name).length >= 4 || games.any { it.path.substringAfterLast('.').lowercase(Locale.ROOT) !in WEAK })) { hits += Hit(d, named, games.size, true); found.addAndGet(games.size); continue }
                    if (d.list().orEmpty().any { '.' in it }) doubtful += dir.path
                }
                loose(d)
                if (depth < DEEP) { if (depth <= 3) go { walk(d, depth + 1) } else walk(d, depth + 1) }
            }
        }
        for (v in cards + Environment.getExternalStorageDirectory()) go { loose(v); walk(v, 1) }
        ready(); done.await(); pool.shutdown()
        hits.sortBy { it.dir.path }
        for (h in hits) Log.i("LiteBlue", "scan: ${h.dir.name} = ${h.def.id}, ${h.games} games${if (h.byName) "" else ", by its files"}")
        // Two or more systems side by side = one games folder; systems added to it later then show up by themselves.
        val out = ArrayList<Find>()
        for ((parent, list) in hits.groupBy { it.dir.parent.orEmpty() }) {
            val named = list.filter { it.byName }
            val whole = named.size > 1 && parent !in doubtful
            if (whole) { val n = named.distinctBy { it.def.id }.size; out += Find(listOf(Setup.Folder(parent, null)), if (n == 1) named[0].def.name else "$n systems", named.sumOf { it.games }, n) }
            if (!whole) for (h in named) out += Find(listOf(Setup.Folder(h.dir.path, h.def.id)), h.def.name, h.games, 1)
        }
        val rest = hits.filter { !it.byName }
        if (rest.isNotEmpty()) out += Find(rest.map { it.dir.path }.distinct().map { Setup.Folder(it, Setup.MIXED) }, "Loose games", rest.sumOf { it.games }, 0)
        return out.sortedWith(compareByDescending<Find> { it.systems }.thenBy { it.what.lowercase() })
    }

    private fun show(act: Activity, finds: List<Find>) {
        val on = BooleanArray(finds.size) { true }
        val d = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (finds.size == 1) "Games found. Add this folder?" else "Games found in ${finds.size} places. Add them?")
            .setMultiChoiceItems(finds.map { "${it.what}  •  ${if (it.games == 1) "1 game" else "${it.games} games"}\n${if (it.folders.size == 1) Setup.nice(it.folders[0].path) else "In ${it.folders.size} folders"}" }.toTypedArray(), on) { _, i, v -> on[i] = v }
            .setPositiveButton("Add") { _, _ ->
                val list = finds.filterIndexed { i, _ -> on[i] }
                if (list.isNotEmpty()) { Setup.addAll(list.flatMap { it.folders }); Nav.message = list.sumOf { it.games }.let { if (it == 1) "1 game added" else "$it games added" } }
            }
            .setNegativeButton("Cancel", null).show()
        // A = add everything; up goes to the list to untick a folder.
        d.getButton(DialogInterface.BUTTON_POSITIVE)?.let { b -> 
            if (b.id == android.view.View.NO_ID) b.id = android.R.id.button1
            d.listView?.nextFocusDownId = b.id          // down from the list = Add, not Cancel
            b.post { b.requestFocusFromTouch() }
        }
    }
}