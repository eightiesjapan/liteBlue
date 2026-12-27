package org.stocklite.launcher

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The moving position of a row (3D Boxes, Tiles), by buttons or by finger. [loop] = it has no end.
 * One loop follows the target every frame, softly (a damped spring that keeps its speed when the target moves on). An animation
 * restarted at every step of a held button dropped a frame each time and looked choppy.
 */
internal class Glider(val n: Int, val loop: Boolean, val still: Boolean, private val smooth: Float, start: Int, /** Time machine: far moves fly the whole way, fast. */ private val far: Boolean = false) {
    private class Trip(val from: Float, val to: Float) { var t = 0f; val long = (0.55f + 0.05f * abs(to - from)).coerceAtMost(1.9f) }
    private var trip: Trip? = null
    /** On such a flight: only what is ready is shown, nothing is read for the stops on the way. */
    val racing = mutableStateOf(false)
    val target = mutableIntStateOf(start)
    val dir = mutableIntStateOf(1)
    private val pos = mutableFloatStateOf(start.toFloat())
    private val drag = mutableFloatStateOf(0f)
    private val held = mutableStateOf(false)
    private var speed = 0f
    val dragging get() = held.value
    /** How fast it moves right now (steps a second). */
    val pace get() = speed
    val at: () -> Float = { (pos.floatValue + drag.floatValue).let { if (still) it.roundToInt().toFloat() else it } }
    fun real(i: Int) = loop || i in 0 until n
    fun wrap(i: Int) = Math.floorMod(i, n)

    /** The focus is now on [v]: the short way round. A far jump (a letter) only shows its last step. */
    fun follow(v: Int) {
        val now = wrap(target.intValue)
        if (now == v) return
        var by = v - now
        if (loop) { if (by > n / 2) by -= n; if (by < -(n - 1) / 2) by += n }
        dir.intValue = if (by > 0) 1 else -1
        target.intValue += by
        trip = null; racing.value = false
        if (far && !still && smooth > 0f && abs(by) > 1 && !dragging) { trip = Trip(pos.floatValue, target.intValue.toFloat()); racing.value = true; return }
        if (abs(by) > 3 && !dragging) { pos.floatValue = (target.intValue - dir.intValue).toFloat(); speed = 0f }
    }

    suspend fun run() {
        while (true) {
            snapshotFlow { target.intValue.toFloat() != pos.floatValue && !held.value }.first { it }
            var last = 0L
            while (!held.value) {
                val now = withFrameNanos { it }
                val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f); last = now
                val t = target.intValue.toFloat(); val x = pos.floatValue
                if (still || smooth <= 0f) { pos.floatValue = t; speed = 0f; break }
                val tr = trip
                if (tr != null) {
                    tr.t += dt; val s = (tr.t / tr.long).coerceAtMost(1f); val way = tr.to - tr.from
                    pos.floatValue = tr.from + way * s * s * s * (s * (s * 6f - 15f) + 10f); speed = way * 30f * s * s * (1f - s) * (1f - s) / tr.long
                    if (s > 0.5f && abs(tr.to - pos.floatValue) < 0.42f) racing.value = false
                    if (s >= 1f) { pos.floatValue = t; speed = 0f; trip = null; racing.value = false; break }
                    continue
                }
                // Critically damped follow (like Unity's SmoothDamp): keeps its speed when the target moves on.
                val w = 2f / smooth; val k = w * dt; val e = 1f / (1f + k + 0.48f * k * k + 0.235f * k * k * k)
                val change = x - t; val tmp = (speed + w * change) * dt
                speed = (speed - w * tmp) * e
                var next = t + (change + tmp) * e
                if ((t - x > 0f) == (next > t)) { next = t; speed = 0f }
                if (abs(next - t) < 0.0005f && abs(speed) < 0.01f) { pos.floatValue = t; speed = 0f; break }
                pos.floatValue = next
            }
        }
    }

    fun grab() { held.value = true; speed = 0f; trip = null; racing.value = false }
    /** [by] = systems or games. Past the end of a short row it only gives a little. */
    fun pull(by: Float, go: (Int) -> Unit) {
        if (by != 0f) dir.intValue = if (by > 0f) 1 else -1
        val x = pos.floatValue + drag.floatValue + by
        drag.floatValue += if (!loop && (x < 0f || x > n - 1f)) by * 0.3f else by
        aim((pos.floatValue + drag.floatValue).roundToInt(), go)
    }
    private fun aim(a0: Int, go: (Int) -> Unit) { val a = if (loop) a0 else a0.coerceIn(0, n - 1); target.intValue = a; go(wrap(a)) }
    fun release(fling: Float, go: (Int) -> Unit) {
        pos.floatValue += drag.floatValue; drag.floatValue = 0f
        speed = 0f; held.value = false
        aim((pos.floatValue + fling).roundToInt(), go)
    }
}

/** [smooth] = about how long a move takes to settle (seconds). */
@Composable
internal fun rememberGlider(key: Any, n: Int, v: Int, loop: Boolean, look: Look, smooth: Float, far: Boolean = false): Glider {
    val s = when (look.motion) { Motion.None -> 0f; Motion.Fade -> 0.11f; Motion.Full -> smooth }
    val g = remember(key, n, loop, look.motion) { Glider(n, loop, look.motion == Motion.None, s, v, far && look.full) }
    g.follow(v)
    LaunchedEffect(g) { g.run() }
    return g
}

/**
 * Fingers on a row: swipe = move, tap and hold = [tap] / [hold] with the place in design units.
 * [canTurn]: a drag that starts where it says yes turns the thing there instead ([turn]: by how much, null = let go).
 */
internal fun Modifier.glide(g: Glider, u: Units, step: Float, go: (Int) -> Unit, tap: (Float, Float) -> Unit, hold: (Float, Float) -> Unit,
                            canTurn: (Float, Float) -> Boolean = { _, _ -> false }, turn: (Float?) -> Unit = {}, vertical: Boolean = false): Modifier = this
    .pointerInput(g) {
        val vt = VelocityTracker(); val px = u.px(step); var turning = false
        if (vertical) { detectVerticalDragGestures(onDragStart = { vt.resetTracking(); g.grab() }, onVerticalDrag = { c, dy -> vt.addPosition(c.uptimeMillis, c.position); g.pull(-dy / px, go) },
            onDragEnd = { g.release(-vt.calculateVelocity().y / px * 0.14f, go) }, onDragCancel = { g.release(0f, go) }); return@pointerInput }
        detectHorizontalDragGestures(
            onDragStart = { o -> turning = canTurn(o.x / u.pxPerUnit, o.y / u.pxPerUnit); if (!turning) { vt.resetTracking(); g.grab() } },
            onHorizontalDrag = { c, dx -> if (turning) turn(dx / u.pxPerUnit) else { vt.addPosition(c.uptimeMillis, c.position); g.pull(-dx / px, go) } },
            onDragEnd = { if (turning) turn(null) else g.release(-vt.calculateVelocity().x / px * 0.14f, go) },
            onDragCancel = { if (turning) turn(null) else g.release(0f, go) },
        )
    }
    .pointerInput(g) { detectTapGestures(onLongPress = { o -> hold(o.x / u.pxPerUnit, o.y / u.pxPerUnit) }) { o -> tap(o.x / u.pxPerUnit, o.y / u.pxPerUnit) } }
