package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.NumberPicker
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.roundToInt

/** An app or Android game the user put among the systems: with a tile of its own on the main screen, or ([group]) in the list of Android Games. */
data class OwnApp(val pkg: String, val name: String, val year: Int, val group: Boolean) {
    val def get() = SystemDef(PRE + pkg, "x-$pkg", name, name, "", "", "$year", emptyList(), emptySet(), pkg)
    val game get() = Game(PRE + pkg, name, Library.sortKey(name))
    companion object {
        const val PRE = "app:"
        /** The system "Android Games", and the folder with the pictures of all these apps. */
        const val GROUP = "android"
        val groupDef by lazy { SystemDef("app:", GROUP, "Android Games", "Android", "", "", "", emptyList(), emptySet()) }      // no year (user): its games are from all years
    }
}

/** "2004  •  ", or nothing for a system without a year (Android Games). */
internal fun SystemDef.since() = if (year.isEmpty()) "" else "$year  •  "

/**
 * The user's own apps among the systems (X on an app > "Add to Systems"): name, release year and picture, found by itself on
 * ScreenScraper and changed here. Where: on the main screen, or in Android Games. A starts the app; for Recent, Faves and the counted starts it is one game ("app:<package>").
 */
object Own {
    private var app: Context? = null
    private var list: List<OwnApp> = emptyList()

    /** The page: what is being added or changed. */
    var draft by mutableStateOf<OwnApp?>(null); private set
    var added by mutableStateOf(false); private set          // already among the systems
    var row by mutableIntStateOf(0)
    var note by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    private var yearByHand = false; private var picByHand = false
    private var run = 0

