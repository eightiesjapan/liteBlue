package org.stocklite.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * The most important spot of a system picture the user chose (0..1 of the saved picture): every theme that shows only a
 * part of it keeps this spot in view. Saved in art/mine/<id>.spot; <id>.full is the whole picture, to move it again later.
 */
internal class PicSpot(val x: Float, val y: Float, /** Chosen on the page below; older own pictures have none = the middle. */ val chosen: Boolean) {
    companion object {
        private val known = ConcurrentHashMap<String, PicSpot>()
        fun forget() = known.clear()
        /** null = not a picture of the user's. */
        fun of(file: File?): PicSpot? {
            if (file == null || "/mine/" !in file.path) return null
            return known.getOrPut(file.path) { read(File(file.parentFile, file.nameWithoutExtension + ".spot"))?.let { PicSpot(it[3], it[4], true) } ?: PicSpot(0.5f, 0.5f, false) }
        }
        /** Where it was put: x and y in the whole picture, zoom, then x and y in the saved part. */
        fun read(f: File): List<Float>? = runCatching { f.readText().trim().split(' ').map { it.toFloat() }.takeIf { l -> l.size == 5 && l.all { it.isFinite() } } }.getOrNull()
    }
}

/** Move and zoom a system picture once; the page shows at the same time what each theme makes of it. */
object Placer {
    var def by mutableStateOf<SystemDef?>(null); private set
    var theme by mutableStateOf(Theme.Tiles)
    private var px by mutableFloatStateOf(0.5f)
    private var py by mutableFloatStateOf(0.5f)
    private var zoom by mutableFloatStateOf(1f)
    /** The picture at the size of the preview, and small for the little ones. */
    internal var big: ImageBitmap? = null; private set
    internal var small: ImageBitmap? = null; private set
    private var full: Bitmap? = null
    private var file: File? = null
    private var busy = false
    /** Hardware shows the machines, not these pictures. */
    val themes = Theme.entries - Theme.Hardware - Theme.Emotion - Theme.Desk

    /** [spot] = x, y, zoom it starts with. */
    fun open(d: SystemDef, f: File, spot: List<Float>?) {
        if (busy) return
        busy = true
        Thread {
            val b = Art.decode(f, 2880)
            fun sized(w: Int) = if (b == null) null else if (b.width <= w) b.asImageBitmap() else Bitmap.createScaledBitmap(b, w, (b.height * w / b.width).coerceAtLeast(1), true).asImageBitmap()
            val l = sized(1600); val s = sized(420)
            Art.onMain {
                busy = false
                if (b == null) Nav.message = "frontBlue can't read that picture"
                else if (Picker.open || SysGallery.def != null) {
                    full = b; big = l; small = s; file = f
                    px = spot?.get(0)?.coerceIn(0f, 1f) ?: 0.5f; py = spot?.get(1)?.coerceIn(0f, 1f) ?: 0.5f; zoom = spot?.get(2)?.coerceIn(1f, MAX) ?: 1f
                    theme = Themes.theme.takeIf { it in themes } ?: Theme.Tiles
                    def = d
                    if (minOf(b.width * 3 / 4, b.height) < 720) Nav.message = "Small picture: it may look soft"
                }
            }
        }.start()
    }
    fun close() { def = null; big = null; small = null; full = null; file = null }

    /** The 4:3 part that is saved, in dots of the whole picture: its middle is the spot, as far as the picture goes. */
    internal fun cut(): Rect {
        val b = full ?: return Rect(0f, 0f, 4f, 3f)
        val w = minOf(b.width.toFloat(), b.height * 4 / 3f) / zoom; val h = w * 0.75f
        val x = (px * b.width - w / 2).coerceIn(0f, b.width - w); val y = (py * b.height - h / 2).coerceIn(0f, (b.height - h).coerceAtLeast(0f))
        return Rect(x, y, x + w, y + h)
    }
    internal val width get() = full?.width?.toFloat() ?: 4f
    internal val height get() = full?.height?.toFloat() ?: 3f
    internal val spot get() = Offset(px * width, py * height)

    /** How far the spot can go in the theme on show before nothing moves there any more (left and right end, top and bottom end). */
    private fun reach(): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>>? {
        val c = cut(); val v = View.of(theme).minByOrNull { it.w } ?: return null
        val hw = if (v.still) c.width / 2 else minOf(v.w / v.cut, 1f) * c.width / 2
        val hh = if (v.still) c.height / 2 else minOf(v.h / (v.cut * 0.75f), 1f) * c.height / 2
        fun r(half: Float, all: Float) = if (all - 2 * half < 1f) all / 2..all / 2 else half..all - half
        return r(hw, width) to r(hh, height)
    }
    internal val stuck: Boolean get() = reach()?.let { (x, y) -> x.start == x.endInclusive && y.start == y.endInclusive } ?: true

