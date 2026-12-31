package org.stocklite.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

// Three game lists in the style of the Blades theme (from the user's pick, build/theme-demo/blades-lists), for every theme but Panorama:
// Open blade (slanted pictures, the chosen one opens), Big cut (a big slanted picture, the names beside it), Steps (slanted steps, one opens).
// Like the theme: pictures and texts are painted once, one canvas moves them.

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** What all three lists get from CoverList. */
internal class ListOf(val games: List<Game>, val entryOf: (Int) -> SystemEntry, val f: Int, val touch: Boolean, /** Recent or Faves: games of many systems. */ val many: Boolean,
                      val files: (Int) -> GameFiles, val root: File?, val playing: Boolean, val sound: Boolean, val open: () -> Float) {
    /** All of them have their star already. */
    val faves get() = many && Nav.tab == Tab.Faves
    fun go(i: Int) { if (many) Nav.tabAt = i else Nav.game = i }
    fun play(ctx: Context) { if (open() > 0.9f) Nav.onKey(ctx, KeyEvent.KEYCODE_BUTTON_A, 0) }
    fun about() { Nav.scrollHeld = 0; Nav.details = true }
}

// ---------------------------------------------------------------- where a picture is interesting

/** Of painted pictures: where their interesting part ended up (units), known once they are painted. */
private val spots = ConcurrentHashMap<String, Float>()

/** The most detailed and colourful part of a picture (0..1, 0..1): what a narrow cut of it should show. */
internal fun subject(b: Bitmap): Pair<Float, Float> {
    val w = 64; val h = 36
    val s = Bitmap.createScaledBitmap(b, w, h, true).let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    val px = IntArray(w * h); s.getPixels(px, 0, w, 0, 0, w, h)
    fun lum(i: Int) = ((px[i] shr 16 and 255) * 3 + (px[i] shr 8 and 255) * 6 + (px[i] and 255)) / 10
    val cols = FloatArray(w); val rows = FloatArray(h)
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
        val i = y * w + x; val r = px[i] shr 16 and 255; val g = px[i] shr 8 and 255; val bl = px[i] and 255
        val e = abs(lum(i + 1) - lum(i - 1)) + abs(lum(i + w) - lum(i - w)) + 0.25f * (maxOf(r, g, bl) - minOf(r, g, bl))
        cols[x] += e; rows[y] += e
    }
    // The best stretch of [part] of the length; the middle counts a little more.
    fun best(a: FloatArray, part: Float): Float {
        val len = (a.size * part).roundToInt(); var top = -1f; var at = 0.5f
        for (i in 0..a.size - len) { var sum = 0f; for (j in 0 until len) sum += a[i + j] * (1f - 0.5f * abs(2f * j / (len - 1) - 1f)); val c = (i + len / 2f) / a.size; val v = sum * (1f - 0.5f * abs(c - 0.5f)); if (v > top) { top = v; at = c } }
        return at
    }
    return best(cols, 0.34f) to best(rows, 0.5f)
}

/** The game's picture (else its cover, darkened) filling [w] x [h] units, its interesting part as near to [cx] (and the middle, [cutY]) as it can be. Returns where that is. */
private fun art(c: android.graphics.Canvas, f: GameFiles, w: Float, h: Float, k: Float, cx: Float, cutY: Boolean, read: (File, Int, Int) -> Bitmap?): Float {
    val back = f.back?.let { read(it, (w * k).roundToInt(), (h * k).roundToInt()) }
    val b = back ?: f.cover?.let { read(it, (w * k).roundToInt(), (h * k).roundToInt()) }
    if (b == null) { c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, h * k, 0xFF17388A.toInt(), 0xFF0C2566.toInt(), Shader.TileMode.CLAMP) }); return cx }
    val s = maxOf(w * k / b.width, h * k / b.height); val pw = b.width * s; val ph = b.height * s
    val (fx, fy) = subject(b)
    val x = (cx * k - fx * pw).coerceIn(w * k - pw, 0f); val y = if (cutY) (h * k / 2 - fy * ph).coerceIn(h * k - ph, 0f) else (h * k - ph) / 2
    c.drawBitmap(b, null, RectF(x, y, x + pw, y + ph), Paint(Paint.FILTER_BITMAP_FLAG))
    if (back == null) c.drawColor(0x9E081A50.toInt())
    return (fx * pw + x) / k
}

// ---------------------------------------------------------------- covers, names and facts, painted once

private class Facts(val line: String, val stars: Int)
private fun factsOf(l: ListOf, i: Int): Facts {
    val e = l.entryOf(i); val info = infoOf(l.root, e, l.games[i])
    return Facts(facts(info, if (l.many) e.def.name else null), ((info?.rating ?: 0f) / 4f).roundToInt().coerceIn(0, 5))
}
private fun soft(p: TextPaint) = p.apply { setShadowLayer(8f, 0f, 3f, 0xD9000824.toInt()) }
private fun writing(ctx: Context, id: Int, size: Float, color: Int = android.graphics.Color.WHITE) = soft(TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = selawik(ctx, id); textSize = size; this.color = color })

