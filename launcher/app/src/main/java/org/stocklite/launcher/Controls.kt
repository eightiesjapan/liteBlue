package org.stocklite.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Settings > Controls (only with the liteBlue patch: it sets these buttons): the original pad of every system, seen from above,
 * with lines to the buttons that do the same here. Our own drawings. Everything comes from assets/pads.txt, made by
 * tools/pads/pads.py; the buttons in it must match the remap files in config/retroarch-config/remaps.
 */
object Pads {
    /** One line of a drawing: P body, I thin inner line, B button, S sign on a button, T letter. [name] = which button of the handheld (Hotkeys). */
    internal class Part(val kind: Char, val path: Path?, val x: Float = 0f, val y: Float = 0f, val size: Float = 0f, val text: String = "", val name: String = "")
    /** One button: [side] l / r = its chip ends at [x], b = chip in the middle of [x], n = only a grey line of text, h = a heading around [x], c = place for a name. */
    internal class Label(val side: Char, val x: Float, val y: Float, val key: String, val what: String, val line: List<Offset>) {
        val length = line.zipWithNext { a, b -> hypot(b.x - a.x, b.y - a.y) }.sum()
    }
    internal class Page(val art: List<Part>, val labels: List<Label>)

    private var pages: Map<String, Page>? = null
    var at by mutableIntStateOf(0)
    internal var dir = 1

    private fun load(ctx: Context): Map<String, Page> = pages ?: run {
        val arts = HashMap<String, MutableList<Part>>(); val out = HashMap<String, Page>()
        var parts: MutableList<Part>? = null; var labels: MutableList<Label>? = null; var name = ""
        fun floats(s: String) = s.split(' ').filter { it.isNotEmpty() }.map { it.toFloat() }
        ctx.assets.open("pads.txt").bufferedReader().useLines { all ->
            for (l in all) when {
                l.isEmpty() || l[0] == '#' -> {}
                l[0] == '@' -> { name = ""; parts = ArrayList<Part>().also { arts[l.substring(1)] = it } }
                l[0] == '=' -> { val (ids, art) = l.substring(1).split('|'); labels = ArrayList(); for (id in ids.split(',')) out[id] = Page(arts.getValue(art), labels!!) }
                labels != null -> { val f = l.split('|'); labels!! += Label(f[0][0], f[1].toFloat(), f[2].toFloat(), f[3], f[4], floats(f[5]).chunked(2) { Offset(it[0], it[1]) }) }
                l[0] == 'N' -> name = l.substring(1).trim()
                l[0] == 'T' -> { val f = l.split(' ', limit = 5); parts!! += Part('T', null, f[1].toFloat(), f[2].toFloat(), f[3].toFloat(), f[4], name) }
                else -> parts!! += Part(l[0], PathParser().parsePathString(l.substring(2)).toPath(), name = name)
            }
        }
        out.also { pages = it }
    }

    /** PS2: a real pad's layout once the installer has set it in ARMSX2, else ARMSX2's own. */
    internal fun page(ctx: Context, id: String): Page? = load(ctx).let { it[if (id == "ps2" && Launch.global(ctx, "liteblue_ps2pad") != "1") "ps2std" else id] }

    internal fun systems(ctx: Context) = Library.every().map { it.def }.filter { load(ctx).containsKey(it.id) }

    /** Starts with the system the user was on. */
    fun open(ctx: Context) { val now = Nav.current()?.def?.id; at = systems(ctx).indexOfFirst { it.id == now }.coerceAtLeast(0) }

    fun turn(ctx: Context, way: Int) { val n = systems(ctx).size; if (n > 0) { dir = way; at = Math.floorMod(at + way, n) } }

    private var last = 0L
    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        val way = when (code) { KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L2 -> -1; KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R2 -> 1; else -> 0 }
        if (way == 0) return code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
        val now = SystemClock.uptimeMillis()
        if (repeat > 0 && now - last < 300) return true
        last = now; turn(ctx, way)
        return true
    }
}