    /** By [dx], [dy] dots of the whole picture. A direction this theme shows completely stays as it is. */
    private fun move(dx: Float, dy: Float) {
        val (x, y) = reach() ?: return
        if (dx != 0f && x.start < x.endInclusive) px = ((px * width).coerceIn(x) + dx).coerceIn(x) / width
        if (dy != 0f && y.start < y.endInclusive) py = ((py * height).coerceIn(y) + dy).coerceIn(y) / height
    }
    private fun zoomBy(k: Float) { zoom = (zoom * k).coerceIn(1f, MAX) }
    /** A finger (or two) on the big preview: the picture follows it. [dots] = dots of the whole picture per dot of the screen. */
    internal fun finger(pan: Offset, by: Float, dots: Float) { if (by != 1f) zoomBy(by); move(-pan.x * dots, -pan.y * dots) }

    fun next(by: Int) { theme = themes[Math.floorMod(themes.indexOf(theme) + by, themes.size)] }

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val s = cut().width * 0.02f
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> move(-s, 0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(s, 0f)
            KeyEvent.KEYCODE_DPAD_UP -> move(0f, -s)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(0f, s)
            KeyEvent.KEYCODE_BUTTON_R1 -> zoomBy(1.04f)
            KeyEvent.KEYCODE_BUTTON_L1 -> zoomBy(1 / 1.04f)
            else -> if (repeat == 0) when (code) {
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_R2 -> next(1)
                KeyEvent.KEYCODE_BUTTON_L2 -> next(-1)
                KeyEvent.KEYCODE_BUTTON_Y -> ours(act)
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> save(act)
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE -> if (!busy) close()
            }
        }
    }

    internal fun ours(act: Activity) {
        val d = def ?: return
        if (busy) return
        if (Art.isOwn(SystemPic.dir(act), d.id)) SystemPic.askOurs(act, d, all = false)
        else { close(); SysGallery.close(); Picker.close(); Nav.message = "${d.name} keeps frontBlue's picture" }
    }

    internal fun save(act: Activity) {
        val b = full ?: return; val d = def ?: return; val f = file ?: return
        if (busy) return
        busy = true; Nav.message = "Saving…"
        val c = cut(); val fx = ((spot.x - c.left) / c.width).coerceIn(0f, 1f); val fy = ((spot.y - c.top) / c.height).coerceIn(0f, 1f)
        val line = "$px $py $zoom $fx $fy"
        Thread {
            val ok = runCatching {
                val x = c.left.toInt().coerceIn(0, b.width - 1); val y = c.top.toInt().coerceIn(0, b.height - 1)
                val cut = Bitmap.createBitmap(b, x, y, c.width.roundToInt().coerceIn(1, b.width - x), c.height.roundToInt().coerceIn(1, b.height - y))
                Art.saveSystem(SystemPic.dir(act), d.id, if (cut.width > 2160) Bitmap.createScaledBitmap(cut, 2160, 2160 * cut.height / cut.width, true) else cut, f, line)
            }.getOrDefault(false)
            Art.onMain {
                busy = false
                if (ok) { close(); Picker.close(); SysGallery.close() }
                Nav.message = if (ok) "${d.name}: saved for every theme" else "Could not save the picture"
            }
        }.start()
    }
    private const val MAX = 3f
}

/**
 * A window through which a theme shows a picture, on a 960 x 720 screen: its middle and size, and how wide the whole saved
 * picture is there. [still] = always the middle of the saved picture (Panorama turns around it).
 */
internal class View(val x: Float, val y: Float, val w: Float, val h: Float, val cut: Float, val still: Boolean = false) {
    val left get() = x - w / 2; val top get() = y - h / 2
    companion object {
        /** Real sizes for the themes that fill the screen; a case, a bubble and a card are drawn bigger to see them well. */
        fun of(t: Theme): List<View> = when (t) {
            Theme.LiteBlue -> listOf(View(480f, 360f, 960f, 720f, if (Themes.look(t).full) 960f * ART_OVERSCAN else 960f, still = true))
            Theme.Blades -> listOf(View(480f, 360f, 392f + 2 * LEAN, 720f, 1027.2f))
            Theme.Tiles -> listOf(View(320f, 300f, 520f, 360f, 520f), View(706f, 300f, 212f, 360f, 520f))
            Theme.Boxes -> listOf(View(480f, 330f, 252f * 1.7f, 330f * 1.7f, 440f * 1.7f))
            Theme.Bubbles -> listOf(View(480f, 340f, 540f, 540f, 720f))
            Theme.Portal -> listOf(View(480f, 320f, 504f, 504f, 813f))
            Theme.Time -> listOf(View(361f, 346f, 536f, 402f, 536f, still = true))
            else -> listOf(View(480f, 310f, 680f, 510f, 680f, still = true))
        }
    }
}