/** A name in full: smaller first, then a second line; only an extremely long one ends in "…". */
private fun nameOf(ctx: Context, name: String, size: Float, room: Float, align: Layout.Alignment): StaticLayout {
    val p = writing(ctx, R.font.selawik_bold, size)
    while (p.textSize > size * 0.76f && p.measureText(name) > room) p.textSize -= 1f
    if (p.measureText(name) > room) p.textSize = size * 0.8f
    return StaticLayout.Builder.obtain(name, 0, name.length, p, room.toInt()).setAlignment(align).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
}

private fun stars(c: android.graphics.Canvas, n: Int, x: Float, y: Float, centred: Boolean) {
    if (n <= 0) return
    val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 19f }; val w = p.measureText("★"); val l = if (centred) x - w * 2.5f else x
    for (i in 0 until 5) { p.color = if (i < n) 0xFF3D93FF.toInt() else 0x59BECDEB; c.drawText("★", l + i * w, y, p) }
}

/** A facts line that fits: smaller first, then without its last facts (never cut in the middle). */
private fun whole(line: String, p: TextPaint, room: Float): String {
    val least = p.textSize * 0.82f; while (p.textSize > least && p.measureText(line) > room) p.textSize -= 0.5f
    var s = line; while (p.measureText(s) > room && s.contains("  •  ")) s = s.substringBeforeLast("  •  "); return s
}

/** The cover with a soft shadow, as big as fits in [maxW] x [maxH]; [x] = its left edge or (centred) middle. Returns its width. */
private fun cover(c: android.graphics.Canvas, b: Bitmap?, x: Float, cy: Float, maxW: Float, maxH: Float, centred: Boolean): Float {
    if (b == null) return 0f
    val s = minOf(maxW / b.width, maxH / b.height); val w = b.width * s; val h = b.height * s; val l = if (centred) x - w / 2 else x
    val to = RectF(l, cy - h / 2, l + w, cy + h / 2)
    c.drawRect(to.left + 3, to.top + 3, to.right - 3, to.bottom - 3, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000519.toInt(); setShadowLayer(16f, 0f, 9f, 0xC0000519.toInt()) })
    c.drawBitmap(b, null, to, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    c.drawRect(to, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x38FFFFFF })
    return w
}