private val LEAD = Color(0xFF3D90FF)
internal val PAD_OUT = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Composable
internal fun ControlsPage(u: Units) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val list = remember(Library.systems) { Pads.systems(ctx) }
    Box(Modifier.fillMaxSize().background(Color(DEEP_BLUE))
        .pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved < -u.px(60f)) Pads.turn(ctx, 1) else if (moved > u.px(60f)) Pads.turn(ctx, -1) }) { c, dx -> c.consume(); moved += dx }
        }
        .pointerInput(Unit) { detectTapGestures { o -> val x = o.x / u.pxPerUnit; if (o.y / u.pxPerUnit in 50f..160f) { if (x in 250f..352f) Pads.turn(ctx, -1) else if (x in 608f..710f) Pads.turn(ctx, 1) } } }) {
        list.getOrNull(Pads.at)?.let { now ->
            AnimatedContent(now, Modifier.fillMaxSize(), label = "pad", contentKey = { it.id }, transitionSpec = {
                val d = Pads.dir
                when (look.motion) {
                    Motion.None -> EnterTransition.None togetherWith ExitTransition.None
                    Motion.Fade -> fadeIn(tween(260)) togetherWith fadeOut(tween(160))
                    Motion.Full -> (slideInHorizontally(tween(520, easing = PAD_OUT)) { d * it / 9 } + fadeIn(tween(240, 40))) togetherWith (slideOutHorizontally(tween(260)) { -d * it / 9 } + fadeOut(tween(150)))
                }
            }) { d -> PadView(u, d, look.full) }
        }
        // The arrows stay where they are.
        Canvas(Modifier.fillMaxSize()) {
            for (s in intArrayOf(-1, 1)) { val x = u.px(480f + s * 166f); val y = u.px(102f); val a = u.px(10f)
                drawLine(C.text2, Offset(x, y - a), Offset(x + s * a, y), u.px(3f), StrokeCap.Round); drawLine(C.text2, Offset(x + s * a, y), Offset(x, y + a), u.px(3f), StrokeCap.Round) }
        }
        Heading(u, 60f, 26f, "Controls")
    }
}

@Composable
private fun PadView(u: Units, d: SystemDef, moving: Boolean) {
    val ctx = LocalContext.current
    val page = remember(d.id) { Pads.page(ctx, d.id) } ?: return
    val k = u.pxPerUnit
    val logoFile = remember(d.id, Pics.version, Themes.sega) { Pics.find(File(ctx.getExternalFilesDir(null), "art/logos"), d.id) }
    val logo by rememberMade("padlogo|$k|${d.id}|${logoFile?.path}") { read ->
        val b = Bitmap.createBitmap((300 * k).roundToInt(), (110 * k).roundToInt(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); c.scale(k, k)
        val src = logoFile?.let { read(it, (560 * k).toInt(), (220 * k).toInt()) }
        if (src == null || !drawLogo(c, src, 150f, 55f, 19000f, 272f, 96f, k, 4f)) c.drawText(d.short, 150f, 68f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; typeface = selawik(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER; textSize = 40f })
        b
    }
    // Another emulator chosen for this system (X on it): its own buttons.
    val other = remember(d.id) { Cores.current(d).takeIf { it != Cores.standard(d) }?.let { "Played in ${Cores.name(it)}: its buttons can be different." } }
    val bold = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); typeface = selawik(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER } }
    val semi = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); typeface = selawik(ctx, R.font.selawik_semibold); textSize = 23f } }
    val grey = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB2BDCC.toInt(); typeface = selawik(ctx, R.font.selawik_regular); textAlign = Paint.Align.CENTER; textSize = 20f } }
    // The lines grow out of the buttons, then the chips come in.
    val p = remember { Animatable(if (moving) 0f else 1f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(560, 90, LinearEasing)) }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
            logo?.let { drawImage(it, topLeft = Offset(size.width / 2 - it.width / 2f, u.px(102f) - it.height / 2f)) }
            scale(k, Offset.Zero) { art(page.art, bold) }
        }
        Canvas(Modifier.fillMaxSize()) { val t = PAD_OUT.transform((p.value / 0.75f).coerceIn(0f, 1f)); scale(k, Offset.Zero) { for (l in page.labels) lead(l, t) } }
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = ease(((p.value - 0.25f) / 0.6f).coerceIn(0f, 1f)) }) { scale(k, Offset.Zero) {
            for (l in page.labels) chip(l, bold, semi, grey)
            if (other != null) drawContext.canvas.nativeCanvas.drawText(other, SCREEN_W / 2, 688f, grey)
        } }
    }
}

