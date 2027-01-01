package org.stocklite.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the stick lights do. The names are the ones on Anbernic's own page: the helper looks for them there. */
data class LightSet(val on: Boolean = true, val bright: String = "Mid", val effect: String = "Cycle", val speed: String = "Normal",
                    val c1: Int = 0x00BCD4, val c2: Int = 0xBC00D4)

/**
 * Settings > Screen and lights. Screen brightness is ours to set. The stick lights belong to Anbernic's Control app, so the
 * liteBlue Helper sets them on its page when asked (A). Without the helper there is only the screen.
 */
object ScreenLights {
    enum class Row { Screen, On, Bright, Effect, Color1, Color2, Speed, Set }

    val BRIGHT = listOf("Low", "Mid", "High")
    val SPEEDS = listOf("Slow", "Normal", "Fast")
    /** name on Anbernic's page, what it does, the names of the colours of your own it takes, and whether it has a speed */
    class Effect(val name: String, val line: String, val names: List<String> = emptyList(), val speed: Boolean = false, val only: Int? = null) { val colours get() = names.size }
    val EFFECTS = listOf(
        Effect("Cycle", "Anbernic's default", speed = true),
        Effect("liteBlue", "Always blue, also charging", only = 0x0000FF),      // = Steady in this one colour
        Effect("Breathe", "Fades between two colours", listOf("First colour", "Second colour"), true),
        Effect("Rainbow", "All colours", speed = true),
        Effect("Chase", "Runs around the sticks", listOf("Moving colour", "Background")),
        Effect("Game", "Reacts to the game"))
    val COLOURS = listOf("Blue" to 0x006EFF, "Cyan" to 0x00BCD4, "Green" to 0x00FF40, "Yellow" to 0xFFC800, "Orange" to 0xFF5000,
        "Red" to 0xFF0000, "Pink" to 0xFF0078, "Purple" to 0xBC00D4, "White" to 0xFFFFFF)

    var row by mutableStateOf(Row.Screen)
    var percent by mutableIntStateOf(100)
    var allowed by mutableStateOf(true)          // may change Android's settings (screen brightness)
    var helper by mutableStateOf(false)          // the helper is there and running
    var busy by mutableStateOf(false)
    var why by mutableStateOf<String?>(null)
    var want by mutableStateOf(LightSet())       // on this page
    var real by mutableStateOf(LightSet())       // last set
    /** The colour being mixed (1 or 2), its own page; 0 = none. */
    var mixing by mutableIntStateOf(0)
    var channel by mutableIntStateOf(0)

    val effect get() = EFFECTS.firstOrNull { it.name == want.effect } ?: EFFECTS[0]
    val rows: List<Row> get() = buildList {
        add(Row.Screen)
        if (!helper) return@buildList
        add(Row.On)
        if (want.on) {
            add(Row.Bright); add(Row.Effect)
            if (effect.colours > 0) add(Row.Color1)
            if (effect.colours > 1) add(Row.Color2)
            if (effect.speed) add(Row.Speed)
        }
        add(Row.Set)
    }
    /** liteBlue set by an older version: the charging colours are still on, so it can be set once more. */
    private var syncDue by mutableStateOf(false)
    /** The lights are in Emotion's blue now, not in what this page shows: it can be set right away. */
    private var lent by mutableStateOf(false)
    val changed get() = lent || shown(want) != shown(real) || (syncDue && want.on && want.effect == "liteBlue")
    /** Only what counts for this effect: a colour nobody sees is not a change. */
    private fun shown(s: LightSet): List<Any> {
        val e = EFFECTS.firstOrNull { it.name == s.effect }; val n = e?.colours ?: 0
        return if (!s.on) listOf(false) else listOf(true, s.bright, s.effect, if (n > 0) s.c1 else 0, if (n > 1) s.c2 else 0, if (e?.speed == true) s.speed else "")
    }

    // ---- screen ------------------------------------------------------------------------------------

    /** 0-100% <-> Android's 0-255: finer at the dark end; 0% is still readable. The helper (side button + volume) uses the same. */
    private fun toPercent(v: Int) = (sqrt((v - 5).coerceAtLeast(0) / 250.0) * 100).roundToInt().coerceIn(0, 100)
    private fun toValue(p: Int) = (5 + 250 * p * p / 10000.0).roundToInt()