/** A white logo in the middle of a box, with a soft shadow so it can be read on bright pictures. [k] = dots per unit of [c]. */
internal fun drawLogo(c: android.graphics.Canvas, src: Bitmap, cx: Float, cy: Float, area: Float, maxW: Float, maxH: Float, k: Float, shadow: Float): Boolean {
    val inner = inked(src) ?: return false
    val shape = inner.width().toFloat() / inner.height()
    var lw = minOf(maxW, sqrt(area * shape)); var lh = lw / shape
    if (lh > maxH) { lh = maxH; lw = lh * shape }
    // The logo at its own size first: its shadow is made from that.
    val b = Bitmap.createBitmap((lw * k).roundToInt().coerceAtLeast(1), (lh * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(b).drawBitmap(src, inner, RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    val x = cx - lw / 2; val y = cy - lh / 2
    for ((r, a) in listOf(shadow to 0.8f, shadow * 0.28f to 0.45f)) {
        val off = IntArray(2); val sh = b.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter((r * k).coerceAtLeast(0.5f), BlurMaskFilter.Blur.NORMAL) }, off)
        c.save(); c.scale(1 / k, 1 / k); c.drawBitmap(sh, x * k + off[0], (y + shadow * 0.36f) * k + off[1], Paint().apply { color = 0xFF000824.toInt(); alpha = (a * 255).toInt() }); c.restore()
    }
    c.drawBitmap(b, null, RectF(x, y, x + lw, y + lh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    return true
}

private fun sheet(w: Float, h: Float, k: Float, paint: (android.graphics.Canvas) -> Unit) =
    Bitmap.createBitmap((w * k).roundToInt(), (h * k).roundToInt(), Bitmap.Config.ARGB_8888).also { val c = android.graphics.Canvas(it); c.scale(k, k); paint(c) }

/** A gold star behind the name of a favourite (not in Faves, where all are). */
private fun faveStar(c: android.graphics.Canvas, x: Float, y: Float) {
    val p = android.graphics.Path(); for (i in 0 until 10) { val r = if (i % 2 == 0) 11f else 5f; val a = Math.toRadians(-90.0 + i * 36.0); val px = x + r * Math.cos(a).toFloat(); val py = y + r * Math.sin(a).toFloat(); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
    p.close(); c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC83D.toInt(); setShadowLayer(4f, 0f, 2f, 0xD9000824.toInt()) })
}

/** A text sheet of a game: painted again when its art, its texts or its star change. */
@Composable
private fun rememberSheet(u: Units, l: ListOf, i: Int, kind: String, logo: Boolean, paint: (Context, Float, Facts, Bitmap?, Bitmap?, Boolean) -> Bitmap): State<ImageBitmap?> {
    val ctx = LocalContext.current; val k = u.pxPerUnit / u.fine; val g = l.games[i]; val e = l.entryOf(i); val f = l.files(i); val fave = !l.faves && Library.isFave(g.path)
    val logoFile = if (!logo) null else remember(e.def.id, Pics.version) { Pics.find(ctx.getExternalFilesDir("art")?.let { File(it, "logos") }, e.def.id) }
    return rememberMade("$kind|$k|${g.path}|${g.name}|${f.cover?.path}|${l.many}|$logo|$fave|${Pics.version}") { read ->
        paint(ctx, k, factsOf(l, i), f.cover?.let { read(it, (270 * k).toInt(), (270 * k).toInt()) }, logoFile?.let { read(it, (500 * k).toInt(), (160 * k).toInt()) }, fave)
    }
}

// ---------------------------------------------------------------- Open blade

private val WIDE_BLADES = BladeKind(470f, 82f, 590f)
private const val SHEET_Y = 150f

@Composable
internal fun GameBlades(u: Units, l: ListOf) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size; val k = u.pxPerUnit / u.fine
    val g = rememberGlider(l.games, n, l.f, n > 9, look, 0.17f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue
    val all = HashMap<Int, Blade>()
    for (i in ((base - 4)..(base + 5)) + ((t - 1)..(t + 1))) if (i !in all && g.real(i)) key(i) { val at = g.wrap(i)
        val f = l.files(at); val id = "gblade|$k|${f.back?.path ?: f.cover?.path}|${Pics.version}"
        val pic = rememberMade(id) { read -> val b = Bitmap.createBitmap((WIDE_BLADES.picW * k).roundToInt(), (PIC_H * k).roundToInt(), Bitmap.Config.ARGB_8888)
            spots[id] = art(android.graphics.Canvas(b), f, WIDE_BLADES.picW, PIC_H, k, WIDE_BLADES.picW / 2, false, read); b }
        val label = if (abs(i - base) <= 2 || abs(i - t) <= 1) rememberSheet(u, l, at, "bladesheet", l.many) { c, kk, facts, cover, logo, fave -> bladeSheet(c, l.games[at].name, facts, cover, logo, fave, kk) } else null
        all[i] = remember(pic, label, id) { Blade(pic, label) { spots[id] ?: (WIDE_BLADES.picW / 2) } }
    }
    val now = rememberUpdatedState(all as Map<Int, Blade>)
    Box(Modifier.fillMaxSize().clipToBounds().background(Color(DEEP_BLUE)).then(if (!l.touch) Modifier else Modifier.glide(g, u, 170f, l::go,
        tap = { x, y -> bladeAt(x, y, g, WIDE_BLADES)?.let { if (it == g.target.intValue) l.play(ctx) else l.go(g.wrap(it)) } }, hold = { x, y -> if (bladeAt(x, y, g, WIDE_BLADES) == g.target.intValue) l.about() }))) {
        TwoSets(look, g, base) { at ->
            val painter = remember { BladePainter(WIDE_BLADES, true) }
            Canvas(Modifier.fillMaxSize()) {
                val p = at(); val c = drawContext.canvas.nativeCanvas; val open = l.open()
                c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                painter.blades(c, now.value, p, k, 1f - open)
                for (i in floor(p).toInt().let { it..it + 1 }) now.value[i]?.label?.value?.let { painter.label(c, it, i - p, ease(open.coerceIn(0f, 1f)), look.full, 200f, SHEET_Y, 560f, 500f) }
                c.restore()
            }
        }
        val clip = if (l.playing) l.files(g.wrap(t)).video else null
        if (clip != null) key(t) { FramedClip(u, clip, 200f + STRAIGHT, 372f, 372f, 272f, l.sound) { t - g.at() } }
    }
}

/** Logo, cover, video and texts stand straight under each other, on the middle of the open blade at the height of the facts line (user). */
private const val STRAIGHT = 249f

private fun bladeSheet(ctx: Context, name: String, facts: Facts, pic: Bitmap?, logo: Bitmap?, fave: Boolean, k: Float) = sheet(560f, 500f, k) { c ->
    c.save(); c.translate(280f, 455f - SHEET_Y); c.scale(1f, 0.70f)
    c.drawCircle(0f, 0f, 280f, Paint(Paint.DITHER_FLAG).apply { shader = RadialGradient(0f, 0f, 280f, intArrayOf(blue(.80f), blue(.56f), blue(0f)), floatArrayOf(0f, .52f, 1f), Shader.TileMode.CLAMP) }); c.restore()
    logo?.let { drawLogo(c, it, STRAIGHT, 196f - SHEET_Y, 6200f, 210f, 44f, k, 7f) }
    cover(c, pic, STRAIGHT, 372f - SHEET_Y, 340f, 270f, true)
    val t = nameOf(ctx, name, 36f, if (fave) 400f else 430f, Layout.Alignment.ALIGN_CENTER)
    val y = (if (pic == null) 440f else 520f) - SHEET_Y
    val x = STRAIGHT - t.width / 2f - if (fave) 14f else 0f
    c.save(); c.translate(x, y); t.draw(c); c.restore()
    if (fave) faveStar(c, x + t.getLineRight(t.lineCount - 1) + 22f, y + t.height - t.paint.textSize * 0.58f)
    val p = writing(ctx, R.font.selawik_semibold, 20f, 0xFFD5E0F5.toInt()).apply { textAlign = Paint.Align.CENTER }
    while (p.textSize > 15f && p.measureText(facts.line) > 425f) p.textSize -= 1f
    c.drawText(whole(facts.line, p, 425f), STRAIGHT, y + t.height + 24f, p); stars(c, facts.stars, STRAIGHT, y + t.height + 52f, true)
}

/** The video in a frame over the cover, there once its first picture is. [d] = how far its game is from the middle. */
@Composable
private fun FramedClip(u: Units, file: File, cx: Float, cy: Float, w: Float, h: Float, sound: Boolean, turn: Float = 0f, d: () -> Float) {
    var ready by remember { mutableStateOf(false) }
    val show by animateFloatAsState(if (ready) 1f else 0f, tween(220), label = "clip"); val shape = RoundedCornerShape(u.dp(3f))
    Box(Modifier.offset(u.dp(cx - w / 2), u.dp(cy - h / 2)).size(u.dp(w), u.dp(h)).graphicsLayer { rotationZ = turn; alpha = (1f - 6f * abs(d())).coerceIn(0f, 1f) * (0.02f + 0.98f * show) }.clip(shape).background(Color.Black)
        .border(u.dp(2f), Color(0xFF3D93FF), shape), contentAlignment = Alignment.Center) {
        Clip(u, file, w, h, { ready = true }, sound = sound)
    }
}

// ---------------------------------------------------------------- Big cut

private const val CUT = 590f
private const val CUT_W = CUT + LEAN + 2f
private const val ROW_H = 58f

private class CutPainter(ctx: Context) {
    private val slant = Matrix().apply { setSkew(-2 * LEAN / SCREEN_H, 0f); postTranslate(LEAN, 0f) }
    private val back = Matrix().also { slant.invert(it) }
    private val shaders = HashMap<ImageBitmap, BitmapShader>(); private val m = Matrix()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val edge = edgePaint(false)
    private val sheet = Paint(Paint.FILTER_BITMAP_FLAG); private val to = RectF()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG); private val path = android.graphics.Path()
    private val tint = 0x006EFF
    private val glow = Paint().apply { shader = LinearGradient(0f, 0f, 0f, 11f, tint, (0x46 shl 24) or tint, Shader.TileMode.CLAMP) }
    private val bold = writing(ctx, R.font.selawik_bold, 23f); private val plain = writing(ctx, R.font.selawik_regular, 21f)
    private class Fit(val text: String, val size: Float)
    private val fits = HashMap<String, Fit>()
    private fun fit(name: String, strong: Boolean): Fit = fits.getOrPut(if (strong) "b$name" else name) {
        val q = if (strong) bold else plain; val most = if (strong) 23f else 21f; val room = if (strong) 300f else 286f
        q.textSize = most; while (q.textSize > 16f && q.measureText(name) > room) q.textSize -= 0.5f
        Fit(TextUtils.ellipsize(name, q, room, TextUtils.TruncateAt.END).toString(), q.textSize)
    }

    fun picture(c: android.graphics.Canvas, b: ImageBitmap, k: Float, a: Float, open: Float) {
        if (shaders.size > 20) shaders.clear()
        val sh = shaders.getOrPut(b) { BitmapShader(b.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        c.save(); c.translate(-90f * (1f - open), 0f); c.concat(slant)
        m.setScale(1 / k, 1 / k); m.postConcat(back); sh.setLocalMatrix(m); p.shader = sh; p.alpha = (a * 255).roundToInt()
        c.drawRect(-LEAN - 4f, 0f, CUT, SCREEN_H, p); c.restore()
    }
    fun line(c: android.graphics.Canvas, open: Float) { c.save(); c.translate(-90f * (1f - open), 0f); c.concat(slant); c.translate(CUT, 0f); c.drawRect(-24f, 0f, 24f, SCREEN_H, edge); c.restore() }

    fun name(c: android.graphics.Canvas, name: String, d: Float, open: Float) {
        val y = SCREEN_H / 2 + d * ROW_H + d.coerceIn(-1f, 1f) * 10f; if (y < 84f || y > 640f) return
        val on = ease((1f - abs(d)).coerceIn(0f, 1f)); val x = CUT + LEAN - y / SCREEN_H * 2 * LEAN + 18f + 90f * (1f - open)
        val end = minOf((y - 84f) / 30f, (640f - y) / 30f).coerceIn(0f, 1f)
        if (on > 0.02f) {
            val e = LEAN * 28f / (SCREEN_H / 2)
            path.rewind(); path.moveTo(x + e, y - 28f); path.lineTo(SCREEN_W + 100f, y - 28f); path.lineTo(SCREEN_W + 100f, y + 28f); path.lineTo(x - e, y + 28f); path.close()
            // A soft light above and below the bar, then the bar: bright at the cut, fading to the right.
            glow.alpha = (on * 255).roundToInt()
            for (s in intArrayOf(1, -1)) { c.save(); c.translate(0f, y); c.scale(1f, s.toFloat()); c.translate(0f, -39f); c.drawRect(x, 0f, SCREEN_W + 100f, 11f, glow); c.restore() }
            bar.shader = barShader; m.setTranslate(x, 0f); barShader.setLocalMatrix(m); bar.alpha = (on * 255).roundToInt(); c.drawPath(path, bar)
        }
        val far = (1.2f - abs(d) / 5.6f).coerceIn(0.35f, 1f) * end
        if (on < 1f) fit(name, false).let { plain.textSize = it.size; plain.alpha = ((1f - on) * far * 235).roundToInt(); c.drawText(it.text, x + 16f + 8f * on, y + 8f, plain) }
        if (on > 0f) fit(name, true).let { bold.textSize = it.size; bold.alpha = (on * 255).roundToInt(); c.drawText(it.text, x + 16f + 8f * on, y + 8f, bold) }
    }
    private val barShader = LinearGradient(0f, 0f, 350f, 0f, (0xFF shl 24) or tint, (0x40 shl 24) or tint, Shader.TileMode.CLAMP)

    fun sheet(c: android.graphics.Canvas, b: ImageBitmap, d: Float, open: Float, slide: Boolean) {
        val a = ease((1f - abs(d) / 0.48f).coerceIn(0f, 1f)) * open; if (a <= 0f) return
        val x = 20f + if (slide) d * 80f else 0f; to.set(x, 440f, x + 530f, 690f); sheet.alpha = (a * 255).roundToInt(); c.drawBitmap(b.asAndroidBitmap(), null, to, sheet)
    }
}

@Composable
internal fun GameCut(u: Units, l: ListOf) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size; val k = u.pxPerUnit / u.fine
    val g = rememberGlider(l.games, n, l.f, n > 9, look, 0.17f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue; val deep = look.back == Back.Deep
    val pics = HashMap<Int, State<ImageBitmap?>>(); val sheets = HashMap<Int, State<ImageBitmap?>>()
    for (i in ((base - 1)..(base + 2)) + ((t - 1)..(t + 1))) if (i !in pics && g.real(i)) key(i) { val at = g.wrap(i); val f = l.files(at)
        pics[i] = rememberMade("cut|$k|$deep|${f.back?.path ?: f.cover?.path}") { read -> val b = Bitmap.createBitmap((CUT_W * k).roundToInt(), (SCREEN_H * k).roundToInt(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b)
            art(c, f, CUT_W, SCREEN_H, k, CUT / 2, false, read); shade(c, k, deep); b }
        sheets[i] = rememberSheet(u, l, at, "cutsheet", false) { c, kk, facts, cover, _, fave -> cutSheet(c, l.games[at].name, facts, cover, fave, kk) }
    }
    val p1 = rememberUpdatedState(pics as Map<Int, State<ImageBitmap?>>); val p2 = rememberUpdatedState(sheets as Map<Int, State<ImageBitmap?>>)
    val painter = remember { CutPainter(ctx) }
    val open: () -> Float = { ease(l.open().coerceIn(0f, 1f)) }
    fun rowAt(y: Float) = (g.at() + ((y - SCREEN_H / 2) / ROW_H)).roundToInt().takeIf(g::real)
    Box(Modifier.fillMaxSize().clipToBounds().then(if (!l.touch) Modifier else Modifier.glide(g, u, ROW_H, l::go, vertical = true,
        tap = { x, y -> if (x < CUT) l.play(ctx) else rowAt(y)?.let { if (it == g.target.intValue) l.play(ctx) else l.go(g.wrap(it)) } }, hold = { x, _ -> if (x < CUT) l.about() }))) {
        Canvas(Modifier.fillMaxSize()) {
            val p = g.at(); val f = floor(p).toInt(); val c = drawContext.canvas.nativeCanvas; val o = open()
            c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
            p1.value[f]?.value?.let { painter.picture(c, it, k, 1f, o) }
            if (p > f) p1.value[f + 1]?.value?.let { painter.picture(c, it, k, ease(p - f), o) }
            c.restore()
        }
        val clip = if (l.playing) l.files(g.wrap(t)).video else null
        if (clip != null) key(t) {
            var ready by remember { mutableStateOf(false) }
            val show by animateFloatAsState(if (ready) 1f else 0f, tween(260), label = "clip")
            val cut = remember { GenericShape { s, _ -> val q = 2 * LEAN / CUT_W * s.width; moveTo(0f, 0f); lineTo(s.width, 0f); lineTo(s.width - q, s.height); lineTo(0f, s.height); close() } }
            Box(Modifier.size(u.dp(CUT + LEAN), u.dp(SCREEN_H)).graphicsLayer { alpha = (1f - 6f * abs(t - g.at())).coerceIn(0f, 1f) * (0.02f + 0.98f * show) * open() }.clip(cut).background(Color.Black), contentAlignment = Alignment.Center) {
                Clip(u, clip, CUT + LEAN, SCREEN_H, { ready = true }, fill = true, sound = l.sound)
                val s = if (deep) Color(DEEP_BLUE) else C.canvas
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.46f to s.copy(alpha = 0f), 0.62f to s.copy(alpha = 0.3f), 0.81f to s.copy(alpha = 0.8f), 1f to s.copy(alpha = 0.96f))))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val p = g.at(); val f = floor(p).toInt(); val c = drawContext.canvas.nativeCanvas; val o = open()
            c.save(); c.scale(u.pxPerUnit, u.pxPerUnit); painter.line(c, o)
            val at = if (look.motion == Motion.Fade) p.roundToInt().toFloat() else p
            for (i in f - 5..f + 6) if (g.real(i)) painter.name(c, l.games[g.wrap(i)].name, i - at, o)
            for (i in f..f + 1) p2.value[i]?.value?.let { painter.sheet(c, it, i - p, o, look.full) }
            c.restore()
        }
    }
}

/** The dark lower part the cover and the name stand on. */
private fun shade(c: android.graphics.Canvas, k: Float, deep: Boolean) {
    val t = if (deep) DEEP_BLUE and 0xFFFFFF else 0x111419
    c.drawRect(0f, 330f * k, CUT_W * k, SCREEN_H * k, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, SCREEN_H * k, 0f, 330f * k, intArrayOf((0xF5 shl 24) or t, (0xCC shl 24) or t, (0x4D shl 24) or t, t), floatArrayOf(0f, .35f, .7f, 1f), Shader.TileMode.CLAMP) })
}

