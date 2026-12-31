package org.stocklite.launcher

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.BatteryManager
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// The rest of the Emotion theme (user, 2026-12-29): clock and battery, Apps, the choice behind X. All of it is drawn into the same soft picture as the
// systems and the games (EmotionLight.kt), so it costs no second layer. Numbers: build/theme-demo/workshop6/menus.js. Settings keep frontBlue's own pages.

/** Emotion draws the whole screen itself: everywhere but in Settings (and while there is nothing to show on the systems screen). */
internal val emotionScreen get() = Themes.theme == Theme.Emotion && Nav.tab != Tab.Settings && !(Nav.tab == Tab.Systems && Library.systems.isEmpty())

// ---------------------------------------------------------------- clock, battery, the name of the page

/** Everything that lies over every page. [dress] is asked for each picture. */
internal class LightCorner(private val ctx: Context) {
    private var time by mutableStateOf(""); private var level by mutableIntStateOf(-1); private var plugged by mutableStateOf(false)
    private var named = 0L; private var tab = Nav.tab
    private val menu = LightMenu(ctx)
    private var clock: Line? = null; private var clockOf = ""

    private val heard = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BATTERY_CHANGED) battery(i) else tick() } }
    fun start() {
        tick()
        ctx.registerReceiver(heard, IntentFilter().apply { addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) })?.let(::battery)
    }
    fun stop() { runCatching { ctx.unregisterReceiver(heard) } }
    private fun tick() { time = clock(ctx) }
    private fun battery(i: Intent) {
        val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        // Dev flags "battery=12" and "charging": to look at.
        level = Dev.flags.firstOrNull { it.startsWith("battery=") }?.substringAfter('=')?.toIntOrNull() ?: if (l < 0) -1 else l * 100 / s
        plugged = Dev.on("charging") || i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 && Dev.flags.none { it.startsWith("battery=") }
    }
    /** The pictures of a tower that rises: read before they are needed, or it would flicker the first time. */
    fun ahead(): List<LightPic> = if (plugged && level >= 0) (steps(level / 100f)..STEPS).map { tower(CHARGING, it) } else emptyList()

    fun dress(s: LightShot): LightShot {
        val now = System.nanoTime(); val words = ArrayList<LightWord>(24); val still = s.t == 20f
        if (Nav.tab != tab) { tab = Nav.tab; named = now }
        if (time.isNotEmpty()) {
            if (clockOf != time) { clockOf = time; clock = lineOf(ctx, time, 23f, GREY, 200f) }
            clock?.let { words += LightWord(it.pic, 873f - it.wide / 2, 50f, 0.95f) }
        }
        if (level >= 0) {
            val v = level / 100f; val low = level < 20 && !plugged; val kind = if (plugged) CHARGING else if (low) LOW else NORMAL
            val h = if (plugged && !still) v + (1 - v) * ease(min(1f, (s.t * 0.55f) % 1.35f)) else v
            words += LightWord(tower(kind, steps(h)), 905.5f, 49.5f, if (low) 0.95f * (0.68f + 0.32f * sin(s.t * 2.2f)) else 0.95f)
        }
        val n = (now - named) / 1e9f
        if (named != 0L && n < 2.6f && !still) lineOf(ctx, tab.label, 23f, GREY, 300f).let { words += LightWord(it.pic, 44f + it.wide / 2, 50f, 0.95f * step01(0f, 0.4f, n) * (1f - step01(1.7f, 2.6f, n))) }
        val dot = menu.draw(words, s.t, now, still)
        return s.copy(top = words, menu = menu.k, dot = dot)
    }

    private companion object {
        const val NORMAL = 0; const val LOW = 1; const val CHARGING = 2
        /** Heights a tower can have: half a dot apart. */
        const val STEPS = 50
        fun steps(v: Float) = (v * STEPS).roundToInt().coerceIn(8, STEPS)
        private val towers = HashMap<Int, LightPic>()
        fun tower(kind: Int, step: Int) = towers.getOrPut(kind * 100 + step) { LightPic("battery|$kind|$step") { towerPic(kind, 38f * step / STEPS) } }
        /** The battery is one tower: 38 units high when full, what is missing only a faint outline of light. */
        fun towerPic(kind: Int, h: Float): Bitmap {
            val b = Bitmap.createBitmap(40, 52, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.scale(2f / 3f, 2f / 3f)
            val on = arrayOf(intArrayOf(190, 198, 238), intArrayOf(236, 82, 54), intArrayOf(70, 160, 255))[kind]; val dark = arrayOf(intArrayOf(50, 62, 168), intArrayOf(130, 30, 22), intArrayOf(0, 62, 255))[kind]
            val x = 17.5f; val y = 61.5f; val s = 18f; val e = 7f; val p = Paint(Paint.ANTI_ALIAS_FLAG)
            fun rgb(v: IntArray, k: Float = 1f, a: Int = 255) = android.graphics.Color.argb(a, (v[0] * k).toInt(), (v[1] * k).toInt(), (v[2] * k).toInt())
            fun shape(vararg q: Float) = Path().apply { moveTo(q[0], q[1]); for (i in 2 until q.size step 2) lineTo(q[i], q[i + 1]); close() }
            fun faces(t: Float, front: Paint.() -> Unit, side: Int, top: Int) {
                p.shader = null; p.color = side; c.drawPath(shape(x + s, y - t, x + s + e, y - t - e, x + s + e, y - e, x + s, y), p)
                p.color = top; c.drawPath(shape(x, y - t, x + e, y - t - e, x + s + e, y - t - e, x + s, y - t), p)
                p.color = -1; p.front(); c.drawRect(x, y - t, x + s, y, p); p.shader = null
            }
            faces(38f, { color = 0x2B606CBE }, 0x1A606CBE, 0x2996A0E6)
            if (kind != NORMAL) { p.color = rgb(dark); p.maskFilter = BlurMaskFilter(if (kind == CHARGING) 13f else 7f, BlurMaskFilter.Blur.NORMAL); c.drawPath(shape(x, y, x, y - h, x + e, y - h - e, x + s + e, y - h - e, x + s + e, y - e, x + s, y), p); p.maskFilter = null }
            val mid = IntArray(3) { blend(on[it].toFloat(), dark[it].toFloat(), if (kind == CHARGING) 0.35f else 0.22f).toInt() }
            faces(h, { shader = LinearGradient(0f, y - h, 0f, y, rgb(mid), rgb(dark, if (kind == CHARGING) 0.85f else 0.55f), Shader.TileMode.CLAMP) }, rgb(dark, 0.6f), rgb(on))
            return b
        }
    }
}