/** One theme's screen with the picture in it, [u] = the units it is drawn in (scaled down). */
@Composable
private fun Stage(u: Units, t: Theme, ghost: Boolean, pic: ImageBitmap, logo: ImageBitmap?, def: SystemDef, logoDir: File?) {
    Box(Modifier.fillMaxSize().background(when (t) { Theme.Blades -> Color(DEEP_BLUE); Theme.Bubbles -> Color(0xFF101A33); Theme.Boxes -> Color(0xFF0C1730); Theme.Portal -> Color(0xFF04060F); Theme.Time -> Color(0xFF061230); else -> C.canvas })) {
        Canvas(Modifier.fillMaxSize()) {
            scale(u.px(1f), Offset.Zero) { for (v in View.of(t)) show(t, v, pic, ghost) }
        }
        if (t == Theme.LiteBlue) { Box(Modifier.fillMaxSize().shadeAt(1f)); StillLogo(u, def, logoDir) }
        else if (logo != null) {
            val r = when (t) { Theme.Blades -> Rect(286f, 474f, 618f, 590f); Theme.Tiles -> Rect(346f, 412f, 566f, 464f); Theme.Bubbles -> Rect(330f, 630f, 630f, 696f); Theme.Boxes -> Rect(330f, 630f, 630f, 696f); Theme.Portal -> Rect(330f, 594f, 630f, 658f); Theme.Time -> Rect(44f, 609f, 334f, 672f); else -> Rect(330f, 596f, 630f, 676f) }
            Image(logo, null, Modifier.offset(u.dp(r.left), u.dp(r.top)).size(u.dp(r.width), u.dp(r.height)), contentScale = ContentScale.Fit)
        }
    }
}

private fun DrawScope.show(t: Theme, v: View, pic: ImageBitmap, ghost: Boolean) {
    val c = Placer.cut(); val spot = Placer.spot
    val k = v.cut / c.width                                 // screen units per dot of the whole picture
    // The same rule as in the themes: the spot in the middle of the window, as long as the saved part still fills it.
    fun mid(s: Float, from: Float, to: Float, half: Float) = if (v.still || 2 * half >= to - from) (from + to) / 2 else s.coerceIn(from + half, to - half)
    val mx = mid(spot.x, c.left, c.right, v.w / 2 / k); val my = mid(spot.y, c.top, c.bottom, v.h / 2 / k)
    val at = Offset(v.x - mx * k, v.y - my * k); val s = Placer.width * k / pic.width
    fun picture(a: Float) = scale(s, s, at) { drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(at.x.roundToInt(), at.y.roundToInt()), alpha = a, filterQuality = FilterQuality.Medium) }
    val box = Rect(v.left, v.top, v.left + v.w, v.top + v.h)
    val shape = Path().apply {
        when (t) {
            Theme.Blades -> { moveTo(box.left + 2 * LEAN, 0f); lineTo(box.right, 0f); lineTo(box.right - 2 * LEAN, SCREEN_H); lineTo(box.left, SCREEN_H); close() }
            Theme.Bubbles, Theme.Portal -> addOval(box)
            Theme.LiteBlue -> addRect(box)
            Theme.Boxes -> addRoundRect(RoundRect(box, CornerRadius(6f)))
            else -> addRoundRect(RoundRect(box, CornerRadius(if (t == Theme.Tiles) 13f else 26f)))
        }
    }
    // The rest of the picture, faint: what else there is to move into view.
    if (ghost && (t != Theme.Tiles || v.w > 300f)) picture(0.20f)
    clipPath(shape) {
        drawRect(Color(0xFF14171D), box.topLeft, box.size)
        picture(1f)
        when (t) {
            Theme.Blades -> drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xD9081A50), startY = 380f, endY = 720f), box.topLeft, box.size)
            Theme.Tiles -> drawRect(Brush.verticalGradient(0.52f to Color.Transparent, 1f to Color(0xD408090E), startY = box.top, endY = box.bottom), box.topLeft, box.size)
            Theme.Bubbles -> {
                drawRect(Brush.radialGradient(0.58f to Color.Transparent, 0.82f to Color(0x42060B1E), 1f to Color(0xA8060B1E), center = box.center, radius = v.w * 0.53f), box.topLeft, box.size)
                drawOval(Brush.verticalGradient(0f to Color(0x70F2F8FF), 1f to Color(0x05F2F8FF), startY = box.top + 12f, endY = v.y + 16f), Offset(v.x - v.w * 0.4f, box.top + 12f), androidx.compose.ui.geometry.Size(v.w * 0.8f, v.h * 0.5f))
            }
            else -> {}
        }
    }
    when (t) {
        Theme.Blades -> for (e in listOf(box.left + 2 * LEAN, box.right)) { drawLine(Color(0x55006EFF), Offset(e, 0f), Offset(e - 2 * LEAN, SCREEN_H), 14f); drawLine(Color(0xFF3D93FF), Offset(e, 0f), Offset(e - 2 * LEAN, SCREEN_H), 4f) }
        Theme.Tiles -> if (v.w > 300f) drawPath(shape, C.blue, style = Stroke(5f))
        Theme.Bubbles -> drawPath(shape, Color(0xB0D2E8FF), style = Stroke(3f))
        Theme.Portal -> { drawPath(shape, Color(0x553D93FF), style = Stroke(16f)); drawPath(shape, Color(0xE0CFE6FF), style = Stroke(4f)) }
        Theme.LiteBlue -> {}
        else -> drawPath(shape, Color(0x66C5D6EF), style = Stroke(2f))
    }
}

