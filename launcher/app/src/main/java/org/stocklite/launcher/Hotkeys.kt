package org.stocklite.launcher

import android.content.Context
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext

/**
 * Settings > Hotkeys (only with the liteBlue patch): the handheld itself, seen through, with the buttons of the hotkey layout in
 * blue. Left / right shows another layout (RetroSet.LAYOUTS), A chooses it. Drawings and places: tools/pads/pads.py, pages "!RG406V" ...
 */
object Hotkeys {
    internal class Hint(val what: String, val more: String = "")

    /** The handheld we run on; anything else looks like the RG406V. */
    internal val device: String get() = listOf("RG477V", "RG476H").firstOrNull { it in Build.MODEL.uppercase().replace(" ", "") || Dev.on("show-$it") } ?: "RG406V"

    private val NAMES = mapOf("96" to "A", "97" to "B", "99" to "X", "100" to "Y", "102" to "L1", "103" to "R1", "104" to "L2", "105" to "R2")
    /** Button name in pads.txt -> what it does in layout [i]. */
    internal fun hints(i: Int): Map<String, Hint> = LinkedHashMap<String, Hint>().apply {
        val l = RetroSet.LAYOUTS[i]
        put("L3", Hint("Hold this", "press the stick in"))
        NAMES[l.save]?.let { put(it, Hint("Quick save")) }
        NAMES[l.load]?.let { put(it, Hint("Quick load")) }
        NAMES[l.ff]?.let { put(it, Hint("Fast-forward", "while you hold it")) }
        NAMES[l.shot]?.let { put(it, Hint("Screenshot")) }
        if (l.slots) put("D-PAD", Hint("Save slot", "left / right"))
        put("HOME", Hint("Menu")); put("HOME x2", Hint("Close game"))
    }

    /** The layout on the screen; RetroSet.keys is the chosen one. */
    var at by mutableIntStateOf(0)
    fun open(ctx: Context) { RetroSet.open(ctx); at = RetroSet.keys }
    fun turn(way: Int) { at = Math.floorMod(at + way, RetroSet.LAYOUTS.size) }
    fun select(ctx: Context) { if (at != RetroSet.keys) RetroSet.chooseKeys(ctx, at) }

    private var last = 0L
    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        val way = when (code) { KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L2 -> -1; KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R2 -> 1; else -> 0 }
        if (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) { if (repeat == 0) select(ctx); return true }
        if (way == 0) return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
        val now = SystemClock.uptimeMillis()
        if (repeat > 0 && now - last < 400) return true
        last = now; turn(way)
        return true
    }
}

@Composable
internal fun HotkeysPage(u: Units) {
    val ctx = LocalContext.current
    val look = LocalLook.current
    val page = remember { Pads.page(ctx, "!" + Hotkeys.device) } ?: return
    val nameY = page.labels.firstOrNull { it.side == 'c' }?.y ?: 200f
    val bold = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); typeface = selawik(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER } }
    val semi = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); typeface = selawik(ctx, R.font.selawik_semibold); textSize = 23f } }
    val grey = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB2BDCC.toInt(); typeface = selawik(ctx, R.font.selawik_regular); textAlign = Paint.Align.CENTER; textSize = 20f } }
    Box(Modifier.fillMaxSize().background(Color(DEEP_BLUE))
        .pointerInput(Unit) {
            var moved = 0f
            detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved < -u.px(60f)) Hotkeys.turn(1) else if (moved > u.px(60f)) Hotkeys.turn(-1) }) { c, dx -> c.consume(); moved += dx }
        }
        .pointerInput(Unit) { detectTapGestures { o -> val x = o.x / u.pxPerUnit; if (o.y / u.pxPerUnit > 640f && x < 262f) Hotkeys.select(ctx) else if (o.y / u.pxPerUnit in nameY - 45f..nameY + 45f) { if (x in 310f..400f) Hotkeys.turn(-1) else if (x in 560f..650f) Hotkeys.turn(1) } } }) {
        // The handheld and everything that stays.
        Canvas(Modifier.fillMaxSize().graphicsLayer { }) { scale(u.pxPerUnit, Offset.Zero) {
            art(page.art, bold)
            for (s in intArrayOf(-1, 1)) { val x = 480f + s * 122f; val y = nameY - 1f; val a = 10f
                drawLine(C.text2, Offset(x, y - a), Offset(x + s * a, y), 3f, StrokeCap.Round); drawLine(C.text2, Offset(x + s * a, y), Offset(x, y + a), 3f, StrokeCap.Round) }
            grey.textAlign = Paint.Align.CENTER; grey.textSize = 20f
            drawContext.canvas.nativeCanvas.drawText("Hold L3, then press", 480f, nameY + 44f, grey)
        } }
        AnimatedContent(Hotkeys.at, Modifier.fillMaxSize(), label = "layout", transitionSpec = {
            (if (look.motion == Motion.None) EnterTransition.None togetherWith ExitTransition.None else EnterTransition.None togetherWith fadeOut(tween(140)))
        }) { i ->
            val hints = remember(i) { Hotkeys.hints(i) }
            val used = remember(i) { page.art.filter { it.name.isNotEmpty() && it.name in hints } }
            val p = remember { Animatable(if (look.motion == Motion.None) 1f else 0f) }
            LaunchedEffect(Unit) { p.animateTo(1f, tween(520, 60, LinearEasing)) }
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = ease((p.value / 0.4f).coerceIn(0f, 1f)) }) { scale(u.pxPerUnit, Offset.Zero) {
                    art(used, bold, C.blue)
                    bold.textSize = 30f
                    drawContext.canvas.nativeCanvas.drawText(RetroSet.LAYOUTS[i].name, 480f, nameY + 10f, bold)
                    for (k in RetroSet.LAYOUTS.indices) drawCircle(if (k == i) C.text else C.text2.copy(alpha = .4f), 3.5f, Offset(480f + (k - (RetroSet.LAYOUTS.size - 1) / 2f) * 16f, nameY - 32f))
                } }
                Canvas(Modifier.fillMaxSize()) { val t = PAD_OUT.transform((p.value / 0.75f).coerceIn(0f, 1f)); scale(u.pxPerUnit, Offset.Zero) { for (l in page.labels) if (l.key in hints) lead(l, t) } }
                Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = ease(((p.value - 0.25f) / 0.6f).coerceIn(0f, 1f)) }) { scale(u.pxPerUnit, Offset.Zero) {
                    for (l in page.labels) hints[l.key]?.let { chip(l, bold, semi, grey, it.what, it.more) }
                } }
            }
        }
        // Bottom left: A chooses the layout on the screen.
        val chosen = Hotkeys.at == RetroSet.keys
        Canvas(Modifier.fillMaxSize()) { scale(u.pxPerUnit, Offset.Zero) {
            val m = Offset(80f, 673f)
            if (chosen) { drawLine(C.text, Offset(m.x - 9f, m.y), Offset(m.x - 2f, m.y + 7f), 3.5f, StrokeCap.Round); drawLine(C.text, Offset(m.x - 2f, m.y + 7f), Offset(m.x + 11f, m.y - 8f), 3.5f, StrokeCap.Round) }
            else { drawCircle(C.blue, 20f, m); bold.textSize = 23f; drawContext.canvas.nativeCanvas.drawText("A", m.x, m.y + 8f, bold) }
            semi.textAlign = Paint.Align.LEFT; semi.textSize = 20f
            drawContext.canvas.nativeCanvas.drawText(if (chosen) "Selected" else "Select this set", 110f, m.y + 7f, semi)
            semi.textSize = 23f
        } }
        Heading(u, 60f, 26f, "Hotkeys")
    }
}