// ---------------------------------------------------------------- X: the light goes out, only the choice is left

internal class LightRow(val name: String, val kind: String, val off: Boolean)
/** [used] = the row a small light stands beside (-1 = none), [mid] = the rows stand in the middle, [foot] = one quiet line below. */
internal class LightChoice(val title: String, val ask: String, val rows: List<LightRow>, val at: Int, val used: Int, val foot: String = "", val mid: Boolean = false)

/** One choice: [line] says what it does (only in the pop-up of the other themes). */
class Ask(val name: String, val line: String, val go: () -> Unit)

/** X on an app: open, app info, uninstall. In Emotion the dark choice below, in every other theme a pop-up like the one with the cores ([AskPopup]). */
object LightAsk {
    var title by mutableStateOf<String?>(null); private set
    var shown = ""; private set                 // stays while the pop-up fades out
    var ask = ""; private set
    var rows: List<Ask> = emptyList(); private set
    var icon: androidx.compose.ui.graphics.ImageBitmap? = null; private set
    var at by mutableIntStateOf(0); private set
    fun open(t: String, a: String, l: List<Ask>, i: androidx.compose.ui.graphics.ImageBitmap? = null) { ask = a; rows = l; icon = i; at = 0; shown = t; title = t }
    fun close() { title = null }
    fun use(i: Int) { val f = rows.getOrNull(i)?.go; at = i; close(); f?.invoke() }
    fun onKey(code: Int, repeat: Int) { val n = rows.size
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (at > 0) at-- else if (repeat == 0) at = n - 1
            KeyEvent.KEYCODE_DPAD_DOWN -> if (at < n - 1) at++ else if (repeat == 0) at = 0
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (repeat == 0) use(at)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_X -> if (repeat == 0) close()
        } }
}