    fun look(ctx: Context) {
        allowed = Settings.System.canWrite(ctx)
        percent = toPercent(Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 255))
    }

    fun screen(ctx: Context, p: Int) {
        if (!allowed) return
        percent = p.coerceIn(0, 100)
        try {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, toValue(percent))
        } catch (e: Exception) { allowed = false }
    }

    private fun askAllowed(ctx: Context) = try {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) { Nav.message = "Could not open Android's page" }

    // ---- lights ------------------------------------------------------------------------------------

    private val uri = Uri.parse("content://org.stocklite.helper.lights")
    private fun ask(ctx: Context, what: String, extras: Bundle? = null): Bundle? =
        try { ctx.contentResolver.call(uri, what, null, extras) } catch (e: Exception) { null }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lights", Context.MODE_PRIVATE)

    fun open(ctx: Context) {
        row = Row.Screen; mixing = 0; why = null
        look(ctx)
        val p = prefs(ctx); val d = LightSet()
        real = LightSet(p.getBoolean("on", d.on), p.getString("bright", null) ?: d.bright, (p.getString("effect", null) ?: d.effect).let { e -> EFFECTS.firstOrNull { it.name.equals(e, true) }?.name ?: e },
            p.getString("speed", null) ?: d.speed, p.getInt("c1", d.c1), p.getInt("c2", d.c2))
        lent = p.getString("emotion", null)?.startsWith("shown") == true; want = real; syncDue = real.on && real.effect == "liteBlue" && !p.getBoolean("syncOff", false)
        helper = ask(ctx, "state")?.getBoolean("ready") == true
    }

    fun set(ctx: Context) {
        if (busy) return
        val w = want
        val b = Bundle().apply {
            putBoolean("on", w.on); putString("bright", w.bright); putString("effect", if (effect.only != null) "Steady" else w.effect)
            val n = effect.colours
            (effect.only ?: w.c1.takeIf { n > 0 })?.let { putInt("c1", it) }
            if (n > 1) putInt("c2", w.c2)
            if (effect.speed) putString("speed", w.speed)
            // liteBlue always stays blue: Anbernic's own colours for charging and low battery are switched off with it, and
            // switched on again with another pattern (only if it was liteBlue that switched them off).
            if (w.on && effect.only != null) putBoolean("sync", false) else if (w.on && prefs(ctx).getBoolean("syncOff", false)) putBoolean("sync", true)
        }
        if (ask(ctx, "set", b)?.getBoolean("started") == true) { busy = true; why = null } else why = "The helper did not answer"
    }

    /** For the installer: the lights in our blue, remembered like a choice made on this page. */
    suspend fun liteBlue(ctx: Context) {
        if (busy) return
        open(ctx); want = LightSet(effect = "liteBlue"); set(ctx); wait(ctx)
    }

    /** While the helper works: waits for its answer. */
    suspend fun wait(ctx: Context) {
        val end = SystemClock.uptimeMillis() + 60_000
        while (busy) {
            delay(200)
            val s = withContext(Dispatchers.IO) { ask(ctx, "state") }
            if (s?.getBoolean("busy") == true && SystemClock.uptimeMillis() < end) continue
            if (s?.getBoolean("ok") == true) {
                real = want; syncDue = false; lent = false
                prefs(ctx).edit().remove("emotion").apply { if (real.on) putBoolean("syncOff", real.effect == "liteBlue") }.putBoolean("on", real.on).putString("bright", real.bright).putString("effect", real.effect)
                    .putString("speed", real.speed).putInt("c1", real.c1).putInt("c2", real.c2).apply()
            } else why = "That didn't work. Press A to try again"
            busy = false
        }
    }

    // ---- buttons -----------------------------------------------------------------------------------

    private var last = 0L
    /** Held: sliders run quickly, choices one by one. */
    private fun ok(repeat: Int, gap: Long): Boolean {
        val now = SystemClock.uptimeMillis()
        if (repeat > 0 && now - last < gap) return false
        last = now; return true
    }

    private fun isA(c: Int) = c == KeyEvent.KEYCODE_BUTTON_A || c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER

    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        val way = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else 0
        val list = rows
        val i = list.indexOf(row).coerceAtLeast(0); row = list[i]
        when {
            busy -> {}
            mixing > 0 -> when {
                code == KeyEvent.KEYCODE_DPAD_UP -> if (ok(repeat, 200)) channel = Math.floorMod(channel - 1, 3)
                code == KeyEvent.KEYCODE_DPAD_DOWN -> if (ok(repeat, 200)) channel = Math.floorMod(channel + 1, 3)
                way != 0 -> if (ok(repeat, 45)) mix(channel, part(channel) + way * (if (repeat > 6) 8 else 5))
                isA(code) -> if (repeat == 0) mixing = 0
                else -> return false
            }
            code == KeyEvent.KEYCODE_DPAD_UP -> if (ok(repeat, 200) && (i > 0 || repeat == 0)) row = list[Math.floorMod(i - 1, list.size)]
            code == KeyEvent.KEYCODE_DPAD_DOWN -> if (ok(repeat, 200) && (i < list.size - 1 || repeat == 0)) row = list[(i + 1) % list.size]
            way != 0 -> if (ok(repeat, if (row == Row.Screen) 60 else 250)) turn(ctx, row, way)
            isA(code) -> if (repeat == 0) press(ctx, row)
            else -> return false
        }
        return true
    }

    /** B on this page: leaves the colour mixer first. True = used. */
    fun back(): Boolean { if (busy) return true; if (mixing > 0) { mixing = 0; return true }; return false }

    fun press(ctx: Context, r: Row) {
        when (r) {
            Row.Screen -> if (!allowed) askAllowed(ctx)
            Row.On -> want = want.copy(on = !want.on)
            Row.Color1 -> { mixing = 1; channel = 0 }
            Row.Color2 -> { mixing = 2; channel = 0 }
            else -> set(ctx)
        }
    }

    fun turn(ctx: Context, r: Row, way: Int) {
        fun <T> next(l: List<T>, now: T) = l[(l.indexOf(now) + way).coerceIn(0, l.size - 1)]
        fun colour(c: Int): Int { val k = COLOURS.indexOfFirst { it.second == c }; return COLOURS[if (k < 0) (if (way > 0) 0 else COLOURS.size - 1) else Math.floorMod(k + way, COLOURS.size)].second }
        why = null
        when (r) {
            Row.Screen -> screen(ctx, (percent / 5.0).roundToInt() * 5 + way * 5)
            Row.On -> want = want.copy(on = way > 0)
            Row.Bright -> want = want.copy(bright = next(BRIGHT, want.bright))
            Row.Effect -> want = want.copy(effect = EFFECTS[Math.floorMod(EFFECTS.indexOf(effect) + way, EFFECTS.size)].name)
            Row.Color1 -> want = want.copy(c1 = colour(want.c1))
            Row.Color2 -> want = want.copy(c2 = colour(want.c2))
            Row.Speed -> want = want.copy(speed = next(SPEEDS, want.speed))
            Row.Set -> {}
        }
    }

    val mixed get() = if (mixing == 2) want.c2 else want.c1
    fun part(ch: Int) = mixed shr (16 - 8 * ch) and 255
    fun mix(ch: Int, v: Int) {
        val s = 16 - 8 * ch; val c = mixed and (255 shl s).inv() or (v.coerceIn(0, 255) shl s)
        want = if (mixing == 2) want.copy(c2 = c) else want.copy(c1 = c)
    }
    fun colourName(c: Int) = COLOURS.firstOrNull { it.second == c }?.first ?: "Your own"
}