    fun init(ctx: Context) {
        app = ctx.applicationContext
        list = runCatching {
            val a = JSONArray(prefs(ctx).getString("list", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }.map { OwnApp(it.getString("pkg"), it.getString("name"), it.getInt("year"), it.optBoolean("group")) }
        }.onFailure { Log.w("LiteBlue", "own apps: ${it.javaClass.simpleName}") }.getOrDefault(emptyList())
    }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("own", Context.MODE_PRIVATE)
    private fun save(l: List<OwnApp>) {
        list = l
        val a = JSONArray(); for (o in l) a.put(JSONObject().put("pkg", o.pkg).put("name", o.name).put("year", o.year).put("group", o.group))
        app?.let { prefs(it).edit().putString("list", a.toString()).apply() }
    }

    fun has(pkg: String) = list.any { it.pkg == pkg }
    private fun there(pkg: String) = app?.packageManager?.getLaunchIntentForPackage(pkg) != null
    /** The ones that are installed: Android Games with its list, the others as systems with one game. */
    fun entries(): List<SystemEntry> { val (group, single) = list.filter { there(it.pkg) }.partition { it.group }
        return (if (group.isEmpty()) emptyList() else listOf(SystemEntry(OwnApp.groupDef, File(OwnApp.PRE), group.map { it.game }.sortedBy { it.sort }))) +
            single.map { SystemEntry(it.def, File(OwnApp.PRE + it.pkg), listOf(it.game)) } }
    /** Every added app that is installed, for Artwork > System pictures. */
    fun all(): List<SystemEntry> = list.filter { there(it.pkg) }.sortedBy { Library.sortKey(it.name) }.map { SystemEntry(it.def, File(OwnApp.PRE + it.pkg), listOf(it.game)) }
    /** The game of an app that is in Android Games, null = it has a tile of its own (or is none of the user's apps). */
    fun inGroup(pkg: String?): Game? = if (pkg == null) null else list.firstOrNull { it.pkg == pkg && it.group }?.game
    /** An app was installed or removed: its tile comes or goes. */
    fun check() { if (list.isEmpty()) return
        val shown = Library.systems.flatMap { s -> if (s.def.app != null || s.def.id == OwnApp.GROUP) s.games.mapNotNull { it.app } else emptyList() }.toSet()
        if (shown != list.filter { there(it.pkg) }.map { it.pkg }.toSet()) Library.appsChanged() }

    fun start(ctx: Context, pkg: String) {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try { ctx.startActivity(i!!); Library.played(OwnApp.PRE + pkg) } catch (e: Exception) { Nav.message = "Could not open it" }
    }
    fun start(pkg: String) { app?.let { start(it, pkg) } }

    // ------------------------------------------------------------------ the page

    /** From the Apps tab (X). */
    fun add(act: Activity, a: AppEntry) {
        val pkg = a.component.packageName
        if (has(pkg)) { edit(pkg); return }
        yearByHand = false; picByHand = false; added = false; row = 4; note = null
        val o = OwnApp(pkg, a.label, Calendar.getInstance().get(Calendar.YEAR), prefs(act).getBoolean("group", false))      // where the last one went
        draft = o; card(o); look(act, typed = false)
    }
    /** X on its tile. */
    fun edit(pkg: String) {
        val o = list.firstOrNull { it.pkg == pkg } ?: return
        yearByHand = true; picByHand = true; added = true; row = 0; note = null; busy = false; run++
        draft = o; card(o)
    }
    /** B: something new is forgotten, changes to one that is there are kept. */
    fun close() {
        val o = draft ?: return
        run++; busy = false; draft = null
        if (!added) forget(o)
    }

    private fun change(o: OwnApp) {
        draft = o
        if (added) { val moved = list.firstOrNull { it.pkg == o.pkg }?.group != o.group
            save(list.map { if (it.pkg == o.pkg) o else it }); writeInfo(o); Library.appsChanged { if (moved) find(o) } }
    }

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val o = draft ?: return
        when {
            code == KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) row-- else if (repeat == 0) row = 4
            code == KeyEvent.KEYCODE_DPAD_DOWN -> if (row < 4) row++ else if (repeat == 0) row = 0
            row == 1 && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> setYear(o.year + if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            repeat != 0 -> {}
            row == 2 && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) -> move()
            code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER -> press(act, row)
            code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE -> close()
        }
    }
    private fun lastYear() = maxOf(2030, Calendar.getInstance().get(Calendar.YEAR) + 1)
    private fun setYear(y: Int) { val o = draft ?: return; yearByHand = true; change(o.copy(year = y.coerceIn(1970, lastYear()))) }
    private fun move() { val o = draft ?: return; change(o.copy(group = !o.group)) }
    /** Shows where it stands now: its tile, or Android Games. */
    private fun find(o: OwnApp) { val i = Library.systems.indexOfFirst { if (o.group) it.def.id == OwnApp.GROUP else it.def.app == o.pkg }; if (i >= 0) { Nav.screen = Screen.Systems; Nav.sys = i } }

    fun press(act: Activity, i: Int) {
        val o = draft ?: return
        row = i
        when (i) {
            0 -> nameDialog(act)
            1 -> {
                val p = NumberPicker(act).apply { minValue = 1970; maxValue = lastYear(); value = o.year; wrapSelectorWheel = false }
                AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Release year").setView(p)
                    .setPositiveButton("OK") { _, _ -> p.clearFocus(); setYear(p.value) }.setNegativeButton("Cancel", null).show()
            }
            2 -> move()
            // In the list: background, cover and video like every other game. On the main screen: the tile's picture.
            3 -> if (o.group) Edit.open(SystemEntry(OwnApp.groupDef, File(OwnApp.PRE), listOf(o.game)), o.game) else { picByHand = true; SystemPic.change(act, o.def) }
            else -> if (added) ask(act, if (o.group) "Take ${o.name} out of Android Games?" else "Take ${o.name} off the Systems screen?", listOf("Yes, remove it (the app stays)" to { remove(o) })) else {
                save(list.filter { it.pkg != o.pkg } + o); added = true; busy = false; draft = null          // a search still running fills in the rest
                writeInfo(o); prefs(act).edit().putBoolean("group", o.group).apply()
                Nav.goHome()
                Library.appsChanged { find(o); Nav.message = if (o.group) "${o.name} is in Android Games now" else "${o.name} is with your systems now" }
            }
        }
    }

    private fun remove(o: OwnApp) {
        save(list.filter { it.pkg != o.pkg }); draft = null
        val path = OwnApp.PRE + o.pkg
        if (Library.isFave(path)) Library.toggleFave(path)
        Library.forgetRecent(path)
        Library.appsChanged { forget(o); Nav.message = "${o.name} is removed, the app is still there" }
    }
    /** Its pictures and texts (all of them were made or downloaded here). */
    private fun forget(o: OwnApp) {
        val ctx = app ?: return; val id = o.def.id; val dir = SystemPic.dir(ctx)
        Art.resetSystem(dir, id)
        File(dir, "$id.webp").delete()
        media()?.let { m -> for (k in listOf(Art.COVER, Art.BACK, Art.VIDEO)) Art.removeFile(m, k, o.pkg); Art.infoFile(m, o.pkg).delete() }
        Art.changed(null)
    }
    private fun media() = app?.getExternalFilesDir("media")?.let { File(it, OwnApp.GROUP) }
    /** A video came after its app was given up. */
    fun late(pkg: String) { if (!has(pkg) && draft?.pkg != pkg) media()?.let { Art.removeFile(it, Art.VIDEO, pkg) } }
    /** The user's name and year in its details, so that lists and the time line show those. */
    private fun writeInfo(o: OwnApp) { runCatching { val f = Art.infoFile(media()!!, o.pkg); f.parentFile?.mkdirs()
        f.writeText(Art.readInfo(f).put("name", o.name).put("year", "${o.year}").toString()); Art.changed(null) } }

    private fun nameDialog(act: Activity) {
        val o = draft ?: return
        val pad = (16 * act.resources.displayMetrics.density).toInt()
        val box = EditText(act).apply { setText(o.name); setSingleLine(); setSelection(text.length)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN }
        fun go() { val t = box.text.toString().trim(); if (t.isEmpty() || draft == null) return
            change(draft!!.copy(name = t)); if (!added) look(act, typed = true) }
        val dlg = AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Name")
            .setView(LinearLayout(act).apply { setPadding(pad, pad / 2, pad, 0); orientation = LinearLayout.VERTICAL; addView(box, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("OK") { _, _ -> go() }.setNegativeButton("Cancel", null).create()
        box.setOnEditorActionListener { _, id, e -> if (id == EditorInfo.IME_ACTION_DONE || e?.action == KeyEvent.ACTION_DOWN) { dlg.dismiss(); go() }; true }
        dlg.setOnShowListener { box.requestFocus(); dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.let { b -> box.id = android.view.View.generateViewId(); box.nextFocusDownId = b.id } }
        dlg.show()
    }

    /** Asks ScreenScraper for the year and a picture. What the user chose by hand stays. */
    private fun look(act: Activity, typed: Boolean) {
        val o = draft ?: return; val me = ++run
        busy = true; note = null
        Scraper.forApp(act, o.def, typed) { year, pic, why ->
            val now = draft?.takeIf { it.pkg == o.pkg } ?: list.firstOrNull { it.pkg == o.pkg }          // still on the page, or added meanwhile
            if (me == run && now != null) {
                note = why; busy = false
                if (year != null && !yearByHand) { val n = now.copy(year = year)
                    if (has(o.pkg)) { save(list.map { if (it.pkg == o.pkg) n else it }); Library.appsChanged() }
                    if (draft?.pkg == o.pkg) draft = n }
                list.firstOrNull { it.pkg == o.pkg }?.let { writeInfo(it) }
                if (pic != null && !picByHand) usePic(o, pic)
            }
        }
    }
    /** The most lively part of the picture (mostly its main character), as if it had been put there by hand: it can be moved later. */
    private fun usePic(o: OwnApp, f: File) = Thread {
        val b = Art.decode(f, 1920) ?: return@Thread
        val w = minOf(b.width, b.height * 4 / 3); val h = minOf(b.height, w * 3 / 4)
        val sx = runCatching { subject(b).first }.getOrDefault(0.5f); val x = (sx * b.width - w / 2f).coerceIn(0f, (b.width - w).toFloat())
        val spot = "$sx 0.5 1.0 ${((sx * b.width - x) / w).coerceIn(0f, 1f)} 0.5"
        if ((draft?.pkg == o.pkg || has(o.pkg)) && !picByHand) Art.saveSystem(SystemPic.dir(app!!), o.def.id, Bitmap.createBitmap(b, x.toInt(), (b.height - h) / 2, w, h), f, spot)
    }.start()

    /** Until there is a real picture: the app's icon in front of its own colours. */
    private fun card(o: OwnApp) {
        val ctx = app ?: return; val dir = SystemPic.dir(ctx) ?: return
        val f = File(dir, "${o.def.id}.webp"); if (f.isFile) return          // made together with the cover below
        Thread { runCatching {
            val icon = ctx.packageManager.getApplicationIcon(o.pkg)
            fun drawn(px: Int) = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { icon.setBounds(0, 0, px, px); icon.draw(Canvas(it)) }
            val out = Bitmap.createBitmap(1440, 1080, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(0xFF14171D.toInt())
            // Three steps up instead of one: soft colours without squares.
            var soft = Bitmap.createScaledBitmap(drawn(96), 5, 5, true); for (s in intArrayOf(20, 80, 320)) soft = Bitmap.createScaledBitmap(soft, s, s, true)
            val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            c.drawBitmap(soft, null, android.graphics.Rect(-180, -360, 1620, 1440), p); c.drawColor(0x70101217)
            // An icon that is a plain square gets round corners.
            val m = android.graphics.RectF(530f, 350f, 910f, 730f); c.clipPath(android.graphics.Path().apply { addRoundRect(m, 76f, 76f, android.graphics.Path.Direction.CW) })
            c.drawBitmap(drawn(380), m.left, m.top, p)
            dir.mkdirs(); val tmp = File(dir, ".${o.def.id}.part")
            if (tmp.outputStream().use { out.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }) tmp.renameTo(f)
            // The icon is its cover too, until ScreenScraper has a real one.
            val games = media()!!; if (Pics.find(File(games, Art.COVER), o.pkg) == null) { val t = File(ctx.cacheDir, "icon.png"); t.outputStream().use { drawn(512).compress(Bitmap.CompressFormat.PNG, 100, it) }; Art.place(games, Art.COVER, o.pkg, t); t.delete() }
            Art.changed(null)
        }.onFailure { Log.w("LiteBlue", "app card: ${it.javaClass.simpleName}") } }.start()
    }
}

@Composable
internal fun OwnPage(u: Units) {
    val ctx = LocalContext.current
    val o = Own.draft ?: return
    val file = remember(o, Pics.version) { (if (o.group) Pics.find(File(File(ctx.getExternalFilesDir("media"), OwnApp.GROUP), Art.BACK), o.pkg) else null) ?: Art.system(SystemPic.dir(ctx), o.def.id) }
    val pic by rememberPic(file, u.px(SCREEN_W).roundToInt(), u.px(SCREEN_H).roundToInt())
    if (file != null) pic?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.45f; scaleY = 1.45f; translationX = -u.px(215f) }, contentScale = ContentScale.Crop) }
    Box(Modifier.fillMaxSize().shadeAt(1f))
    Heading(u, 80f, 26f, if (Own.added) "Your app" else "Add to Systems")
    val act = ctx as Activity; val x = 452f; val w = 448f
    fun y(i: Int) = 160f + i * 88f
    @Composable fun row(i: Int, title: String, line: String, action: String) = SettingRow(u, y(i), title, line, action, Own.row == i, x = x, w = w, h = 78f) { Own.press(act, i) }
    fun arrows(i: Int, t: String) = if (Own.row == i) "‹  $t  ›" else t
    row(0, o.name, "Name", "A  Change")
    row(1, arrows(1, "${o.year}"), if (Own.busy) "Looking it up…" else "Release year", "")
    row(2, arrows(2, if (o.group) "Android Games" else "Main screen"), if (o.group) "One system for all of them" else "Its own tile, placed by its year", "")
    row(3, if (o.group) "Artwork" else "Picture", if (Own.busy) "Looking for some…" else if (o.group) "Background, cover and video" else if (Art.isOwn(SystemPic.dir(ctx), o.def.id)) "Move it or pick another" else "The app's icon", "A  Change")
    row(4, if (Own.added) "Remove" else "Add", if (Own.added) "The app itself stays" else if (o.group) "To Android Games" else "To the main screen", if (Own.added) "A  Remove" else "A  Add")
    Own.note?.let { BasicText(it, Modifier.offset(x = u.dp(x), y = u.dp(y(5) - 2f)).width(u.dp(w)), style = style(u, 18f, color = C.text2, shadow = true), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    BasicText(if (Own.row == 1 || Own.row == 2) "Left / right  Change      B  Back" else "B  Back", Modifier.offset(x = u.dp(80f), y = u.dp(660f)), style = style(u, 20f, color = C.text2, shadow = true))
}