private const val ROW = 54f; private const val ROWS = 7
private fun topOf(n: Int) = 392f - min(n, ROWS) * ROW / 2 + 20f
/** How far a long list has gone up (rows). */
private fun scrolled(at: Int, n: Int) = (at - ROWS / 2).coerceIn(0, max(0, n - ROWS))

/** What is open, for the painter; and where a finger lands. */
@Composable
internal fun EmotionMenu() {
    val act = LocalContext.current as? Activity
    val core = CorePick.def != null
    val now = remember(core, CorePick.rows, CorePick.at, CorePick.now, CorePick.result, CorePick.game, LightAsk.title, LightAsk.at) {
        if (core) {
            val l = CorePick.rows; val at = CorePick.at.coerceIn(0, max(0, l.size - 1)); val plain = { e: Cores.Entry -> !CorePick.special(e) }
            val here = l.getOrNull(at)
            LightChoice(CorePick.head, CorePick.title, l.map { LightRow(it.name, if (plain(it)) (if (it.id.startsWith("app:")) "App" else "Core") else "", !it.ready) }, at,
                l.indexOfFirst { it.id == CorePick.now }, if (here != null && (!plain(here) || CorePick.game != null)) here.line else "")
        } else LightAsk.title?.let { t -> LightChoice(t, LightAsk.ask, LightAsk.rows.map { LightRow(it.name, "", false) }, LightAsk.at, -1, mid = true) }
    }
    androidx.compose.runtime.SideEffect { if (Emotion.choice !== now) Emotion.choice = now }
    DisposableEffect(Unit) { onDispose { Emotion.choice = null } }
    val u = LocalUnits.current; val shown = rememberUpdatedState(now)
    if (now != null) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { o ->
        val c = shown.value ?: return@detectTapGestures; val n = c.rows.size; val x = o.x / u.pxPerUnit; val y = o.y / u.pxPerUnit
        val i = floor((y - topOf(n)) / ROW).toInt()
        if (x !in 230f..730f || i !in 0 until min(n, ROWS)) { if (core) CorePick.close() else LightAsk.close() }
        else { val k = i + scrolled(c.at, n); if (core) { if (act != null) CorePick.use(act, k) } else LightAsk.use(k) }
    } })
}

private class LightMenu(private val ctx: Context) {
    /** 0 = closed .. 1 = everything else is dark. */
    var k = 0f; private set
    private var c: LightChoice? = null; private var last = 0L
    private var w = FloatArray(0); private var dot = 0f; private var pace = 0f; private var up = 0f; private var rows: List<LightRow>? = null
    private val lines = HashMap<String, Line>()
    private fun text(s: String, size: Float, color: Int, room: Float) = lines.getOrPut("$s|$size|$color|$room") { lineOf(ctx, s, size, color, room) }
    private val dotNow = FloatArray(4)