/** Top left, on the line and in the style of the clock and battery opposite. */
@Composable
private fun Title(u: Units, t: String) = Heading(u, 60f, 26f, t)

private fun rgb(c: Int) = Color(0xFF000000.toInt() or c)

/** A thick bar, filled up to [part]; a finger can drag or tap it. */
@Composable
private fun Bar(u: Units, x: Float, y: Float, w: Float, part: Float, color: Color, onPart: (Float) -> Unit) {
    val s = RoundedCornerShape(u.dp(12f)); val h = 24f
    Box(Modifier.offset(x = u.dp(x), y = u.dp(y - 14f)).size(u.dp(w), u.dp(h + 28f))
        .pointerInput(Unit) { detectTapGestures { onPart((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> ch.consume(); onPart((ch.position.x / size.width).coerceIn(0f, 1f)) } }) {
        Box(Modifier.offset(y = u.dp(14f)).size(u.dp(w), u.dp(h)).clip(s).background(C.divider)) {
            Box(Modifier.size(u.dp((w * part).coerceAtLeast(h)), u.dp(h)).clip(s).background(color))
        }
    }
}

@Composable
internal fun Line(u: Units, y: Float, h: Float, on: Boolean, lit: Boolean = false, greyed: Boolean = false, onTap: () -> Unit, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val s = RoundedCornerShape(u.dp(16f))
    Box(Modifier.offset(x = u.dp(60f), y = u.dp(y)).size(u.dp(840f), u.dp(h)).graphicsLayer { alpha = if (greyed) 0.45f else 1f }.clip(s)
        .background(if (lit) C.blue else if (on) C.focus else C.panel)
        .then(if (on) Modifier.border(u.dp(4f), if (lit) C.text else C.blue, s) else Modifier)
        .clickable { onTap() }) { content() }
}

@Composable
internal fun ScreenLightsPage(u: Units) {
    val ctx = LocalContext.current
    val p = ScreenLights
    LaunchedEffect(p.busy) { if (p.busy) p.wait(ctx) }
    // The side button + volume changes it too, and Android's own page can allow it: keep looking while this page is open.
    LaunchedEffect(Unit) { while (true) { p.look(ctx); delay(700) } }
    if (p.mixing > 0) { Mixer(u); return }
    val rows = p.rows
    Title(u, "Screen and lights")
    val gap = 8f; val h = if (rows.size > 7) 60f else 72f
    rows.forEachIndexed { i, r ->
        val on = p.row == r; val y = 84f + i * (h + gap); val mid = h / 2
        val tap = { p.row = r; if (r == ScreenLights.Row.Screen || r == ScreenLights.Row.On || r == ScreenLights.Row.Color1 || r == ScreenLights.Row.Color2 || r == ScreenLights.Row.Set) p.press(ctx, r) }      // pattern, brightness, speed: their arrows
        if (r == ScreenLights.Row.Set) {
            val live = p.changed || p.why != null
            Line(u, y, h, on, lit = live || p.busy, greyed = !live && !p.busy, onTap = tap) {
                BasicText(if (p.busy) "Setting the lights…" else p.why ?: if (live) "Set the lights" else "The lights are set",
                    Modifier.align(Alignment.Center), style = style(u, 28f, FontWeight.Bold))
                if (live && !p.busy) BasicText("A", Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)), style = style(u, 26f, FontWeight.Bold))
            }
        } else Line(u, y, h, on, onTap = tap) {
            val name = when (r) {
                ScreenLights.Row.Screen -> "Screen"; ScreenLights.Row.On -> "Stick lights"; ScreenLights.Row.Bright -> "Light brightness"
                ScreenLights.Row.Effect -> "Pattern"; ScreenLights.Row.Color1 -> p.effect.names.getOrNull(0) ?: ""
                ScreenLights.Row.Color2 -> p.effect.names.getOrNull(1) ?: ""; else -> "Speed"
            }
            BasicText(name, Modifier.align(Alignment.CenterStart).offset(x = u.dp(28f)), style = style(u, 28f, FontWeight.Bold))
            @Composable fun value(t: String) = BasicText(t, Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)), style = style(u, 28f, FontWeight.Bold), maxLines = 1)
            when (r) {
                ScreenLights.Row.Screen -> if (p.allowed) {
                    Bar(u, 290f, mid - 12f, 420f, p.percent / 100f, C.blue) { p.row = r; p.screen(ctx, (it * 100).roundToInt()) }
                    value("${p.percent}%")
                } else value("A   Allow in Android first")
                ScreenLights.Row.Bright -> {
                    val at = p.BRIGHT.indexOf(p.want.bright)
                    p.BRIGHT.forEachIndexed { k, b ->
                        Box(Modifier.offset(x = u.dp(290f + k * 143f), y = u.dp(mid - 12f)).size(u.dp(134f), u.dp(24f)).clip(RoundedCornerShape(u.dp(12f)))
                            .background(if (k <= at) C.blue else C.divider).clickable { p.row = r; p.want = p.want.copy(bright = b) })
                    }
                    value(p.want.bright)
                }
                ScreenLights.Row.On -> Pick(u, if (p.want.on) "On" else "Off", null, on) { p.row = r; p.turn(ctx, r, it) }
                ScreenLights.Row.Effect -> Pick(u, p.effect.name, p.effect.line, on) { p.row = r; p.turn(ctx, r, it) }
                ScreenLights.Row.Speed -> Pick(u, p.want.speed, null, on) { p.row = r; p.turn(ctx, r, it) }
                else -> {
                    val c = if (r == ScreenLights.Row.Color2) p.want.c2 else p.want.c1
                    p.COLOURS.forEachIndexed { k, (_, v) ->
                        val sel = v == c; val d = if (sel) 44f else 30f
                        Box(Modifier.offset(x = u.dp(306f + k * 45f - d / 2), y = u.dp(mid - d / 2)).size(u.dp(d)).clip(RoundedCornerShape(50)).background(rgb(v))
                            .then(if (sel) Modifier.border(u.dp(4f), C.text, RoundedCornerShape(50)) else Modifier)
                            .clickable { p.row = r; p.want = if (r == ScreenLights.Row.Color2) p.want.copy(c2 = v) else p.want.copy(c1 = v) })
                    }
                    if (on) BasicText("A  Mix", Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)), style = style(u, 24f, FontWeight.Bold))
                    else if (p.colourName(c) == "Your own") Box(Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)).size(u.dp(92f), u.dp(36f)).clip(RoundedCornerShape(u.dp(10f))).background(rgb(c)))
                    else value(p.colourName(c))
                }
            }
        }
    }
    if (rows.size < 7) BasicText(if (p.helper) "Tip: hold the side button and press volume up or down to change the screen brightness anywhere, also in a game."
        else "Left and right change it. The stick lights are in Anbernic's Control Center.",
        Modifier.offset(x = u.dp(64f), y = u.dp(84f + rows.size * (h + gap) + 6f)).width(u.dp(640f)), style = style(u, 21f, color = C.text2).copy(lineHeight = u.sp(27f)))
}