/** [lit] = the buttons in use, filled with this colour. */
internal fun DrawScope.art(parts: List<Pads.Part>, bold: Paint, lit: Color? = null) {
    for (a in parts) {
        if (a.path == null) { bold.textSize = a.size; drawContext.canvas.nativeCanvas.drawText(a.text, a.x, a.y + a.size * .35f, bold); continue }
        val (fill, line, seen) = when (a.kind) { 'P' -> Triple(.08f, 2.8f, 1f); 'B' -> Triple(.14f, 2.2f, 1f); 'S' -> Triple(0f, 2.2f, 1f); else -> Triple(0f, 1.5f, .5f) }
        if (fill > 0f) drawPath(a.path, lit ?: Color.White, alpha = if (lit != null) 1f else fill)
        drawPath(a.path, C.text, alpha = seen, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

internal fun DrawScope.lead(l: Pads.Label, part: Float) {
    if (l.line.isEmpty() || part <= 0f) return
    var left = l.length * part
    val path = Path().apply {
        moveTo(l.line[0].x, l.line[0].y)
        for (i in 1 until l.line.size) { val a = l.line[i - 1]; val b = l.line[i]; val n = hypot(b.x - a.x, b.y - a.y); if (n <= 0f) continue
            val s = (left / n).coerceAtMost(1f); lineTo(a.x + (b.x - a.x) * s, a.y + (b.y - a.y) * s); left -= n; if (left <= 0f) break }
    }
    drawPath(path, LEAD, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawCircle(LEAD, 4.5f * (part * 3f).coerceAtMost(1f), l.line[0])
}

internal fun DrawScope.chip(l: Pads.Label, bold: Paint, semi: Paint, grey: Paint, what: String = l.what, more: String = "") {
    val c = drawContext.canvas.nativeCanvas
    if (l.side == 'n') { c.drawText(l.what, SCREEN_W / 2, l.y + 7f, grey); return }
    if (l.side == 'h') { bold.textSize = 24f; c.drawText(l.what, l.x, l.y + 8f, bold); return }
    val one = l.key.length == 1
    val w = if (one) 40f else maxOf(48f, l.key.length * 13f + 22f); val h = if (one) 40f else 34f        // the same sizes as in pads.py
    val x = when (l.side) { 'r' -> l.x; 'l' -> l.x - w; else -> l.x - w / 2 }
    drawRoundRect(C.blue, Offset(x, l.y - h / 2), Size(w, h), CornerRadius(if (one) 20f else 9f))
    bold.textSize = if (one) 23f else 19f
    c.drawText(l.key, x + w / 2, l.y + if (one) 8f else 7f, bold)
    if (what.isEmpty()) return
    val under = l.side == 'l' && l.key.length > 2 || l.side == 'r' && l.key.length > 7
    semi.textAlign = if (l.side == 'l') Paint.Align.RIGHT else Paint.Align.LEFT
    val tx = when { under && l.side == 'l' -> l.x; under -> x; l.side == 'l' -> x - 12f; else -> x + w + 12f }; val ty = l.y + if (under) 43f else 8f
    c.drawText(what, tx, ty, semi)
    if (more.isNotEmpty()) { grey.textAlign = semi.textAlign; grey.textSize = 17f; c.drawText(more, tx, ty + 23f, grey); grey.textAlign = Paint.Align.CENTER; grey.textSize = 20f }
}