    /** Adds the writing; gives back where the small light stands (x, y, how long it is drawn out, how bright), or null. */
    fun draw(words: MutableList<LightWord>, t: Float, now: Long, still: Boolean): FloatArray? {
        val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
        val open = Emotion.choice; val fresh = k <= 0f
        if (open == null && fresh) { if (c != null) { c = null; rows = null; lines.clear() }; return null }
        if (open != null) c = open
        val c = c ?: return null; val n = c.rows.size
        k = if (still) (if (open != null) 1f else 0f) else clamp01(k + (if (open != null) dt else -dt) / 0.42f)
        val same = rows != null && rows!!.size == n && rows!!.indices.all { rows!![it].name == c.rows[it].name }; rows = c.rows
        val long = scrolled(c.at, n).toFloat()
        if (fresh || !same || still) { w = FloatArray(n) { if (it == c.at) 1f else 0f }; dot = max(0, c.used).toFloat(); pace = 0f; up = long }
        else {
            for (i in 0 until n) w[i] += ((if (i == c.at) 1f else 0f) - w[i]) * (1f - exp(-dt * 13f)); up += (long - up) * (1f - exp(-dt * 13f))
            if (c.used >= 0) { val before = dot; dot += (c.used - dot) * (1f - exp(-dt * 7.5f)); if (dt > 0f) pace = (dot - before) / dt }
        }
        val a = step01(0.35f, 1f, k); if (a <= 0.01f) return null
        val top = topOf(n); val mid = c.mid; val short = n <= ROWS
        fun put(l: Line, x: Float, y: Float, a: Float) { if (a > 0.01f) words += LightWord(l.pic, x, y, a, snap = false) }
        put(text(c.title, 31f, YELLOW, 800f), 480f, top - 84f, a); put(text(c.ask, 22f, GREY, 800f), 480f, top - 38f, a * 0.85f)
        for (i in max(0, up.toInt() - 1)..min(n - 1, up.toInt() + ROWS + 1)) {
            val r = c.rows[i]; val at = i - up; val seen = if (short) 1f else clamp01(1f - max(-at, at - (ROWS - 1)) * 1.6f); if (seen <= 0.01f) continue
            val j = at.coerceIn(0f, 6f); val y = top + ROW * (at + 0.5f) + (1f - step01(0.35f + j * 0.05f, 0.82f + j * 0.03f, k)) * 26f
            val room = if (r.kind.isEmpty()) 480f else 268f; val q = a * seen
            fun name(color: Int, a: Float) { val l = text(r.name, 30f, color, room); put(l, if (mid) 480f else 318f + l.wide / 2, y, a) }
            // Two colours over each other: the light goes from one line to the next.
            if (r.off) name(OFF, q) else { val on = ease(clamp01(w[i])); name(shade(if (short) top + ROW * (i + 0.5f) else 380f), q * (1f - on)); name(LIGHTBLUE, q * on) }
            if (r.kind.isNotEmpty()) text(r.kind, 22f, if (r.off) OFF_KIND else GREY, 120f).let { put(it, 668f - it.wide / 2, y, q * 0.85f) }
        }
        if (c.foot.isNotEmpty()) put(text(c.foot, 20f, GREY, 800f), 480f, top + ROW * min(n, ROWS) + 34f, a * 0.8f)
        if (c.used < 0) return null
        val d = dot - up; if (!short && (d < -0.4f || d > ROWS - 0.6f)) return null
        dotNow[0] = 284f - 480f; dotNow[1] = 360f - (top + ROW * (d + 0.5f)); dotNow[2] = min(26f, abs(pace) * 5f); dotNow[3] = a * (0.94f + 0.06f * sin(t * 2f))
        return dotNow.copyOf()
    }
    private companion object {
        const val OFF = 0xFF4A4C5C.toInt(); const val OFF_KIND = 0xFF3E4050.toInt()
        /** The colour of a line at height [y]: blue at the top, green at the bottom, like the old settings pages. */
        fun shade(y: Float): Int { val f = clamp01((y - 170f) / 400f); return android.graphics.Color.rgb((blend(12f, 18f, f) * 1.2f).toInt(), (blend(92f, 142f, f) * 1.2f).toInt(), (blend(190f, 134f, f) * 1.2f).toInt()) }
    }
}

// ---------------------------------------------------------------- Apps: the icon of light in the middle of the seven lights, its name beside it