private fun cutSheet(ctx: Context, name: String, facts: Facts, pic: Bitmap?, fave: Boolean, k: Float) = sheet(530f, 250f, k) { c ->
    val cw = cover(c, pic, 24f, 122f, 214f, 192f, false); val x = if (cw > 0f) 24f + cw + 22f else 28f; val room = 516f - x
    val t = nameOf(ctx, name, 32f, room - if (fave) 26f else 0f, Layout.Alignment.ALIGN_NORMAL); val p = writing(ctx, R.font.selawik_semibold, 18f, 0xFFD5E0F5.toInt())
    val high = t.height + 30f + if (facts.stars > 0) 28f else 0f; var y = 122f - high / 2
    c.save(); c.translate(x, y); t.draw(c); c.restore()
    if (fave) faveStar(c, x + t.getLineRight(t.lineCount - 1) + 18f, y + t.height - t.paint.textSize * 0.58f)
    y += t.height + 24f; c.drawText(whole(facts.line, p, room), x, y, p); stars(c, facts.stars, x, y + 28f, false)
}

// ---------------------------------------------------------------- Steps

private const val STEP_OPEN = 262f
private const val STEP_SHUT = 74f
private const val STEP_MID = 352f
private const val STEP_PIC = 340f        // height of a step's picture: the open step and its slant
private const val RISE = 36f             // half of what a step rises from left to right