/** ‹ value › : left / right change it, a tap on an arrow too. */
@Composable
internal fun Pick(u: Units, text: String, line: String?, on: Boolean, turn: (Int) -> Unit) {
    val col = if (on) C.text else C.text2
    Box(Modifier.offset(x = u.dp(290f)).width(u.dp(520f)).fillMaxHeight()) {
        BasicText("‹", Modifier.align(Alignment.CenterStart).offset(y = u.dp(-5f)).clickable { turn(-1) }.width(u.dp(44f)), style = style(u, 44f, FontWeight.Bold, col))
        BasicText(text, Modifier.align(Alignment.CenterStart).offset(x = u.dp(50f)), style = style(u, 28f, FontWeight.Bold))
        if (line != null) BasicText(line, Modifier.align(Alignment.CenterStart).offset(x = u.dp(186f)), style = style(u, 22f, color = C.text2), maxLines = 1)
        BasicText("›", Modifier.align(Alignment.CenterEnd).offset(y = u.dp(-5f)).clickable { turn(1) }.width(u.dp(30f)), style = style(u, 44f, FontWeight.Bold, col))
    }
}

/** A colour of your own: red, green and blue as three big bars. */
@Composable
private fun Mixer(u: Units) {
    val p = ScreenLights
    Title(u, "Mix your colour")
    Box(Modifier.offset(x = u.dp(60f), y = u.dp(92f)).size(u.dp(840f), u.dp(190f)).clip(RoundedCornerShape(u.dp(20f))).background(rgb(p.mixed)))
    listOf("Red" to Color(0xFFFF3B3B), "Green" to Color(0xFF22D05A), "Blue" to C.blue).forEachIndexed { k, (name, col) ->
        Line(u, 306f + k * 96f, 82f, p.channel == k, onTap = { p.channel = k }) {
            BasicText(name, Modifier.align(Alignment.CenterStart).offset(x = u.dp(28f)), style = style(u, 28f, FontWeight.Bold))
            Bar(u, 160f, 29f, 550f, p.part(k) / 255f, col) { p.channel = k; p.mix(k, (it * 255).roundToInt()) }
            BasicText("${p.part(k)}", Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)), style = style(u, 28f, FontWeight.Bold))
        }
    }
    BasicText("A  Done", Modifier.offset(x = u.dp(64f), y = u.dp(612f)).clickable { p.mixing = 0 }, style = style(u, 26f, FontWeight.Bold))
}