/** An app being opened: its icon flies at you, then the app comes. */
internal object AppFly { var app by mutableStateOf<AppEntry?>(null); fun open(a: AppEntry) { if (app == null) app = a } }

private val WHAT = mapOf("com.armsx2" to "PlayStation 2 games", "com.android.chrome" to "Internet", "com.abupdate.fota_demo_iot" to "Firmware updates", "com.ylm.keytset" to "Test your buttons", "me.zhanghai.android.files" to "Files and folders",
    "me.magnum.melonds" to "Nintendo DS games", "com.android.vending" to "Get more apps", "com.retroarch.aarch64" to "Most of your systems", "com.retroarch" to "Most of your systems", "com.android.settings" to "Android settings",
    "com.anbernic.control" to "Fan, speed and lights", "org.dolphinemu.dolphinemu" to "GameCube and Wii games", "com.github.stenzek.duckstation" to "PlayStation games", "org.ppsspp.ppsspp" to "PSP games", "io.recompiled.redream" to "Dreamcast games", "com.dsemu.drastic" to "Nintendo DS games")
/** One quiet line about an app. */
internal fun aboutApp(ctx: Context, a: AppEntry): String = WHAT[a.component.packageName] ?: runCatching {
    android.content.pm.ApplicationInfo.getCategoryTitle(ctx, ctx.packageManager.getApplicationInfo(a.component.packageName, 0).category)?.toString() }.getOrNull() ?: if (a.system) "Part of Android" else "App"

private class AppLines(val icon: LightPic, val name: Line, val what: LightPic)
private fun appLines(ctx: Context, a: AppEntry): AppLines {
    val app = ctx.applicationContext
    return AppLines(LightPic("icon|${a.component.flattenToShortString()}|${System.identityHashCode(a.icon)}") { iconOfLight(app, a) }, lineOf(ctx, a.label, 33f, LIGHTBLUE, WORDS_W, 22f), lineOf(ctx, aboutApp(ctx, a), 25f, GREY, WORDS_W).pic)
}