private class Step(val pic: State<ImageBitmap?>, val sheet: State<ImageBitmap?>?, /** The cover, standing straight, a little in 3D. */ val box: State<ImageBitmap?>?, val logo: State<ImageBitmap?>?, val name: String)

private class StepPainter(ctx: Context) {
    private val slant = Matrix().apply { setSkew(0f, -2 * RISE / SCREEN_W); postTranslate(0f, RISE) }
    private val back = Matrix().also { slant.invert(it) }
    private val shaders = HashMap<ImageBitmap, BitmapShader>(); private val m = Matrix(); private val to = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val sheet = Paint(Paint.FILTER_BITMAP_FLAG)
    private val edge = edgePaint(true); private val ends = Ends()
    private val text = writing(ctx, R.font.selawik_semibold, 24f); private val names = HashMap<String, String>()

    fun draw(c: android.graphics.Canvas, all: Map<Int, Step>, at: Float, k: Float, open: Float, many: Boolean) {
        if (all.isEmpty()) return
        val first = all.keys.min(); val last = all.keys.max(); val apart = (1f - open) * 420f
        c.save(); c.concat(slant)
        places(at, first, last, STEP_OPEN, STEP_SHUT, STEP_MID) { i, y0, h ->
            val s = all[i]; val d = i - at; val y = y0 + if (abs(d) < 0.5f) 0f else (if (d < 0) -apart else apart)
            if (s != null && y < SCREEN_H + RISE && y + h > -RISE) {
                val o = openness(d); val mid = y + h / 2; val pic = s.pic.value
                if (pic == null) { p.shader = null; p.color = 0xFF102A6B.toInt(); c.drawRect(0f, y, SCREEN_W, y + h, p) } else {
                    if (shaders.size > 40) shaders.clear()
                    val sh = shaders.getOrPut(pic) { BitmapShader(pic.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                    m.setScale(1 / k, 1 / k); m.postTranslate(0f, mid - STEP_PIC / 2); m.postConcat(back); sh.setLocalMatrix(m)
                    p.shader = sh; p.alpha = 255; p.colorFilter = if (o > 0.99f) null else DIM[((1 - o) * 32).roundToInt()]
                    c.drawRect(0f, y, SCREEN_W, y + h, p); p.colorFilter = null
                }
                val told = ((o - 0.55f) / 0.45f).coerceIn(0f, 1f)
                // Recent and Faves have their mark top left: no name under it.
                val top = if (many) ((mid - 70f) / 40f).coerceIn(0f, 1f) else 1f
                if (told < 1f) {
                    text.alpha = ((1f - told) * top * 255).roundToInt(); val t = names.getOrPut(s.name) { TextUtils.ellipsize(s.name, text, 600f, TextUtils.TruncateAt.END).toString() }; c.drawText(t, 56f, mid + 8f, text)
                    s.logo?.value?.let { val ly = mid + RISE - 2 * RISE * 825f / SCREEN_W      // not under the clock or the corner text
                        sheet.alpha = ((1f - told) * minOf((ly - 82f) / 30f, (636f - ly) / 30f).coerceIn(0f, 1f) * 235).roundToInt(); to.set(740f, mid - 22f, 910f, mid + 22f); c.drawBitmap(it.asAndroidBitmap(), null, to, sheet) }
                }
                if (told > 0f) {
                    sheet.alpha = (told * open * 255).roundToInt()
                    s.sheet?.value?.let { to.set(40f, mid - 118f, 700f, mid + 118f); c.drawBitmap(it.asAndroidBitmap(), null, to, sheet) }
                    s.box?.value?.let { val w = it.width / k; val cy = mid + RISE - 2 * RISE * (40f + w / 2) / SCREEN_W
                        c.save(); c.concat(back); to.set(40f, cy - 118f, 40f + w, cy + 118f); c.drawBitmap(it.asAndroidBitmap(), null, to, sheet); c.restore() }
                }
            }
        }
        places(at, first, last, STEP_OPEN, STEP_SHUT, STEP_MID) { i, y, h -> val o = openness(i - at)
            if (o > 0.02f && all[i] != null) { edge.alpha = (o * 255).roundToInt(); for (e in 0..1) { c.save(); c.translate(0f, y + e * h); c.drawRect(0f, -24f, SCREEN_W, 24f, edge); c.restore() } } }
        c.restore(); ends.draw(c)
    }
}

@Composable
internal fun GameSteps(u: Units, l: ListOf) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size; val k = u.pxPerUnit / u.fine
    val g = rememberGlider(l.games, n, l.f, n > 10, look, 0.17f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue; val all = HashMap<Int, Step>()
    for (i in ((base - 4)..(base + 5)) + ((t - 1)..(t + 1))) if (i !in all && g.real(i)) key(i) { val at = g.wrap(i); val f = l.files(at)
        val pic = rememberMade("step|$k|${f.back?.path ?: f.cover?.path}") { read -> val b = Bitmap.createBitmap((SCREEN_W * k).roundToInt(), (STEP_PIC * k).roundToInt(), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b)
            art(c, f, SCREEN_W, STEP_PIC, k, SCREEN_W * 0.62f, true, read)
            c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 760f * k, 0f, intArrayOf(blue(.93f), blue(.62f), blue(0f)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP) }); b }
        val sheet = if (abs(i - base) <= 2 || abs(i - t) <= 1) rememberSheet(u, l, at, "stepsheet", false) { c, kk, facts, cover, _, fave -> stepSheet(c, l.games[at].name, facts, cover, fave, kk) } else null
        val box = if (sheet == null) null else rememberMade("stepbox|$k|${f.cover?.path}|${Pics.version}") { read -> f.cover?.let { read(it, (270 * k).toInt(), (270 * k).toInt()) }?.let { stepBox(it, k) } }
        val logo = if (!l.many) null else { val e = l.entryOf(at); val file = remember(e.def.id, Pics.version) { Pics.find(ctx.getExternalFilesDir("art")?.let { File(it, "logos") }, e.def.id) }
            if (file == null) null else rememberMade("steplogo|$k|${file.path}") { read -> read(file, (400 * k).toInt(), (120 * k).toInt())?.let { src -> sheet(170f, 44f, k) { c -> drawLogo(c, src, 85f, 21f, 3300f, 150f, 32f, k, 4f) } } } }
        all[i] = remember(pic, sheet, box, logo, at) { Step(pic, sheet, box, logo, l.games[at].name) }
    }
    val now = rememberUpdatedState(all as Map<Int, Step>)
    fun stepAt(x: Float, y: Float): Int? { val q = y - RISE + 2 * RISE * x / SCREEN_W; var hit: Int? = null
        places(g.at(), t - 6, t + 6, STEP_OPEN, STEP_SHUT, STEP_MID) { i, a, h -> if (q in a..a + h) hit = i }; return hit?.takeIf(g::real) }
    Box(Modifier.fillMaxSize().clipToBounds().background(Color(DEEP_BLUE)).then(if (!l.touch) Modifier else Modifier.glide(g, u, 120f, l::go, vertical = true,
        tap = { x, y -> stepAt(x, y)?.let { if (it == g.target.intValue) l.play(ctx) else l.go(g.wrap(it)) } }, hold = { x, y -> if (stepAt(x, y) == g.target.intValue) l.about() }))) {
        TwoSets(look, g, base) { at ->
            val painter = remember { StepPainter(ctx) }
            Canvas(Modifier.fillMaxSize()) { val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(u.pxPerUnit, u.pxPerUnit); painter.draw(c, now.value, at(), k, ease(l.open().coerceIn(0f, 1f)), l.many); c.restore() }
        }
        val clip = if (l.playing) l.files(g.wrap(t)).video else null
        if (clip != null) key(t) { FramedClip(u, clip, 780f, STEP_MID + RISE - 2 * RISE * 780f / SCREEN_W, 300f, 225f, l.sound, -4.29f) { t - g.at() } }
    }
}