private const val STAGE_X = 40f
private const val STAGE_Y = 84f
private const val STAGE_W = 660f

@Composable
internal fun PlacerPage(u: Units) {
    val ctx = LocalContext.current; val act = ctx as Activity
    val d = Placer.def ?: return
    val big = Placer.big ?: return; val small = Placer.small ?: return
    val logoDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "logos") } }
    val logoFile = remember(d.id, Pics.version) { Pics.find(logoDir, d.id) }
    val logo by rememberPic(logoFile, u.px(300f).roundToInt(), u.px(116f).roundToInt())
    val now = Placer.theme
    Heading(u, STAGE_X, 26f, "${d.name} in ${now.label}")

    val stage = remember(u) { u.scaled(STAGE_W / SCREEN_W) }
    val round = RoundedCornerShape(u.dp(14f))
    Box(Modifier.offset(u.dp(STAGE_X), u.dp(STAGE_Y)).size(u.dp(STAGE_W), u.dp(STAGE_W * 0.75f)).clip(round).pointerInput(Unit) {
        detectTransformGestures { _, pan, by, _ -> Placer.finger(pan, by, Placer.cut().width / View.of(Placer.theme)[0].cut / stage.px(1f)) }
    }) {
        Stage(stage, now, true, big, logo, d, logoDir)
        Box(Modifier.fillMaxSize().border(u.dp(1f), C.divider, round))
    }

    // All themes at once: every move is seen in each of them.
    val step = 495f / Placer.themes.size; val h = step - 8f; val w = h / 0.75f
    val little = remember(u) { u.scaled(w / SCREEN_W) }; val shape = RoundedCornerShape(u.dp(8f))
    Placer.themes.forEachIndexed { i, t -> key(t) {
        val on = t == now
        Box(Modifier.offset(u.dp(716f), u.dp(STAGE_Y + i * step)).size(u.dp(204f), u.dp(h)).clip(shape).background(if (on) C.focus else C.panel)
            .then(if (on) Modifier.border(u.dp(2f), C.blue, shape) else Modifier).clickable(interactionSource = null, indication = null) { Placer.theme = t }) {
            Box(Modifier.offset(u.dp(3f), u.dp(3f)).size(u.dp(w - 6f), u.dp(h - 6f)).clip(RoundedCornerShape(u.dp(6f)))) { Stage(little, t, false, small, null, d, logoDir) }
            BasicText(t.label, Modifier.offset(u.dp(w + 10f), u.dp(h / 2 - 13f)).width(u.dp(204f - w - 14f)), style = style(u, 18f, if (on) FontWeight.Bold else FontWeight.Normal, if (on) C.text else C.text2), maxLines = 1)
        }
    } }

    BasicText(if (Placer.stuck) "Zoom in to move the picture in ${now.label}." else "Move the picture until the important part looks right. Every theme follows it.",
        Modifier.offset(u.dp(STAGE_X), u.dp(594f)).width(u.dp(880f)), style = style(u, 20f), maxLines = 1)
    @Composable fun hint(t: String, tap: () -> Unit) = BasicText(t, Modifier.clickable(interactionSource = null, indication = null) { tap() }, style = style(u, 19f, color = C.text2), maxLines = 1)
    Row(Modifier.offset(u.dp(STAGE_X), u.dp(630f)), horizontalArrangement = Arrangement.spacedBy(u.dp(34f))) {
        BasicText("D-pad or finger  Move", style = style(u, 19f, color = C.text2)); BasicText("L1 R1  Zoom", style = style(u, 19f, color = C.text2)); hint("X  Next theme") { Placer.next(1) }
    }
    Row(Modifier.offset(u.dp(STAGE_X), u.dp(664f)), horizontalArrangement = Arrangement.spacedBy(u.dp(34f))) {
        hint("A  Save") { Placer.save(act) }; hint("B  Back") { Placer.close() }; hint("Y  frontBlue's picture") { Placer.ours(act) }
    }
}
