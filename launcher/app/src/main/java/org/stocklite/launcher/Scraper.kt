package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * ScreenScraper: finds each game and downloads its fanart (background), box (cover) and video into
 * <files>/media/<system id>/{fanarts,box2d,videos}/<ROM name>.<ext> - the folders the game list reads.
 *
 * Only what is missing is fetched, so it can be stopped and started again at any time. Games ScreenScraper
 * doesn't know are remembered (media/<id>/.notfound) and not asked for again.
 * The developer ID comes from the build (BuildConfig, never in the repository); the user's own account
 * is kept in the app's private settings.
 */
object Scraper {
    private const val TAG = "LiteBlueScraper"
    private const val API = "https://api.screenscraper.fr/api2"
    private const val SOFT = "LiteBlue"
    private val REGIONS = listOf("wor", "us", "eu", "ss", "uk", "jp", "fr", "de", "sp", "it", "br", "au", "kr", "cn")
    private val ARCADE = setOf("fbneo", "mame", "model2")   // matched by set name (the zip itself), not by a ROM inside
    private const val HASH_LIMIT = 64L * 1024 * 1024        // bigger files: name + size only (hashing a CD image takes too long)

    class Status(
        val running: Boolean = false, val system: String = "", val done: Int = 0, val total: Int = 0,
        val found: Int = 0, val missed: Int = 0, val line: String = "", val pics: Int = 0, val vids: Int = 0,
        val left: String = "",          // "about 12 min left"
    ) { val part get() = if (total > 0) done.toFloat() / total else 0f }
    var status by mutableStateOf(Status())
        private set
    var user by mutableStateOf<String?>(null)
        private set
    /** What a run fetches. */
    enum class Mode(val pics: Boolean, val video: Boolean) { Pictures(true, false), All(true, true) }
    /** The mode of the current (or last) run. */
    var mode by mutableStateOf(Mode.Pictures)
        private set

    private lateinit var prefs: SharedPreferences
    private val stop = AtomicBoolean(false)
    @Volatile private var quotaLeft = Int.MAX_VALUE