/** Size of a cover on the open step, before it is turned. */
private fun stepCover(b: Bitmap): Pair<Float, Float> { val s = minOf(236f / b.width, 190f / b.height); return b.width * s to b.height * s }

/** The cover as a thin case turned a little: its left side is nearer (taller, with the edge of the case), its right side further away. */
private fun stepBox(b: Bitmap, k: Float): Bitmap {
    val (w, h) = stepCover(b); val l = 26f; val r = l + w * 0.95f; val y = 118f; val near = h * 1.035f / 2; val far = h * 0.915f / 2; val side = 9f
    return sheet(w + 60f, 236f, k) { c ->
        val shape = android.graphics.Path().apply { moveTo(l - side, y - near * 0.965f); lineTo(l, y - near); lineTo(r, y - far); lineTo(r, y + far); lineTo(l, y + near); lineTo(l - side, y + near * 0.965f); close() }
        c.drawPath(shape, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF16233F.toInt(); setShadowLayer(15f * k, 7f * k, 9f * k, 0xD0000519.toInt()) })
        // The edge of the case: the cover's own left edge, darker.
        val m = Matrix(); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val strip = maxOf(1f, b.width * 0.03f)
        m.setPolyToPoly(floatArrayOf(0f, 0f, strip, 0f, strip, b.height.toFloat(), 0f, b.height.toFloat()), 0, floatArrayOf(l, y - near, l - side, y - near * 0.965f, l - side, y + near * 0.965f, l, y + near), 0, 4)
        c.save(); c.concat(m); c.drawBitmap(b, Rect(0, 0, strip.toInt().coerceAtLeast(1), b.height), RectF(0f, 0f, strip, b.height.toFloat()), p); c.drawRect(0f, 0f, strip, b.height.toFloat(), Paint().apply { color = 0x8C00081E.toInt() }); c.restore()
        m.setPolyToPoly(floatArrayOf(0f, 0f, b.width.toFloat(), 0f, b.width.toFloat(), b.height.toFloat(), 0f, b.height.toFloat()), 0, floatArrayOf(l, y - near, r, y - far, r, y + far, l, y + near), 0, 4)
        c.save(); c.concat(m); c.drawBitmap(b, 0f, 0f, p)
        // Light from the near side, a touch darker further away.
        c.drawRect(0f, 0f, b.width.toFloat(), b.height.toFloat(), Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, b.width.toFloat(), 0f, intArrayOf(0x24FFFFFF, 0x00000A24, 0x4D000A24), floatArrayOf(0f, .3f, 1f), Shader.TileMode.CLAMP) }); c.restore()
        c.drawLine(l, y - near, l, y + near, Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.3f; color = 0x8CFFFFFF.toInt() })
    }
}

private fun stepSheet(ctx: Context, name: String, facts: Facts, pic: Bitmap?, fave: Boolean, k: Float) = sheet(660f, 236f, k) { c ->
    val x = if (pic != null) stepCover(pic).first + 46f else 20f; val room = 640f - x
    val t = nameOf(ctx, name, 36f, room - if (fave) 28f else 0f, Layout.Alignment.ALIGN_NORMAL); val p = writing(ctx, R.font.selawik_semibold, 20f, 0xFFD5E0F5.toInt())
    val high = t.height + 32f + if (facts.stars > 0) 30f else 0f; var y = 114f - high / 2
    c.save(); c.translate(x, y); t.draw(c); c.restore()
    if (fave) faveStar(c, x + t.getLineRight(t.lineCount - 1) + 20f, y + t.height - t.paint.textSize * 0.58f)
    y += t.height + 26f; c.drawText(whole(facts.line, p, room), x, y, p); stars(c, facts.stars, x, y + 30f, false)
}