/** The app's icon made of white light: its own one-colour version if it has one, else its shapes without the plate behind them. */
private fun iconOfLight(ctx: Context, a: AppEntry): Bitmap? {
    val s = 160; val d = runCatching { ctx.packageManager.getActivityIcon(a.component) }.getOrNull() ?: return null
    val one = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val c = Canvas(one); val p = IntArray(s * s); val lum = FloatArray(s * s)
    val mono = (d as? AdaptiveIconDrawable)?.let { if (android.os.Build.VERSION.SDK_INT >= 33) it.monochrome else null }
    if (mono != null) {
        mono.mutate().setBounds(-s / 4, -s / 4, s + s / 4, s + s / 4); mono.draw(c); one.getPixels(p, 0, s, 0, 0, s, s); for (i in p.indices) lum[i] = (p[i] ushr 24) / 255f
    } else {
        // An adaptive icon without its mask: the plate reaches the edges, so the edges say what the plate looks like. Others: transparent = nothing there.
        if (d is AdaptiveIconDrawable) for (l in listOf(d.background, d.foreground)) l?.let { it.mutate().setBounds(-s / 4, -s / 4, s + s / 4, s + s / 4); it.draw(c) } else { d.setBounds(0, 0, s, s); d.draw(c) }
        one.getPixels(p, 0, s, 0, 0, s, s)
        var x0 = s; var x1 = -1; var y0 = s; var y1 = -1; for (i in p.indices) if (p[i] ushr 24 > 128) { val x = i % s; val y = i / s; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
        if (x1 <= x0 || y1 <= y0) { one.recycle(); return null }
        // The colours just inside its outline, a few of each side.
        val edge = ArrayList<Int>(); val n = 14
        for (k in 0..n) { val x = x0 + (x1 - x0) * k / n; val y = y0 + (y1 - y0) * k / n
            for ((sx, sy, dx, dy) in listOf(listOf(x, y0, 0, 1), listOf(x, y1, 0, -1), listOf(x0, y, 1, 0), listOf(x1, y, -1, 0))) { var i = 0; while (i < s / 3) { val q = p[(sy + dy * i) * s + sx + dx * i]; if (q ushr 24 > 200) { val b = p[(sy + dy * min(i + 3, s / 3)) * s + sx + dx * min(i + 3, s / 3)]; edge += if (b ushr 24 > 200) b else q; break }; i++ } } }
        // Only the plate's colour counts, not a shape that touches the edge here and there: colours that many of the others share.
        fun far(a: Int, b: Int): Float { val r = ((a shr 16) and 255) - ((b shr 16) and 255); val g = ((a shr 8) and 255) - ((b shr 8) and 255); val q = (a and 255) - (b and 255); return kotlin.math.sqrt((r * r + g * g + q * q).toFloat()) }
        val plate = edge.filter { e -> edge.count { far(it, e) < 40f } >= edge.size / 6 }.fold(ArrayList<Int>()) { l, e -> if (l.none { far(it, e) < 10f }) l.add(e); l }
        val bright = FloatArray(s * s); val tops = ArrayList<Float>()
        for (i in p.indices) { val v = p[i]; val al = (v ushr 24) / 255f; if (al < 0.05f) continue; val r = (v shr 16) and 255; val g = (v shr 8) and 255; val b = v and 255
            val q = if (plate.isEmpty()) 1f else clamp01((plate.minOf { far(it, v) } - 16f) / 70f); bright[i] = max(r, max(g, b)) * 0.55f + (r + g + b) / 3f * 0.45f; lum[i] = q * al; if (q * al > 0.9f) tops += bright[i] }
        // Hardly anything stands out from its plate (a photo, one plain colour): then the whole icon, by its brightness.
        if (tops.size < s * s / 60) { tops.clear(); for (i in p.indices) { lum[i] = (p[i] ushr 24) / 255f; if (lum[i] > 0.9f) { val v = p[i]; val r = (v shr 16) and 255; val g = (v shr 8) and 255; val b = v and 255; bright[i] = max(r, max(g, b)) * 0.55f + (r + g + b) / 3f * 0.45f; tops += bright[i] } } }
        tops.sort(); val hi = (tops.getOrNull(tops.size * 9 / 10) ?: 255f).coerceAtLeast(40f)
        for (i in p.indices) lum[i] *= 0.22f + 0.78f * Math.pow(min(1f, bright[i] / hi).toDouble(), 1.4).toFloat()
    }
    // Cool white, and every icon the same size: what is really there fills the picture.
    var x0 = s; var x1 = -1; var y0 = s; var y1 = -1
    for (i in p.indices) { val v = (lum[i] * 255f).toInt().coerceIn(0, 255); p[i] = (v shl 24) or 0xCCE6FF; if (v > 30) { val x = i % s; val y = i / s; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y } }
    if (x1 <= x0 || y1 <= y0) { one.recycle(); return null }
    one.setPixels(p, 0, s, 0, 0, s, s)
    val size = 200; val k = 176f / max(x1 - x0 + 1, y1 - y0 + 1); val w = (x1 - x0 + 1) * k; val h = (y1 - y0 + 1) * k
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(one, android.graphics.Rect(x0, y0, x1 + 1, y1 + 1), android.graphics.RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    one.recycle(); return out
}

/** A page with nothing in it: one quiet line in the mist. */
@Composable
internal fun EmotionEmpty(s: String) {
    val ctx = LocalContext.current; val look = LocalLook.current; val beat = rememberBeat(look.motion != Motion.None); val l = remember(s) { lineOf(ctx, s, 31f, GREY, 800f) }
    val come = rememberCome(look, true)
    EmotionShot(remember(l) { listOf(l.pic) }) { LightShot(if (look.motion != Motion.None) beat.floatValue else 20f, 0f, 0f, LIGHT_OPEN, false, null, 0f, 0f, false, LightBoard.NONE, 0f, null, 0f, 0f, listOf(LightWord(l.pic, 480f, 360f, 1f)), come = come.value) }
}

@Composable
internal fun EmotionApps(u: Units) {
    if (!Apps.ready) return
    val apps = Apps.list; if (apps.isEmpty()) { EmotionEmpty("No apps"); return }
    val ctx = LocalContext.current; val look = LocalLook.current; val n = apps.size
    val g = rememberGlider(n, n, Nav.app.coerceIn(0, n - 1), n > 1, look, 0.2f); val t = g.target.intValue
    val pages = remember(apps) { HashMap<Int, AppLines>() }
    fun page(i: Int) = pages.getOrPut(i) { appLines(ctx, apps[i]) }
    val soon = remember(pages, t) { listOf(0, 1, -1, 2, -2).map { g.wrap(t + it) }.distinct().flatMap { i -> page(i).let { listOf(it.icon, it.name.pic, it.what) } } + arrow }
    val title = remember { lineOf(ctx, "Apps", 31f, YELLOW, WORDS_W) }
    val moving = look.motion != Motion.None; val beat = rememberBeat(moving); val come = rememberCome(look, true)

    // Opening: the icon comes at you, then the app. Back again: the page comes out of the dark.
    var backs by remember { mutableIntStateOf(0) }; val fly = remember { Animatable(0f) }; val going = AppFly.app
    LaunchedEffect(going) {
        val a = going ?: return@LaunchedEffect
        if (look.full) fly.animateTo(1f, tween(real(460), easing = LinearEasing))
        val why = Apps.launch(ctx, a); if (why == null) kotlinx.coroutines.delay(900) else Nav.message = why
        come.snapTo(if (look.full) 0f else 1f); fly.snapTo(0f); backs++; AppFly.app = null
    }
    LaunchedEffect(backs) { if (backs > 0) come.animateTo(1f, tween(real(550), easing = LinearEasing)) }
    DisposableEffect(Unit) { onDispose { AppFly.app = null } }

    EmotionShot(soon) {
        val p = g.at(); val r = p.roundToInt(); val q = abs(p - r); val f = fly.value.let { it * it }; val a = 1f - clamp01(f * 1.6f); val x = page(g.wrap(r)); val nr = near(p - r) * a
        val b = floor(p + 1e-4f).toInt(); val wide = blend(page(g.wrap(b)).name.wide, page(g.wrap(b + 1)).name.wide, ease(clamp01(p - b)))
        val words = ArrayList<LightWord>(6); words += LightWord(title.pic, WORDS_X, 278f, a); words += LightWord(x.what, WORDS_X, 330f, nr)
        slideNames(words, p - b, wide, a, n > 1, beat.floatValue, look) { page(g.wrap(b + it)).name.pic }
        LightShot(if (moving) beat.floatValue else 20f, Way.step("apps", p), 0f, LIGHT_OPEN, false, null, 0f, 0f, false, LightBoard.NONE, min(1f, abs(g.pace) * 0.2f) + f, null, a, ringPlace(wide), words,
            come = come.value, icon = x.icon, iconW = 86f * (1f + f * 2.6f) * blend(1f, 0.72f, clamp01(q * 2f)), iconA = 0.95f * step01(0.5f, 0.16f, q) * (1f - f * f))
    }
    Box(Modifier.fillMaxSize().glide(g, u, 230f, { Nav.app = it },
        tap = { x, _ -> if (abs(x - WORDS_X) < 230f || x < 330f) AppFly.open(apps[g.wrap(g.target.intValue)]) else Nav.app = g.wrap(g.target.intValue + 1) },
        hold = { _, _ -> (ctx as? Activity)?.let { Apps.menu(it, apps[g.wrap(g.target.intValue)]) } }))
}