    val hasDevId get() = BuildConfig.SS_DEVID.isNotEmpty()

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.getSharedPreferences("scraper", Context.MODE_PRIVATE)
        user = prefs.getString("user", null)
        quota = prefs.getString("quota", "") ?: ""
        last = prefs.getString("last", "") ?: ""
        wantVideos = prefs.getBoolean("videos", false)
    }
    /** (The dev flag shows the signed-out pages without signing out.) */
    val signedIn get() = user != null && !Dev.on("signed-out")

    /** Asks first: A on the account row must not sign out by accident. */
    fun signOutDialog(act: Activity) {
        AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Sign out of ScreenScraper?").setMessage("Your downloaded art stays.")
            .setPositiveButton("Sign out") { _, _ -> signOut(); Nav.message = "Signed out" }
            .setNegativeButton("Cancel", null).show().getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }

    fun signOut() { prefs.edit().remove("user").remove("pass").remove("quota").apply(); user = null; quota = ""; signInNote = null }

    // ------------------------------------------------------------------ sign in

    /** Signing in right now (the row says so; A does nothing meanwhile). */
    var signingIn by mutableStateOf(false)
        private set
    /** Why the last sign-in failed (shown on the row until the next try), null = nothing to say. */
    var signInNote by mutableStateOf<String?>(null)
        private set
    /** "123 of 20000 requests used today" from the last answer. */
    var quota by mutableStateOf("")
        private set
    private var typedName: String? = null      // kept for a retry after a failed sign-in (never the password)

    /** Native dialog (handles the on-screen keyboard and D-pad better than a Compose text field). */
    fun signInDialog(act: Activity) {
        if (signingIn) return
        val pad = (16 * act.resources.displayMetrics.density).toInt()
        val name = EditText(act).apply {
            hint = "Username (not email)"; setSingleLine(); setText(typedName ?: user ?: "")
            imeOptions = EditorInfo.IME_ACTION_NEXT
        }
        val pass = EditText(act).apply {
            hint = "Password"; setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val box = LinearLayout(act).apply {
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0); addView(name); addView(pass)
        }
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("ScreenScraper account").setView(box)
            .setPositiveButton("Sign in") { _, _ -> start(act, name.text.toString().trim(), pass.text.toString()) }
            .setNegativeButton("Cancel", null)
            .create()
        // Sign in only when both boxes are filled; "Done" on the keyboard signs in too.
        fun ready() = name.text.isNotBlank() && pass.text.isNotEmpty()
        val watch = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = ready() }
        }
        name.addTextChangedListener(watch); pass.addTextChangedListener(watch)
        pass.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE && ready()) { dlg.dismiss(); start(act, name.text.toString().trim(), pass.text.toString()); true } else false
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = ready()
            (if (name.text.isEmpty()) name else pass).requestFocus()
        }
        dlg.show()
    }

    private fun start(act: Activity, u: String, p: String) {
        if (u.isEmpty() || p.isEmpty() || signingIn) return
        typedName = u
        signInNote = null
        if (!online(act)) { signInNote = "No internet - connect to Wi-Fi first"; return }
        signingIn = true
        Thread {
            val r = signIn(u, p)
            act.runOnUiThread {
                signingIn = false
                if (user == u && r == null) { typedName = null; Nav.message = "Signed in as $u"; Nav.artRow = null } else signInNote = r
            }
        }.start()
    }

    private fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** null = signed in, else what went wrong (in plain words). */
    private fun signIn(u: String, p: String): String? = try {
        val (code, body) = get("$API/ssuserInfos.php?" + query(auth(u, p)))
        when (code) {
            200 -> {
                val su = JSONObject(body).getJSONObject("response").getJSONObject("ssuser")
                val t = if (hasDevId) su.optString("maxthreads", "1").toIntOrNull() ?: 1 else 1
                prefs.edit().putString("user", u).putString("pass", p).putInt("threads", t).apply()
                readQuota(su)
                user = u
                null
            }
            // ScreenScraper gives this same answer when the app's developer ID is missing or wrong.
            403 -> if (hasDevId) "Wrong username or password" else "Refused - wrong login, or no developer ID yet"
            else -> problem(code)
        }
    } catch (e: java.net.UnknownHostException) { "No internet - connect to Wi-Fi first" }
    catch (e: java.net.SocketTimeoutException) { "ScreenScraper didn't answer - try again later" }
    catch (e: Exception) { Log.w(TAG, "sign in", e); "No connection to ScreenScraper" }

    private fun readQuota(su: JSONObject) {
        val today = su.optString("requeststoday").toIntOrNull() ?: return
        val max = su.optString("maxrequestsperday").toIntOrNull() ?: return
        quota = "$today of $max requests used today"
        prefs.edit().putString("quota", quota).apply()
    }

    // ------------------------------------------------------------------ run

    /** Which games a run asks for: never looked up before / everything incomplete / one system's incomplete ones. */
    enum class Scope { New, All, System }
    var scope by mutableStateOf(Scope.New)
        private set

    /** The user's choice from the first download: pictures only, or videos too. Decides what counts as missing. */
    var wantVideos by mutableStateOf(false)
        private set
    private fun rememberVideos(on: Boolean) { wantVideos = on; prefs.edit().putBoolean("videos", on).apply() }
    private fun usual() = if (wantVideos) Mode.All else Mode.Pictures

    /** The first download, or "Get videos too". */
    fun getAll(act: Activity, videos: Boolean) = begin(act, if (videos) Mode.All else Mode.Pictures, Scope.All, null)

    /** Only games never asked for: what ScreenScraper didn't know the first time is not asked again and again. */
    fun getNew(act: Activity) = begin(act, usual(), Scope.New, null)

    /** What one system misses. Asks for videos only while nothing was ever downloaded. */
    fun getSystem(act: Activity, id: String, name: String) {
        if (scraped) { begin(act, usual(), Scope.System, id); return }
        if (!signedIn) { Nav.message = "Sign in to ScreenScraper first"; return }
        ask(act, name, listOf("Pictures" to { begin(act, Mode.Pictures, Scope.System, id) }, "Pictures and videos" to { begin(act, Mode.All, Scope.System, id) }))
    }

    private fun begin(ctx: Context, m: Mode, sc: Scope, only: String?) {
        if (clearing) return
        if (status.running) { Nav.message = "Another download is running"; return }
        if (looking != null) { Nav.message = "Wait for the search to finish"; return }
        val u = user ?: run { Nav.message = "Sign in to ScreenScraper first"; return }
        if (!online(ctx)) { Nav.message = "No internet - connect to Wi-Fi first"; return }
        val p = prefs.getString("pass", null) ?: run { Nav.message = "Sign in first"; return }
        val root = ctx.getExternalFilesDir("media") ?: return
        stop.set(false)
        quotaLeft = Int.MAX_VALUE
        mode = m; scope = sc; onlySystem = only
        if (m.video) rememberVideos(true) else if (!scraped) rememberVideos(false)
        status = Status(running = true, line = "Starting…")
        pending = { run(root, u, p, m, sc, only) }
        // A foreground service, so the download goes on while a game is played or the screen is off.
        try { ctx.startForegroundService(android.content.Intent(ctx, ScrapeService::class.java)) }
        catch (e: Exception) { pending = null; status = Status(line = "Could not start the download") }
    }

    /** The system id of a one-system run, null = all systems. */
    var onlySystem by mutableStateOf<String?>(null)
        private set
    private var pending: (() -> Unit)? = null
    /** Called by ScrapeService: does the run on its own quiet thread, then [done]. */
    fun runPending(done: () -> Unit) {
        val work = pending; pending = null
        if (work == null) { done(); return }
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try { work() }
            catch (e: Exception) { Log.w(TAG, "run: ${e.javaClass.simpleName}"); status = Status(line = "Something went wrong - try again") }
            finally { done() }
        }.start()
    }
    /** Android ends long background work after some hours: stop cleanly (the rest is fetched next time). */
    fun stopRun() {
        stop.set(true)
        if (status.running) status = Status(true, status.system, status.done, status.total, status.found, status.missed, "Stopping…", status.pics, status.vids)
    }

    private class Job(val def: SystemDef, val game: Game, val dir: File, val base: String, val need: List<String>, val gameId: String?)

    private fun need(dir: File, base: String, m: Mode) = buildList {
        if (!Art.hasInfo(dir, base)) add("info")
        if (m.pics && Pics.find(File(dir, "fanarts"), base) == null) add("fanart")
        if (m.pics && Pics.find(File(dir, "box2d"), base) == null) add("box-2D")
        if (m.video && !File(File(dir, "videos"), "$base.mp4").isFile && base !in lines(File(dir, ".novideo"))) add("video")
    }

    // ------------------------------------------------------------------ what is there, what is missing

    /** One system's media: how many of its [games] have a background, a cover and a video. */
    class Have(val id: String, val name: String, val games: Int, val backs: Int, val covers: Int, val videos: Int)
    /** One game and what it has. asked: 0 = never looked up, 1 = found, 2 = ScreenScraper doesn't know it. */
    class Item(val def: SystemDef, val game: Game, val base: String, val cover: Boolean, val back: Boolean, val video: Boolean, val asked: Int, val noVideo: Boolean = false) {
        val full get() = cover && back && (video || !wantVideos)
        val line: String get() {
            val no = listOfNotNull("cover".takeIf { !cover }, "background".takeIf { !back }, "video".takeIf { !video && wantVideos })
            val miss = when { no.isEmpty() -> "Complete"; !cover && !back && !video -> "No art"; else -> "No " + no.joinToString(" or ") }
            if (noVideo && !video && wantVideos) return (if (cover && back) "" else "$miss  •  ") + "its video doesn't play on this device"
            return when (asked) { 0 -> "$miss  •  not looked up yet"; 2 -> if (full) miss else "$miss  •  not found online"; else -> miss }
        }
    }
    var have by mutableStateOf<List<Have>>(emptyList())
        private set
    /** Every game, system by system. */
    var items by mutableStateOf<List<Item>>(emptyList())
        private set
    /** Games with something missing (a video only counts when the user wants videos). */
    val missing by androidx.compose.runtime.derivedStateOf { items.filter { !it.full } }
    /** ... of those: never looked up. */
    val fresh by androidx.compose.runtime.derivedStateOf { missing.count { it.asked == 0 } }
    /** For "Fix missing art": looked up already, and still something is missing (signed out: everything incomplete). */
    val toFix by androidx.compose.runtime.derivedStateOf { missing.filter { it.asked != 0 || !signedIn } }
    /** A download has been run before (any game was asked for). */
    val scraped by androidx.compose.runtime.derivedStateOf { items.any { it.asked != 0 } }
    /** There is something downloaded to clear. */
    val gotAny by androidx.compose.runtime.derivedStateOf { items.any { it.asked == 1 } }
    /** The folders were read at least once. */
    var known by mutableStateOf(false)
        private set
    /** "Last download: 412 pictures, 180 videos" (kept between starts). */
    var last by mutableStateOf("")
        private set

    /** Counts what is saved, per system. Reads folders only; call off the main thread. */
    fun report(ctx: Context) {
        val root = ctx.getExternalFilesDir("media") ?: return
        val h = ArrayList<Have>(); val all = ArrayList<Item>()
        for (e in Library.systems) {
            if (e.games.isEmpty() || e.def.ssid.isEmpty()) continue
            val dir = File(root, e.def.id)
            fun names(kind: String) = File(dir, kind).list()?.filter { !it.startsWith(".") }?.mapTo(HashSet()) { it.substringBeforeLast('.') } ?: HashSet()
            val backs = names("fanarts"); val covers = names("box2d"); val videos = names("videos"); val info = names("info") - Art.typedOnly(dir)
            val unknown = lines(File(dir, ".notfound")).toHashSet()
            val noVideo = lines(File(dir, ".novideo")).toHashSet()
            val mine = e.games.map { g ->
                val b = artBase(g.path)
                Item(e.def, g, b, b in covers, b in backs, b in videos, if (b in unknown) 2 else if (b in info) 1 else 0, b in noVideo)
            }
            h += Have(e.def.id, e.def.name, mine.size, mine.count { it.back }, mine.count { it.cover }, mine.count { it.video })
            all += mine
        }
        have = h; items = all
        // Downloads from before this choice was remembered.
        if (!prefs.contains("videos") && all.any { it.asked == 1 }) rememberVideos(all.any { it.video })
        known = true
    }

    private fun lines(f: File) = if (f.isFile) f.readLines().filter { it.isNotBlank() } else emptyList()

    /** media/<id>/.ids: "<ROM name><tab><ScreenScraper game id>" for games the user picked by hand. */
    private fun ids(dir: File) = lines(File(dir, ".ids")).mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    @Synchronized private fun setId(dir: File, base: String, id: String) {
        dir.mkdirs()
        File(dir, ".ids").writeText((ids(dir) + (base to id)).entries.joinToString("") { "${it.key}\t${it.value}\n" })
        known(dir, base)
    }
    /** media/<id>/.novideo: ScreenScraper's videos of these games can't be played here; not downloaded again and again. */
    @Synchronized private fun setNoVideo(dir: File, base: String, on: Boolean) {
        val f = File(dir, ".novideo"); val now = lines(f)
        if (on != (base in now)) f.writeText((if (on) now + base else now - base).joinToString("") { "$it\n" })
    }
    @Synchronized private fun known(dir: File, base: String) {
        File(dir, ".notfound").let { f -> if (f.isFile) f.writeText(lines(f).filter { it != base }.joinToString("") { "$it\n" }) }
    }

    // ------------------------------------------------------------------ clear all downloaded art

    var clearing by mutableStateOf(false)
        private set

    /** Says what would go, asks (Cancel is highlighted), then deletes it. */
    fun clearDialog(act: Activity) {
        if (clearing) return
        if (status.running || looking != null) { Nav.message = "Stop the download first"; return }
        val media = act.getExternalFilesDir("media") ?: return
        clearing = true
        Thread {
            val c = Art.clearDownloads(media, really = false)
            act.runOnUiThread {
                clearing = false
                if (!c.any) { Nav.message = "There is no downloaded art"; return@runOnUiThread }
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Delete all downloaded art?")
                    .setMessage("This deletes ${c.pictures} pictures, ${c.videos} videos and the game details of all systems " +
                        "(${android.text.format.Formatter.formatShortFileSize(act, c.bytes)}).\n\n" +
                        "Your games, your own pictures and the system pictures stay. You can download the art again at any time.")
                    .setPositiveButton("Delete") { _, _ -> clear(act, media) }
                    .setNegativeButton("Cancel", null).show()
                    .getButton(AlertDialog.BUTTON_NEGATIVE)?.let { b -> b.isFocusableInTouchMode = true; b.requestFocus() }
            }
        }.start()
    }

    private fun clear(act: Activity, media: File) {
        if (clearing || status.running || looking != null) { Nav.message = "Stop the download first"; return }
        clearing = true
        Thread {
            val c = Art.clearDownloads(media, really = true)
            Pics.dropSized()
            report(act.applicationContext)
            Log.i(TAG, "cleared: ${c.pictures} pictures, ${c.videos} videos, ${c.texts} details")
            prefs.edit().remove("last").remove("videos").apply()
            act.runOnUiThread {
                last = ""; wantVideos = false; status = Status(); clearing = false
                Nav.artRow = null
                Pics.changed()
                Nav.message = "All downloaded art is deleted"
            }
        }.start()
    }

    // ------------------------------------------------------------------ search by another name

    /** What the search is doing right now (shown on the page), null = nothing. */
    var looking by mutableStateOf<String?>(null)
        private set

    /** A search name from a file name: no _ and no (tags). */
    private fun plain(name: String) = name.replace('_', ' ').replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").replace(Regex("\\s+"), " ").trim()

    /**
     * Type a simpler name: the game's background, cover and video are saved at once, whatever it lacks comes from the
     * same game on other systems. Asks which one when there are several, the one with the most art first. The file and the name in the list stay.
     */
    fun searchDialog(act: Activity, m: Item) {
        if (looking != null) return
        if (status.running || clearing) { Nav.message = "Wait for the download to finish"; return }
        val u = user; val p = prefs.getString("pass", null)
        if (u == null || p == null) { Nav.message = "Sign in first"; return }
        val pad = (16 * act.resources.displayMetrics.density).toInt()
        val name = EditText(act).apply {
            hint = "Game name"; setSingleLine(); setText(m.game.name); setSelection(text.length)      // as it is in the list: the user takes out what is too much
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val box = LinearLayout(act).apply { setPadding(pad, pad / 2, pad, 0); orientation = LinearLayout.VERTICAL; addView(name) }
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("What is the game called?").setView(box)
            .setPositiveButton("Find art") { _, _ -> search(act, m, u, p, name.text.toString().trim()) }
            .setNegativeButton("Cancel", null).create()
        name.setOnEditorActionListener { _, id, e ->
            // The keyboard's search key, or Enter on a real keyboard (comes as press + release: search on the press only).
            if (id == EditorInfo.IME_ACTION_SEARCH || e?.action == android.view.KeyEvent.ACTION_DOWN) {
                dlg.dismiss(); search(act, m, u, p, name.text.toString().trim()) }
            true
        }
        dlg.setOnShowListener {
            name.requestFocus()
            // D-pad down from the text goes to Find art, not Cancel.
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.let { b -> name.id = android.view.View.generateViewId(); name.nextFocusDownId = b.id }
        }
        dlg.show()
    }

    private class Hit(val id: String, val name: String, val year: String?, val system: String, val names: Set<String>, val jeu: JSONObject) {
        /** How much of what we save it has. */
        val score = kinds(jeu).let { k -> listOf("fanart", "box-2D", "video").count { it in k } * 2 + (if ("ss" in k) 1 else 0) }
    }
    private fun kinds(jeu: JSONObject): Set<String> = jeu.optJSONArray("medias")?.let { a -> (0 until a.length()).mapNotNullTo(HashSet()) {
        a.optJSONObject(it)?.optString("type")?.replace("video-normalized", "video") } } ?: emptySet()

    private fun search(act: Activity, m: Item, u: String, p: String, text: String) {
        if (text.isEmpty() || looking != null) return
        looking = "Searching for $text…"
        Thread {
            var why: String? = null
            val all = try {
                // Same system first; nothing there: the same game on any other system.
                (if (m.def.ssid.isEmpty()) emptyList() else find(u, p, text, m.def.ssid)).ifEmpty { find(u, p, text, null) }
            } catch (e: Stop) { why = e.message; emptyList() }
            catch (e: java.net.UnknownHostException) { why = "No internet - connect to Wi-Fi first"; emptyList() }
            catch (e: Exception) { Log.w(TAG, "search: ${e.javaClass.simpleName}"); why = "ScreenScraper didn't answer - try again"; emptyList() }
            // Entries with just this title, the one with the most art first. Two versions of a game (Amiga and Amiga AGA): the user chooses.
            val hits = all.filter { bare(text) in it.names }.sortedByDescending { it.score }.ifEmpty { all }
            val sure = hits.singleOrNull()
            Log.i(TAG, "search ${m.def.id}: ${all.size} answers, ${hits.size} to choose from, " + if (sure != null) "taking ${sure.id} (${sure.system}): ${kinds(sure.jeu).intersect(setOf("fanart", "ss", "box-2D", "video"))}" else "no clear one")
            act.runOnUiThread {
                looking = null
                if (hits.isEmpty()) { Nav.message = why ?: "Nothing found for $text"; return@runOnUiThread }
                if (sure != null) { fetchOne(act, m, u, p, sure); return@runOnUiThread }
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Which game is it?")
                    // The system too, when the answers are from different ones (ScreenScraper has e.g. several Amiga models).
                    .setItems(hits.map { h -> listOfNotNull(h.name, h.year, h.system.takeIf { hits.distinctBy { it.system }.size > 1 || it != m.def.name }).joinToString("  •  ") }.toTypedArray()) { _, i ->
                        fetchOne(act, m, u, p, hits[i]) }
                    .setNegativeButton("Cancel", null).show().focusFirst()
            }
        }.start()
    }

    private fun find(u: String, p: String, text: String, system: String?): List<Hit> {
        val q = auth(u, p) + ("recherche" to text) + (if (system != null) listOf("systemeid" to system) else emptyList())
        val (code, body) = get("$API/jeuRecherche.php?" + query(q))
        if (code == 404) return emptyList()
        check(code)
        val list = JSONObject(body).getJSONObject("response").optJSONArray("jeux") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val jeu = list.optJSONObject(i) ?: return@mapNotNull null
            val id = jeu.optString("id").takeIf { it.isNotEmpty() && it != "0" } ?: return@mapNotNull null      // no answer = one empty entry
            Hit(id, byRegion(texts(jeu, "noms"))?.let { Art.plain(it) } ?: "Game $id", byRegion(texts(jeu, "dates"))?.take(4)?.ifBlank { null }, jeu.optJSONObject("systeme")?.optString("text") ?: "",
                texts(jeu, "noms").map { bare(Art.plain(it.optString("text"))) }.toSet(), jeu)
        }.take(20)
    }

    private fun fetchOne(act: Activity, m: Item, u: String, p: String, hit: Hit) {
        if (status.running || clearing || looking != null) { Nav.message = "Wait for the download to finish"; return }
        val root = act.getExternalFilesDir("media") ?: return
        looking = "Getting the art of ${hit.name}…"
        forgetOffers()
        pics.set(0); vids.set(0)
        Thread {
            val dir = File(root, m.def.media)
            val msg = try {
                // The user says which game it is: earlier downloads are replaced, the user's own pictures stay.
                val need = listOf("fanart" to Art.BACK, "box-2D" to Art.COVER, "video" to Art.VIDEO).filter { !Art.own(dir, it.second, m.base) }.map { it.first }
                val job = Job(m.def, m.game, dir, m.base, need, hit.id)
                val jeu = (if (m.game.app != null) null else lookUp(m.def, m.game, hit.id, u, p)) ?: hit.jeu
                // Some entries have next to nothing: then the same game on other systems helps out.
                val same = if (kinds(jeu).containsAll(need)) emptyList() else try { find(u, p, hit.name, null).filter { it.id != hit.id && it.names.any { n -> n in hit.names } } }
                    catch (e: Stop) { throw e } catch (e: Exception) { Log.w(TAG, "same game: ${e.javaClass.simpleName}"); emptyList() }
                val from = listOf(jeu) + same.map { it.jeu }
                Log.i(TAG, "one game: ${hit.id} has ${kinds(jeu).intersect(setOf("fanart", "ss", "box-2D", "video"))}, ${same.size} on other systems")
                saveInfo(jeu, Art.infoFile(dir, m.base), from); Art.infoDownloaded(dir, m.base)
                val medias = from.mapNotNull { it.optJSONArray("medias") }
                for (type in need) when (type) {
                    "video" -> {
                        var any = false
                        for (a in medias) { val n = vids.get(); if (getVideo(job, a)) any = true; if (vids.get() > n) break }
                        if (!any) Art.removeFile(dir, Art.VIDEO, m.base)
                    }
                    else -> {
                        val md = medias.firstNotNullOfOrNull { best(it, type) } ?: if (type == "fanart") medias.firstNotNullOfOrNull { best(it, "ss") } else null
                        if (md != null) savePicture(job, type, md) else Art.removeFile(dir, if (type == "fanart") Art.BACK else Art.COVER, m.base)      // the old one was another game's
                    }
                }
                setId(dir, m.base, hit.id)         // later downloads ask for this game directly
                when {
                    need.isEmpty() -> "Your own pictures stay as they are"
                    m.base in lines(File(dir, ".novideo")) && vids.get() == 0 && "video" in need -> "${hit.name}: ${counts()}  •  its video doesn't play on this device"
                    pics.get() + vids.get() == 0 -> "ScreenScraper has no art of ${hit.name}"
                    else -> "${hit.name}: ${counts()}"
                }
            } catch (e: Stop) { e.message }
            catch (e: java.net.UnknownHostException) { "No internet - connect to Wi-Fi first" }
            catch (e: Exception) { Log.w(TAG, "one game: ${e.javaClass.simpleName}"); "Download failed - try again" }
            Art.changed(null)
            report(act.applicationContext)
            act.runOnUiThread { looking = null; Nav.message = msg }
        }.start()
    }

    private val pics = AtomicInteger(); private val vids = AtomicInteger(); private val failed = AtomicInteger()
    private fun counts(): String {
        fun c(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"
        return c(pics.get(), "picture") + ", " + c(vids.get(), "video")
    }

    // ------------------------------------------------------------------ the gallery: everything there is for one game

    /** One picture or video to choose from. [url] holds the login: never log it. */
    class Offer(val kind: String, val title: String, val from: String, val key: String, internal val url: String, internal val ext: String,
                internal val other: String? = null, internal val still: Offer? = null)
    /** What ScreenScraper has for the game being edited. note = why there is nothing (more). */
    class Offers(val path: String = "", val loading: Boolean = false, val list: List<Offer> = emptyList(), val note: String? = null)
    var offers by mutableStateOf(Offers())
        private set
    @Volatile private var offerRun = 0
    private var gate: kotlinx.coroutines.sync.Semaphore? = null      // as many downloads at once as the account allows

    private val REGION_NAMES = mapOf("wor" to "World", "us" to "USA", "eu" to "Europe", "uk" to "UK", "jp" to "Japan", "fr" to "France", "de" to "Germany", "sp" to "Spain",
        "it" to "Italy", "br" to "Brazil", "au" to "Australia", "kr" to "Korea", "cn" to "China", "asi" to "Asia", "nl" to "Netherlands", "tw" to "Taiwan", "ca" to "Canada", "se" to "Sweden", "ru" to "Russia", "pt" to "Portugal")
    private val OFFER_TYPES = listOf(
        Triple("fanart", Art.BACK, "Artwork"), Triple("ss", Art.BACK, "In the game"), Triple("sstitle", Art.BACK, "Title screen"),
        Triple("box-2D", Art.COVER, "Box"), Triple("box-3D", Art.COVER, "Box in 3D"), Triple("flyer", Art.COVER, "Flyer"),
        Triple("video-normalized", Art.VIDEO, "Video"))

    private fun galleryDir(ctx: Context) = File(ctx.cacheDir, "gallery")

    fun forgetOffers() { offerRun++; offers = Offers() }

    fun loadOffers(ctx: Context, m: Item) {
        if (offers.path == m.game.path && (offers.loading || offers.list.isNotEmpty())) return
        val run = ++offerRun
        val u = user; val p = prefs.getString("pass", null)
        val why = when {
            u == null || p == null || !signedIn -> "Sign in to see ScreenScraper's (Settings > Artwork)"
            status.running -> "Wait until the download is finished"
            !online(ctx) -> "No internet - connect to Wi-Fi first"
            m.def.ssid.isEmpty() && m.game.app == null -> "ScreenScraper doesn't have this system"
            else -> null
        }
        if (why != null) { offers = Offers(m.game.path, note = why); return }
        offers = Offers(m.game.path, loading = true)
        gate = kotlinx.coroutines.sync.Semaphore(prefs.getInt("threads", 1).coerceIn(1, 4))
        val app = ctx.applicationContext
        Thread {
            val all = ArrayList<Offer>(); val seen = HashSet<String>()
            fun show(loading: Boolean, note: String? = null) { val l = all.toList(); Art.onMain { if (run == offerRun) offers = Offers(m.game.path, loading, l, note) } }
            var note: String? = null
            try {
                galleryDir(app).deleteRecursively()
                val dir = File(app.getExternalFilesDir("media"), m.def.media)
                // An app: there is no system to ask about, every game of its name counts.
                val jeu = if (m.game.app != null) null else lookUp(m.def, m.game, ids(dir)[m.base], u!!, p!!)
                if (jeu != null) { all += offersOf(jeu, m.def.name, seen); show(loading = true) }
                // The same game on other systems: often has another picture, and nearly always another video.
                val names = (jeu?.let { texts(it, "noms").map { n -> Art.plain(n.optString("text")) } } ?: emptyList()).ifEmpty { listOf(plain(m.game.name)) }
                val same = names.map { bare(it) }.toSet()
                val (code, body) = get("$API/jeuRecherche.php?" + query(auth(u!!, p!!) + ("recherche" to names.first())))
                if (code == 200) {
                    val found = JSONObject(body).getJSONObject("response").optJSONArray("jeux")
                    val others = (0 until (found?.length() ?: 0)).mapNotNull { found!!.optJSONObject(it) }.filter { j ->
                        val id = j.optString("id"); id.isNotEmpty() && id != "0" && id != jeu?.optString("id") && texts(j, "noms").any { bare(Art.plain(it.optString("text"))) in same } }
                    Log.i(TAG, "gallery: ${found?.length() ?: 0} answers, ${others.size} on other systems, with media: ${others.count { (it.optJSONArray("medias")?.length() ?: 0) > 0 }}")
                    for (j in others.take(12)) all += offersOf(j, j.optJSONObject("systeme")?.optString("text") ?: "another system", seen)
                }
                if (jeu == null && all.isEmpty()) note = "ScreenScraper doesn't know this name - go back and search by another one"
            } catch (e: Stop) { note = e.message }
            catch (e: java.net.UnknownHostException) { note = "No internet - connect to Wi-Fi first" }
            catch (e: Exception) { Log.w(TAG, "gallery: ${e.javaClass.simpleName}"); note = "ScreenScraper didn't answer - try again" }
            Log.i(TAG, "gallery: " + all.groupingBy { "${it.kind}/${it.title}" }.eachCount())
            show(loading = false, note)
        }.start()
    }

    private fun bare(s: String) = s.lowercase().replace(Regex("^(the|a) |, (the|a)\\b"), "").filter { it.isLetterOrDigit() }

    /** A game's media as choices: our region order, each file once. */
    private fun offersOf(jeu: JSONObject, system: String?, seen: HashSet<String>): List<Offer> {
        val a = jeu.optJSONArray("medias") ?: return emptyList()
        val medias = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        val id = jeu.optString("id")
        fun of(type: String) = medias.filter { it.optString("type") == type && it.optString("url").isNotEmpty() }
            .sortedBy { REGIONS.indexOf(it.optString("region")).let { r -> if (r < 0) 99 else r } }
        fun make(md: JSONObject, kind: String, title: String, n: Int, other: String? = null, still: Offer? = null): Offer? {
            val ext = md.optString("format", if (kind == Art.VIDEO) "mp4" else "jpg").lowercase()
            if (kind == Art.VIDEO && ext != "mp4" || kind != Art.VIDEO && ext !in setOf("jpg", "jpeg", "png", "webp")) return null
            val mark = md.optString("md5").ifEmpty { md.optString("sha1") }.ifEmpty { "$id-${md.optString("type")}-${md.optString("region")}-$n" }
            val key = Integer.toHexString(mark.hashCode()) + Integer.toHexString("$mark$kind".reversed().hashCode())
            return Offer(kind, title, listOfNotNull(system, REGION_NAMES[md.optString("region")]).joinToString("  •  "), key, md.getString("url"), ext, other, still)
        }
        val shot = of("ss").firstOrNull()?.let { make(it, Art.BACK, "", 0) }
        return OFFER_TYPES.flatMap { (type, kind, title) ->
            val list = of(type).ifEmpty { if (type == "video-normalized") of("video") else emptyList() }
            list.mapIndexedNotNull { n, md -> make(md, kind, title, n, if (kind == Art.VIDEO) of("video").getOrNull(n)?.optString("url") else null, if (kind == Art.VIDEO) shot else null) }
        }.filter { seen.add(it.kind + it.key) }
    }

    private suspend fun fetch(ctx: Context, name: String, url: String, good: (File) -> Boolean = { true }): File? {
        val f = File(galleryDir(ctx), name)
        if (f.isFile) return f
        val g = gate ?: return null
        g.acquire()
        try {
            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (f.isFile) f
                else try { if (download(url, f, good)) f else null } catch (e: Exception) { Log.w(TAG, "gallery file: ${e.javaClass.simpleName}"); null }
            }
        } finally { g.release() }
    }

    /** A small picture for the strip (videos: a screenshot of the game). */
    suspend fun small(ctx: Context, o: Offer): File? {
        val p = if (o.kind == Art.VIDEO) o.still ?: return null else o
        return fetch(ctx, "${p.key}-s.${p.ext}", p.url + "&maxwidth=360&maxheight=360")
    }

    /** The whole thing, in the size liteBlue saves. null = can't be loaded, or the video doesn't play here. */
    suspend fun full(ctx: Context, o: Offer): File? = when (o.kind) {
        Art.VIDEO -> fetch(ctx, "${o.key}.mp4", o.url) { Art.canPlay(it) } ?: o.other?.takeIf { it != o.url && it.isNotEmpty() }?.let { fetch(ctx, "${o.key}-o.mp4", it) { f -> Art.canPlay(f) } }
        Art.BACK -> fetch(ctx, "${o.key}.${o.ext}", o.url + "&maxwidth=1280")
        else -> fetch(ctx, "${o.key}.${o.ext}", o.url + "&maxheight=720")
    }

    fun useOffer(dir: File, base: String, o: Offer, f: File): Boolean {
        val ok = Art.place(dir, o.kind, base, f)
        if (ok && o.kind == Art.VIDEO) setNoVideo(dir, base, false)
        return ok
    }

    // ------------------------------------------------------------------ the gallery of one system's picture

    /** What there is for a system: found = a game searched by name, list = ScreenScraper's own pictures of the system. */
    class SysOffers(val id: String = "", val loading: Boolean = false, val list: List<Offer> = emptyList(), val found: List<Offer> = emptyList(), val note: String? = null)
    var sysOffers by mutableStateOf(SysOffers())
        private set
    @Volatile private var sysRun = 0
    private var sysMedias: Map<String, JSONArray>? = null      // ScreenScraper id -> medias; memory only (the addresses hold the login)

    fun forgetSystemOffers() { sysRun++; sysOffers = SysOffers() }

    /** The user's apps and Android Games: no system of ScreenScraper's, their artwork is searched on all of them. */
    private val SystemDef.free get() = app != null || id == OwnApp.GROUP
    private fun whyNot(ctx: Context, def: SystemDef) = when {
        user == null || prefs.getString("pass", null) == null || !signedIn -> "Sign in to ScreenScraper for more"
        status.running -> "A download is running"
        !online(ctx) -> "Connect to Wi-Fi for more"
        def.ssid.isEmpty() && !def.free -> "ScreenScraper doesn't have this system"
        else -> null
    }

    /** ScreenScraper's pictures of the system itself; with [text]: the artwork of any game of that name on this system. */
    fun loadSystemOffers(ctx: Context, def: SystemDef, text: String? = null) {
        if (def.app != null && text == null) { loadSystemOffers(ctx, def, def.name); return }          // an app: artwork of its name, on any system
        if (def.free && text == null) { sysOffers = SysOffers(def.id, false, note = whyNot(ctx, def)?.takeIf { !signedIn }); return }      // Android Games: only what is searched for
        val was = sysOffers.takeIf { it.id == def.id } ?: SysOffers(def.id)
        val why = whyNot(ctx, def)
        if (why != null) { sysOffers = SysOffers(def.id, false, was.list, was.found, why); return }
        val run = ++sysRun
        val u = user!!; val p = prefs.getString("pass", null)!!
        sysOffers = SysOffers(def.id, true, was.list, was.found)
        gate = kotlinx.coroutines.sync.Semaphore(prefs.getInt("threads", 1).coerceIn(1, 4))
        val app = ctx.applicationContext
        Thread {
            var list = was.list; var found = was.found; var note: String? = null
            try {
                if (text == null) {
                    galleryDir(app).deleteRecursively()
                    list = systemOffers(systemMedias(u, p)[def.ssid])
                } else {
                    val (code, body) = get("$API/jeuRecherche.php?" + query(auth(u, p) + (if (!def.free) listOf("systemeid" to def.ssid) else emptyList()) + ("recherche" to text)))
                    if (code != 404) check(code)
                    val a = if (code == 404) null else JSONObject(body).getJSONObject("response").optJSONArray("jeux")
                    val seen = HashSet<String>()
                    val hits = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.flatMap { j ->
                        val name = byRegion(texts(j, "noms"))?.let { Art.plain(it) } ?: return@flatMap emptyList<Offer>()
                        offersOf(j, null, seen).filter { it.title == "Artwork" }.map { Offer(it.kind, name, "ScreenScraper", it.key, it.url, it.ext) }
                    }.take(40)
                    if (hits.isEmpty()) note = "Nothing for $text" else found = hits
                }
            } catch (e: Stop) { note = e.message }
            catch (e: java.net.UnknownHostException) { note = "Connect to Wi-Fi for more" }
            catch (e: Exception) { Log.w(TAG, "system pictures: ${e.javaClass.simpleName}"); note = "ScreenScraper didn't answer" }
            Log.i(TAG, "system pictures ${def.id}: ${list.size} of the system, ${found.size} found by name")
            Art.onMain {
                if (run != sysRun) return@onMain
                sysOffers = SysOffers(def.id, false, list, found, note)
                if (text != null && note == null) SysGallery.focus(found[0].key)
            }
        }.start()
    }

    private fun systemMedias(u: String, p: String): Map<String, JSONArray> = sysMedias ?: run {
        val (code, body) = get("$API/systemesListe.php?" + query(auth(u, p)))
        check(code)
        val a = JSONObject(body).getJSONObject("response").getJSONArray("systemes")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { s -> s.optJSONArray("medias")?.let { s.optString("id") to it } }.toMap().also { sysMedias = it }
    }

    private fun systemOffers(a: JSONArray?): List<Offer> {
        val medias = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.filter { it.optString("url").isNotEmpty() }
        // The rest of what it has are logos, bezels, icons, labels and plain grey backgrounds.
        return listOf("photo" to "The machine", "illustration" to "The machine, drawn").flatMap { (type, title) ->
            medias.filter { it.optString("type") == type && it.optString("format").lowercase() in setOf("jpg", "jpeg", "png", "webp") }.mapIndexed { n, md ->
                val mark = md.optString("md5").ifEmpty { md.optString("sha1") }.ifEmpty { "$n" }
                Offer(Art.BACK, title, "ScreenScraper", "sys-$type-${Integer.toHexString(mark.hashCode())}", md.getString("url"), md.getString("format").lowercase())
            }
        }
    }

    /** The whole picture for a system: it fills the screen and is zoomed in, so bigger than a game's background. */
    suspend fun fullSystem(ctx: Context, o: Offer): File? = fetch(ctx, "${o.key}-b.${o.ext}", o.url + "&maxwidth=1920")

    /**
     * Saved backgrounds are 1280 wide: enough behind a game, a bit soft for a system. Gets the same picture bigger, or
     * gives back [f] (offline, signed out, nothing bigger, or the game's artwork is another picture). Not on the main thread.
     */
    fun bigger(ctx: Context, def: SystemDef, game: Game, f: File): File {
        if (def.free || whyNot(ctx, def) != null) return f
        return try {
            val base = artBase(game.path)
            val dir = File(ctx.getExternalFilesDir("media"), def.id)
            if (Art.own(dir, Art.BACK, base)) return f
            val md = lookUp(def, game, ids(dir)[base], user!!, prefs.getString("pass", null)!!)?.optJSONArray("medias")?.let { best(it, "fanart") } ?: return f
            val ext = md.optString("format", "jpg").lowercase()
            if (ext !in setOf("jpg", "jpeg", "png", "webp")) return f
            val to = File(galleryDir(ctx), "game-${Integer.toHexString(game.path.hashCode())}.$ext")
            if ((to.isFile || download(md.getString("url") + "&maxwidth=1920", to)) && Art.same(f, to)) to else f
        } catch (e: Exception) { Log.w(TAG, "bigger: ${e.javaClass.simpleName}"); f }
    }

    /**
     * An app of the user's (Own.kt), by its name on any system: the release year (the earliest one) and a picture for its tile; its cover and
     * details are kept for Recent and Faves. [typed] = the user wrote the name: if it isn't clear, they are asked which game it is.
     */
    fun forApp(act: Activity, def: SystemDef, typed: Boolean, done: (year: Int?, pic: File?, note: String?) -> Unit) {
        whyNot(act, def)?.let { done(null, null, it); return }
        val u = user!!; val p = prefs.getString("pass", null)!!; val app = act.applicationContext
        fun take(l: List<Hit>) = Thread {
            var pic: File? = null
            // The first year of all its releases: ports come later.
            val year = l.flatMap { texts(it.jeu, "dates") }.mapNotNull { it.optString("text").take(4).toIntOrNull() }.filter { it in 1970..2100 }.minOrNull()
            val best = l.sortedByDescending { it.score }; val medias = best.mapNotNull { it.jeu.optJSONArray("medias") }
            val note = try {
                val dir = File(app.getExternalFilesDir("media"), def.media); val base = def.app!!
                saveInfo(best[0].jeu, Art.infoFile(dir, base), best.map { it.jeu })
                fun get(type: String, size: String, to: (String) -> File): File? = medias.firstNotNullOfOrNull { best(it, type) }?.let { m ->
                    val ext = m.optString("format", "jpg").lowercase(); if (ext !in setOf("jpg", "jpeg", "png", "webp")) null else to(ext).takeIf { download(m.getString("url") + size, it) } }
                pic = get("fanart", "&maxwidth=1920") { File(galleryDir(app), "${def.id}.$it") }
                pic?.let { Art.place(dir, Art.BACK, base, it) }
                get("box-2D", "&maxheight=720") { File(File(dir, Art.COVER), "$base.$it") }?.let { Art.dropOthers(it) }
                if (pic == null) "No artwork of it on ScreenScraper" else null
            } catch (e: Stop) { e.message } catch (e: Exception) { Log.w(TAG, "app: ${e.javaClass.simpleName}"); "ScreenScraper didn't answer" }
            Log.i(TAG, "app ${def.app}: ${l.size} entries, year $year, picture ${pic != null}")
            Art.changed(null); Art.onMain { done(year, pic, note) }
            // Its video comes last: nobody has to wait for it.
            if (wantVideos) runCatching {
                val dir = File(app.getExternalFilesDir("media"), def.media); val base = def.app!!
                val j = Job(def, Game(OwnApp.PRE + base, def.name, ""), dir, base, listOf("video"), null)
                if (medias.any { getVideo(j, it) }) { Art.onMain { Own.late(base) }; Art.changed(null) }
            }.onFailure { Log.w(TAG, "app video: ${it.javaClass.simpleName}") }
        }.start()
        Thread {
            var why: String? = null
            val all = try { find(u, p, def.name, null) } catch (e: Stop) { why = e.message; emptyList() }
                catch (e: Exception) { Log.w(TAG, "app: ${e.javaClass.simpleName}"); why = "ScreenScraper didn't answer"; emptyList() }
            val same = all.filter { bare(def.name) in it.names }
            Art.onMain {
                val names = all.groupBy { bare(it.name) }.values.toList()
                if (same.isNotEmpty()) take(same)
                else if (names.isEmpty() || !typed || act.isFinishing) done(null, null, why ?: "ScreenScraper doesn't know this name. Change it, or pick the year and the picture yourself.")
                else AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Which game is it?")
                    .setItems(names.map { l -> listOfNotNull(l[0].name, l.mapNotNull { it.year }.minOrNull()).joinToString("  •  ") }.toTypedArray()) { _, i -> take(names[i]) }
                    .setNegativeButton("None of them") { _, _ -> done(null, null, null) }.setOnCancelListener { done(null, null, null) }.show().focusFirst()
            }
        }.start()
    }

    /** Type a game's name: its artwork joins the strip. */
    fun systemSearchDialog(act: Activity, def: SystemDef) {
        whyNot(act, def)?.let { Nav.message = it; return }
        if (sysOffers.loading) { Nav.message = "One moment…"; return }
        val pad = (16 * act.resources.displayMetrics.density).toInt()
        val name = EditText(act).apply {
            hint = "Name of a game"; setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        fun go() { val t = name.text.toString().trim(); if (t.isNotEmpty()) loadSystemOffers(act, def, t) }
        val box = LinearLayout(act).apply { setPadding(pad, pad / 2, pad, 0); orientation = LinearLayout.VERTICAL; addView(name) }
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (def.free) "Search artwork by name" else "Artwork of which ${def.name} game?").setView(box)
            .setPositiveButton("Search") { _, _ -> go() }.setNegativeButton("Cancel", null).create()
        name.setOnEditorActionListener { _, id, e ->
            if (id == EditorInfo.IME_ACTION_SEARCH || e?.action == android.view.KeyEvent.ACTION_DOWN) { dlg.dismiss(); go() }
            true
        }
        dlg.setOnShowListener {
            name.requestFocus()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.let { b -> name.id = android.view.View.generateViewId(); name.nextFocusDownId = b.id }
        }
        dlg.show()
    }

    // ------------------------------------------------------------------ all games

    private fun run(root: File, u: String, p: String, m: Mode, sc: Scope, only: String?) {
        val jobs = ArrayList<Job>()
        for (e in Library.systems) {
            if (e.def.ssid.isEmpty() || e.games.isEmpty() || (only != null && e.def.id != only)) continue
            val dir = File(root, e.def.id)
            val notFound = lines(File(dir, ".notfound")).toHashSet()
            val ids = ids(dir)
            for (g in e.games) {
                val base = artBase(g.path)
                // New games: never asked for. Otherwise all incomplete ones, also the unknown (ScreenScraper grows all the time).
                val asked = base in notFound || Art.hasInfo(dir, base)
                if (sc == Scope.New && asked) continue
                val need = need(dir, base, m)
                if (need.isNotEmpty()) jobs += Job(e.def, g, dir, base, need, ids[base])
            }
        }
        if (jobs.isEmpty()) { status = Status(line = if (sc == Scope.New) "No new games" else "Nothing to get - every game has it already"); Nav.message = status.line; return }

        val threads = prefs.getInt("threads", 1).coerceIn(1, 4)
        pics.set(0); vids.set(0); failed.set(0)
        val done = AtomicInteger(); val found = AtomicInteger(); val missed = AtomicInteger()
        val stopWhy = arrayOfNulls<String>(1)
        val t0 = android.os.SystemClock.elapsedRealtime()
        val pool = Executors.newFixedThreadPool(threads)
        for (j in jobs) pool.execute {
            if (stop.get()) return@execute
            try {
                when (scrape(j, u, p)) {
                    true -> { found.incrementAndGet(); known(j.dir, j.base) }
                    false -> { missed.incrementAndGet(); markNotFound(j) }
                }
            } catch (e: Stop) { stopWhy[0] = e.message; stop.set(true) }
            catch (e: java.net.UnknownHostException) { stopWhy[0] = "No internet - connect to Wi-Fi first"; stop.set(true) }
            catch (e: Exception) { failed.incrementAndGet(); Log.w(TAG, "${j.game.name}: ${e.javaClass.simpleName}") }   // never the text: it can hold the login
            val d = done.incrementAndGet()
            status = Status(true, j.def.name, d, jobs.size, found.get(), missed.get(), if (stop.get()) "Stopping…" else "", pics.get(), vids.get(), left(t0, d, jobs.size))
        }
        pool.shutdown()
        pool.awaitTermination(7, TimeUnit.DAYS)
        val why = stopWhy[0] ?: if (stop.get()) "Stopped" else "Done"
        last = "Last download: ${counts()}" + (if (failed.get() > 0) ", ${failed.get()} failed" else "") + if (why != "Done") "  •  $why" else ""
        Art.changed(null)         // lists show the new art at once
        prefs.edit().putString("last", last).putString("quota", quota).apply()
        status = Status(false, "", done.get(), jobs.size, found.get(), missed.get(), why, pics.get(), vids.get())
        Nav.message = "Game art: $why - ${counts()}"
        Log.i(TAG, "$why: ${done.get()}/${jobs.size}, found ${found.get()}, not found ${missed.get()}, ${counts()}, ${failed.get()} failed")
    }

    private fun left(t0: Long, done: Int, all: Int): String {
        if (done < 5 || done >= all) return ""
        val min = ((android.os.SystemClock.elapsedRealtime() - t0) / done * (all - done) / 60_000.0).let { Math.ceil(it).toInt() }
        return if (min >= 60) "about ${min / 60} h ${min % 60} min left" else "about $min min left"
    }

    private class Stop(why: String) : Exception(why)

    @Synchronized private fun markNotFound(j: Job) {
        j.dir.mkdirs()
        File(j.dir, ".notfound").let { if (j.base !in lines(it)) it.appendText(j.base + "\n") }
    }

    private fun check(code: Int) {
        when (code) {
            200 -> {}
            403 -> throw Stop("ScreenScraper refused the sign-in - sign in again")
            430 -> throw Stop("Daily ScreenScraper limit reached - try again tomorrow")
            else -> throw Stop(problem(code))
        }
    }

    /** true = found (media saved), false = ScreenScraper doesn't know the game. */
    private fun scrape(j: Job, u: String, p: String): Boolean {
        val jeu = lookUp(j.def, j.game, j.gameId, u, p) ?: return false
        if ("info" in j.need) { saveInfo(jeu, File(File(j.dir, "info"), "${j.base}.json")); Art.infoDownloaded(j.dir, j.base) }
        val medias = jeu.optJSONArray("medias") ?: return true
        for (type in j.need) {
            if (type == "info") continue
            if (type == "video") { if (getVideo(j, medias)) continue }
            val m = when (type) {
                "video" -> null
                // No fanart: the game's own in-game screenshot is the background (small, but the game's real art).
                "fanart" -> best(medias, "fanart") ?: best(medias, "ss")
                else -> best(medias, type)
            }
            if (m != null) savePicture(j, type, m)
        }
        return true
    }

    private fun savePicture(j: Job, type: String, m: JSONObject) {
        val (folder, ext, size) = if (type == "fanart") Triple("fanarts", m.optString("format", "jpg"), "&maxwidth=1280")
            else Triple("box2d", m.optString("format", "png"), "&maxheight=720")
        if (!ext.matches(Regex("[a-z0-9]{2,4}"))) return
        if (download(m.getString("url") + size, File(File(j.dir, folder), "${j.base}.$ext"))) pics.incrementAndGet()
        else { failed.incrementAndGet(); Log.w(TAG, "${j.game.name}: $type not saved") }
    }

    /** Asks ScreenScraper for one game. null = it doesn't know it. */
    private fun lookUp(def: SystemDef, game: Game, gameId: String?, u: String, p: String): JSONObject? {
        if (quotaLeft <= 0) throw Stop("Daily ScreenScraper limit reached - try again tomorrow")
        val f = File(game.path)
        // A game picked by hand is asked for by its number, everything else by file name, size and checksum.
        val q = auth(u, p) + if (gameId != null) listOf("systemeid" to def.ssid, "gameid" to gameId) else mutableListOf("systemeid" to def.ssid, "romtype" to "rom", "romnom" to if (Library.numbered(f)) "${game.name}.${f.extension}" else f.name).apply {
            if (def.id in ARCADE) add("romtaille" to f.length().toString())
            else fingerprint(f)?.let { (crc, size) -> if (crc != null) add("crc" to crc); add("romtaille" to size.toString()) }
        }
        val (code, body) = get("$API/jeuInfos.php?" + query(q))
        if (code == 404) return null
        check(code)
        val resp = JSONObject(body).getJSONObject("response")
        resp.optJSONObject("ssuser")?.let { su ->
            val today = su.optString("requeststoday").toIntOrNull(); val max = su.optString("maxrequestsperday").toIntOrNull()
            if (today != null && max != null && max > 0) { quotaLeft = (max * 95 / 100) - today; quota = "$today of $max requests used today" }
        }
        return resp.getJSONObject("jeu")
    }

    /** ScreenScraper's small video, or its original one if this device can't play the small one. false = it has none. */
    private fun getVideo(j: Job, medias: JSONArray): Boolean {
        val all = listOfNotNull(best(medias, "video-normalized"), best(medias, "video")).filter { it.optString("format", "mp4") == "mp4" }
        if (all.isEmpty()) return false
        val to = File(File(j.dir, "videos"), "${j.base}.mp4")
        var bad = 0
        for (v in all) {
            var plays = true
            if (download(v.getString("url"), to) { Art.canPlay(it).also { ok -> plays = ok } }) { vids.incrementAndGet(); setNoVideo(j.dir, j.base, false); return true }
            if (!plays) { bad++; Log.i(TAG, "${j.game.name}: ${v.optString("type")} doesn't play on this device") }
        }
        if (bad == all.size) {
            setNoVideo(j.dir, j.base, true)
        } else { failed.incrementAndGet(); Log.w(TAG, "${j.game.name}: video not saved") }
        return true
    }

    private fun texts(jeu: JSONObject, key: String) = jeu.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun byRegion(l: List<JSONObject>) = l.minByOrNull { REGIONS.indexOf(it.optString("region")).let { r -> if (r < 0) 99 else r } }?.optString("text")

    /**
     * The game's details (X in a game list): name, year, genre, players, developer, publisher, rating (0-20),
     * description - English where there is a choice. Same file format GameInfo reads.
     */
    private fun saveInfo(jeu: JSONObject, to: File, more: List<JSONObject> = emptyList()) {
        fun texts(key: String) = texts(jeu, key)
        fun byLang(l: List<JSONObject>) = (l.firstOrNull { it.optString("langue") == "en" } ?: l.firstOrNull())?.optString("text")
        val genre = texts("genres").firstOrNull()?.optJSONArray("noms")?.let { a -> byLang((0 until a.length()).mapNotNull { a.optJSONObject(it) }) }
        val o = JSONObject()
        fun put(k: String, v: String?) { if (!v.isNullOrBlank()) o.put(k, Art.plain(v).trim()) }
        put("name", byRegion(texts("noms")))
        put("year", byRegion(texts("dates"))?.take(4))
        put("genre", genre)
        put("players", jeu.optJSONObject("joueurs")?.optString("text"))
        put("developer", jeu.optJSONObject("developpeur")?.optString("text"))
        put("publisher", jeu.optJSONObject("editeur")?.optString("text"))
        put("rating", jeu.optJSONObject("note")?.optString("text"))
        // No English text here: the same game on another system may have one.
        val english = (listOf(jeu) + more).firstNotNullOfOrNull { g -> texts(g, "synopsis").firstOrNull { it.optString("langue") == "en" }?.optString("text") }
        put("description", english ?: byLang(texts("synopsis")))
        Art.write(to, Art.keepMine(Art.readInfo(to), o))      // what the user typed stays
    }

    /** Best media of [type]: by region order, then English. */
    private fun best(a: JSONArray, type: String): JSONObject? {
        var pick: JSONObject? = null; var score = Int.MIN_VALUE
        for (i in 0 until a.length()) {
            val m = a.optJSONObject(i) ?: continue
            if (m.optString("type") != type) continue
            val r = REGIONS.indexOf(m.optString("region")).let { if (it < 0) REGIONS.size else it }
            val s = -r * 10 + (if (m.optString("langue").let { it.isEmpty() || it == "en" }) 1 else 0)
            if (s > score) { score = s; pick = m }
        }
        return pick
    }

    /** (crc32, size) of the game: the ROM inside a zip (from the zip's own table, no unpacking), else the file itself. */
    private fun fingerprint(f: File): Pair<String?, Long>? = try {
        if (f.extension.equals("zip", true)) ZipFile(f).use { z ->
            val e = z.entries().asSequence().filter { !it.isDirectory }.maxByOrNull { it.size } ?: return null
            hex(e.crc) to e.size
        } else if (f.length() <= HASH_LIMIT) {
            val c = CRC32(); val buf = ByteArray(1 shl 16)
            f.inputStream().use { s -> while (true) { val n = s.read(buf); if (n < 0) break; c.update(buf, 0, n) } }
            hex(c.value) to f.length()
        } else null to f.length()
    } catch (e: IOException) { null to f.length() }

    private fun hex(v: Long) = String.format("%08X", v)

    // ------------------------------------------------------------------ http

    private fun auth(u: String, p: String) = mutableListOf("softname" to SOFT, "output" to "json", "ssid" to u, "sspassword" to p).apply {
        // Without a developer ID ScreenScraper still answers a signed-in user (slower, one thread).
        if (hasDevId) { add("devid" to BuildConfig.SS_DEVID); add("devpassword" to BuildConfig.SS_DEVPASSWORD) }
    }

    private fun query(q: List<Pair<String, String>>) = q.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }

    private fun problem(code: Int) = when (code) {
        401, 423 -> "ScreenScraper is busy or closed right now - try again later"
        429 -> "ScreenScraper says: too many requests - try again later"
        else -> "ScreenScraper error $code"
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 40_000
        setRequestProperty("User-Agent", SOFT)
    }

    private fun get(url: String): Pair<Int, String> {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                val c = open(url)
                try {
                    val code = c.responseCode
                    if (code >= 500 && attempt < 2) { Thread.sleep(800L * (attempt + 1)); return@repeat }
                    val body = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                    return code to body
                } finally { c.disconnect() }
            } catch (e: IOException) { last = e; Thread.sleep(800L * (attempt + 1)) }
        }
        throw last ?: IOException("no answer")
    }

    /** Saves to a temp file first, so a half-downloaded file never looks like real art. */
    private fun download(url: String, to: File, good: (File) -> Boolean = { true }): Boolean {
        to.parentFile?.mkdirs()
        val tmp = File(to.parentFile, ".${to.name}.part")
        val c = open(url)
        try {
            if (c.responseCode != 200) return false
            if (c.contentType?.startsWith("text") == true) return false    // "NOMEDIA" and other answers come as text
            c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            val ok = tmp.length() > 0 && good(tmp) && tmp.renameTo(to)
            if (ok && to.extension != "mp4") Art.dropOthers(to)
            return ok
        } finally { c.disconnect(); tmp.delete() }
    }
}
