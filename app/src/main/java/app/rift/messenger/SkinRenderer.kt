package app.rift.messenger

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Нативная 3D-сцена скина (без WebView/WebGL): кубоиды Minecraft-модели,
 * каждая грань — кусок текстуры через Matrix.setPolyToPoly, сортировка граней по глубине.
 * API совпадает со старой сценой: skin(png), cape(png), anim(id), shot(id).
 */
internal class SkinStage {
    var skinBitmap by mutableStateOf<Bitmap?>(null); private set
    var slim by mutableStateOf(false); private set
    var capeBitmap by mutableStateOf<Bitmap?>(null); private set
    var animId by mutableStateOf("idle"); private set
    var animStart by mutableLongStateOf(0L); private set
    var shotId by mutableStateOf("hero"); private set
    var shotSeq by mutableIntStateOf(0); private set
    val ready: Boolean get() = skinBitmap != null

    fun skin(png: ByteArray) {
        val raw = runCatching { BitmapFactory.decodeByteArray(png, 0, png.size) }.getOrNull() ?: return
        skinBitmap = upgradeLegacy(raw)
        slim = isSlimSkin(png)
    }
    fun cape(png: ByteArray?) { capeBitmap = png?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    fun anim(id: String) { animId = id; animStart = System.nanoTime() }
    fun shot(id: String) { shotId = id; shotSeq++ }
}

/** Скин 64×32 → 64×64: левые конечности — зеркало правых. */
private fun upgradeLegacy(src: Bitmap): Bitmap {
    if (src.height * 2 != src.width) return src
    val s = src.width / 64
    val out = Bitmap.createBitmap(src.width, src.width, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out)
    c.drawBitmap(src, 0f, 0f, null)
    val flip = Matrix().apply { setScale(-1f, 1f) }
    fun mirror(sx: Int, sy: Int, dx: Int, dy: Int) {
        val block = Bitmap.createBitmap(src, sx * s, sy * s, 16 * s, 16 * s, flip, false)
        c.drawBitmap(block, (dx * s).toFloat(), (dy * s).toFloat(), null)
    }
    mirror(0, 16, 16, 48)   // нога
    mirror(40, 16, 32, 48)  // рука
    return out
}

// ===== Геометрия =====

private class V(var x: Float, var y: Float, var z: Float)

/** Поза: повороты частей (rx, ry, rz) в радианах. */
private class Pose {
    val head = FloatArray(3); val body = FloatArray(3)
    val rArm = FloatArray(3); val lArm = FloatArray(3)
    val rLeg = FloatArray(3); val lLeg = FloatArray(3)
    var upper = 0f      // наклон верхней части вокруг бёдер (присед)
    var bob = 0f        // смещение по высоте
    var yaw = 0f        // поворот всей модели
    var roll = 0f
    var cape = 0.12f
}

private fun rot(p: V, r: FloatArray, px: Float, py: Float, pz: Float) {
    var x = p.x - px; var y = p.y - py; var z = p.z - pz
    if (r[0] != 0f) { val c = cos(r[0]); val s = sin(r[0]); val ny = y * c - z * s; z = y * s + z * c; y = ny }
    if (r[1] != 0f) { val c = cos(r[1]); val s = sin(r[1]); val nx = x * c + z * s; z = -x * s + z * c; x = nx }
    if (r[2] != 0f) { val c = cos(r[2]); val s = sin(r[2]); val nx = x * c - y * s; y = x * s + y * c; x = nx }
    p.x = x + px; p.y = y + py; p.z = z + pz
}

/** Кубоид: границы, развертка UV (u,v,w,h,d) или сплошной цвет. */
private class Box(
    val x0: Float, val y0: Float, val z0: Float, val x1: Float, val y1: Float, val z1: Float,
    val u: Int = 0, val v: Int = 0, val w: Int = 0, val h: Int = 0, val d: Int = 0,
    val tex: Int = TEX_SKIN, val color: Int = 0
)

private const val TEX_SKIN = 0
private const val TEX_CAPE = 1
private const val TEX_NONE = 2

private fun cube(x: Float, y: Float, z: Float, w: Int, h: Int, d: Int, u: Int, v: Int, inflate: Float = 0f, wTex: Int = w, tex: Int = TEX_SKIN) =
    Box(x - inflate, y - inflate, z - inflate, x + w + inflate, y + h + inflate, z + d + inflate, u, v, wTex, h, d, tex)

private class Face(val pts: FloatArray, val depth: Float, val light: Float, val tex: Int, val src: Rect?, val color: Int)

/** Грани кубоида: углы (TL, TR, BR, BL) и прямоугольник развертки. */
private val FACES = arrayOf(
    intArrayOf(0b110, 0b111, 0b101, 0b100),  // перед (+z)
    intArrayOf(0b011, 0b010, 0b000, 0b001),  // спина (−z)
    intArrayOf(0b010, 0b110, 0b100, 0b000),  // правая сторона (x0)
    intArrayOf(0b111, 0b011, 0b001, 0b101),  // левая сторона (x1)
    intArrayOf(0b010, 0b011, 0b111, 0b110),  // верх
    intArrayOf(0b100, 0b101, 0b001, 0b000),  // низ
)

private fun faceRect(b: Box, i: Int): Rect {
    val u = b.u; val v = b.v; val w = b.w; val h = b.h; val d = b.d
    return when (i) {
        0 -> Rect(u + d, v + d, u + d + w, v + d + h)
        1 -> Rect(u + 2 * d + w, v + d, u + 2 * d + 2 * w, v + d + h)
        2 -> Rect(u, v + d, u + d, v + d + h)
        3 -> Rect(u + d + w, v + d, u + 2 * d + w, v + d + h)
        4 -> Rect(u + d, v, u + d + w, v + d)
        else -> Rect(u + d + w, v, u + d + 2 * w, v + d)
    }
}

// ===== Анимации (повторяют набор из Mine3D) =====

private fun pose(id: String, t: Float, p: Pose) {
    val breathe = sin(t * 1.6f)
    p.rArm[2] = -0.06f - breathe * 0.03f; p.lArm[2] = 0.06f + breathe * 0.03f
    p.head[0] = sin(t * 0.7f) * 0.03f
    p.cape = 0.1f + breathe * 0.03f
    when (id) {
        "walk", "run" -> {
            val fast = id == "run"
            val sp = if (fast) 11f else 6.5f
            val a = if (fast) 0.95f else 0.55f
            val s = sin(t * sp)
            p.rLeg[0] = s * a; p.lLeg[0] = -s * a
            p.rArm[0] = -s * a; p.lArm[0] = s * a
            p.bob = abs(cos(t * sp)) * (if (fast) 0.9f else 0.45f)
            if (fast) { p.upper = 0.22f; p.rArm[0] -= 0.2f; p.lArm[0] -= 0.2f }
            p.cape = (if (fast) 0.75f else 0.35f) + abs(s) * 0.12f
        }
        "sneak" -> { p.upper = 0.45f; p.rLeg[0] = -0.2f; p.lLeg[0] = -0.2f; p.bob = -1.6f; p.head[0] = -0.3f; p.cape = 0.5f }
        "wave" -> { p.rArm[2] = -2.6f + sin(t * 8f) * 0.32f; p.head[2] = sin(t * 4f) * 0.05f }
        "hit" -> { val k = abs(sin(t * 5f)); p.rArm[0] = -0.3f - k * 1.5f; p.rArm[1] = -k * 0.35f; p.body[1] = -k * 0.2f }
        "hello" -> { p.rArm[2] = -2.2f + sin(t * 6f) * 0.25f; p.rArm[0] = -0.3f; p.head[2] = 0.12f; p.head[1] = 0.15f }
        "look" -> { p.head[0] = sin(t * 4f) * 0.35f }
        "cool" -> { p.rArm[0] = -1.1f; p.rArm[2] = 0.7f; p.rArm[1] = 0.2f; p.head[0] = -0.08f }
        "think" -> { p.rArm[0] = -2.0f; p.rArm[2] = 0.55f; p.head[0] = 0.28f; p.head[1] = -0.15f + sin(t) * 0.08f }
        "dab" -> { p.rArm[2] = -2.35f; p.rArm[0] = -0.2f; p.lArm[2] = -1.45f; p.lArm[0] = -0.9f; p.head[0] = 0.5f; p.head[1] = -0.45f }
        "glide" -> {
            p.rArm[2] = -1.45f + sin(t * 2f) * 0.08f; p.lArm[2] = 1.45f - sin(t * 2f) * 0.08f
            p.upper = 0.15f; p.bob = 1.2f + sin(t * 2f) * 0.8f; p.roll = sin(t * 1.3f) * 0.08f; p.cape = 0.9f
        }
        "victory" -> { val b = abs(sin(t * 5f)); p.rArm[2] = -2.85f + b * 0.15f; p.lArm[2] = 2.85f - b * 0.15f; p.bob = b * 1.2f }
        "sleep" -> { p.head[0] = 0.45f; p.head[2] = 0.18f; p.rArm[0] = -0.1f; p.lArm[0] = -0.1f; p.bob = breathe * 0.2f; p.upper = 0.08f }
        "dance" -> {
            val s = sin(t * 7f)
            p.rArm[2] = -1.2f - s * 1.1f; p.lArm[2] = 1.2f - s * 1.1f
            p.rLeg[2] = max(0f, s) * -0.25f; p.lLeg[2] = max(0f, -s) * 0.25f
            p.yaw = sin(t * 3.5f) * 0.35f; p.bob = abs(s) * 0.9f; p.head[2] = s * 0.12f
        }
        "sad" -> { p.head[0] = 0.55f; p.rArm[0] = -0.08f; p.lArm[0] = -0.08f; p.upper = 0.1f; p.rArm[2] = -0.02f; p.lArm[2] = 0.02f }
    }
}

private class Cam(var yaw: Float, var pitch: Float, var zoom: Float, var focus: Float)

private fun shotCam(id: String) = when (id) {
    "bust" -> Cam(0.35f, 0.08f, 1.9f, 25f)
    "back" -> Cam(PI.toFloat() + 0.35f, 0.12f, 1.05f, 16f)
    "discord" -> Cam(0.55f, 0.02f, 1.45f, 21f)
    else -> Cam(0.5f, 0.12f, 1f, 16f)
}

@Composable
internal fun SkinStage3D(stage: SkinStage, modifier: Modifier) {
    val skin = stage.skinBitmap
    val capeBmp = stage.capeBitmap
    val hat = RiftPrefs.snow
    var time by remember { mutableFloatStateOf(0f) }
    val cam = remember { Cam(0.5f, 0.12f, 1f, 16f) }
    val target = remember { Cam(0.5f, 0.12f, 1f, 16f) }
    var redraw by remember { mutableIntStateOf(0) }
    LaunchedEffect(stage.shotSeq) {
        val s = shotCam(stage.shotId)
        // Ближайший к текущему угол, чтобы камера не крутилась лишний оборот.
        val tau = (2 * PI).toFloat()
        var y = s.yaw
        while (y - cam.yaw > PI) y -= tau
        while (cam.yaw - y > PI) y += tau
        target.yaw = y; target.pitch = s.pitch; target.zoom = s.zoom; target.focus = s.focus
    }
    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (true) {
            withFrameNanos { now ->
                if (RiftPrefs.animations) time = (now - start) / 1e9f
                val k = 0.14f
                cam.yaw += (target.yaw - cam.yaw) * k
                cam.pitch += (target.pitch - cam.pitch) * k
                cam.zoom += (target.zoom - cam.zoom) * k
                cam.focus += (target.focus - cam.focus) * k
                redraw++
            }
        }
    }
    val paint = remember { Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false } }
    val solid = remember { Paint().apply { isAntiAlias = true; style = Paint.Style.FILL } }
    val shadow = remember { Paint().apply { isAntiAlias = true; color = 0x40000000 } }
    val filters = remember { Array(21) { i -> val g = (255 * (0.5f + i * 0.025f)).toInt().coerceIn(0, 255); LightingColorFilter(android.graphics.Color.rgb(g, g, g), 0) } }
    val matrix = remember { Matrix() }
    val path = remember { Path() }
    val srcPts = remember { FloatArray(8) }
    val dstRect = remember { RectF() }

    Canvas(modifier.pointerInput(Unit) {
        detectDragGestures { change, drag ->
            change.consume()
            target.yaw += drag.x * 0.011f
            target.pitch = (target.pitch + drag.y * 0.006f).coerceIn(-0.6f, 0.9f)
        }
    }) {
        redraw.let { }
        val bmp = skin ?: return@Canvas
        val p = Pose()
        pose(stage.animId, time, p)
        val ts = bmp.width / 64f
        val cs = (capeBmp?.width ?: 64) / 64f
        val armW = if (stage.slim) 3 else 4

        val scale = size.height / 50f * cam.zoom
        val cx = size.width / 2f
        val cy = size.height * 0.56f + (if (cam.zoom > 1.5f) size.height * 0.06f else 0f)
        val dist = 95f
        val cyaw = cos(cam.yaw); val syaw = sin(cam.yaw)
        val cp = cos(cam.pitch); val spitch = sin(cam.pitch)

        val faces = ArrayList<Face>(160)
        val corners = Array(8) { V(0f, 0f, 0f) }
        val sx = FloatArray(8); val sy = FloatArray(8); val sz = FloatArray(8)

        fun addBox(b: Box, part: FloatArray?, px: Float, py: Float, pz: Float, upperPart: Boolean) {
            // Явная раскладка: индекс = zBit*4 + yBit*2 + xBit.
            for (i in 0 until 8) {
                val c = corners[i]
                c.x = if (i and 1 != 0) b.x1 else b.x0
                c.y = if (i and 2 != 0) b.y1 else b.y0
                c.z = if (i and 4 != 0) b.z1 else b.z0
                if (part != null) rot(c, part, px, py, pz)
                if (upperPart && p.upper != 0f) rot(c, floatArrayOf(p.upper, 0f, 0f), 0f, 12f, 0f)
                if (p.roll != 0f || p.yaw != 0f) rot(c, floatArrayOf(0f, p.yaw, p.roll), 0f, 12f, 0f)
                c.y += p.bob
                // Камера: поворот вокруг вертикали, затем наклон.
                val x1 = c.x * cyaw + c.z * syaw
                val z1 = -c.x * syaw + c.z * cyaw
                val y0 = c.y - cam.focus
                val y1 = y0 * cp - z1 * spitch
                val z2 = y0 * spitch + z1 * cp
                val f = dist / (dist - z2)
                sx[i] = cx + x1 * scale * f
                sy[i] = cy - y1 * scale * f
                sz[i] = z2
            }
            for (fi in FACES.indices) {
                val idx = FACES[fi]
                val a = idx[0]; val bI = idx[1]; val cI = idx[2]
                val cross = (sx[bI] - sx[a]) * (sy[cI] - sy[a]) - (sy[bI] - sy[a]) * (sx[cI] - sx[a])
                if (cross <= 0f) continue
                val rect = if (b.tex == TEX_NONE) null else faceRect(b, fi)
                if (rect != null && (rect.width() <= 0 || rect.height() <= 0)) continue
                // Освещение по нормали в пространстве камеры (без перспективы — достаточно).
                val ax = corners[bI].x - corners[a].x; val ay = corners[bI].y - corners[a].y; val az = corners[bI].z - corners[a].z
                val bx = corners[cI].x - corners[a].x; val by = corners[cI].y - corners[a].y; val bz = corners[cI].z - corners[a].z
                var nx = ay * bz - az * by; var ny = az * bx - ax * bz; var nz = ax * by - ay * bx
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                nx /= nl; ny /= nl; nz /= nl
                // Свет сверху-спереди относительно камеры.
                val lwx = 0.35f * cyaw - 0.8f * syaw; val lwz = 0.35f * syaw + 0.8f * cyaw
                val dot = -(nx * lwx + ny * 0.55f + nz * lwz)
                val light = (0.78f + dot * 0.22f).coerceIn(0.5f, 1f)
                // Точки с небольшим «разлётом», чтобы между гранями не было щелей.
                val mx = (sx[a] + sx[bI] + sx[cI] + sx[idx[3]]) / 4f
                val my = (sy[a] + sy[bI] + sy[cI] + sy[idx[3]]) / 4f
                val pts = FloatArray(8)
                for (k in 0 until 4) {
                    val j = idx[k]
                    val dx = sx[j] - mx; val dy = sy[j] - my
                    val l = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-3f)
                    pts[k * 2] = sx[j] + dx / l * 0.55f
                    pts[k * 2 + 1] = sy[j] + dy / l * 0.55f
                }
                val depth = (sz[a] + sz[bI] + sz[cI] + sz[idx[3]]) / 4f
                faces += Face(pts, depth, light, b.tex, rect, b.color)
            }
        }

        // Тело и второй слой.
        addBox(cube(-4f, 24f, -4f, 8, 8, 8, 0, 0), p.head, 0f, 24f, 0f, true)
        addBox(cube(-4f, 24f, -4f, 8, 8, 8, 32, 0, 0.5f), p.head, 0f, 24f, 0f, true)
        addBox(cube(-4f, 12f, -2f, 8, 12, 4, 16, 16), p.body, 0f, 24f, 0f, true)
        addBox(cube(-4f, 12f, -2f, 8, 12, 4, 16, 32, 0.25f), p.body, 0f, 24f, 0f, true)
        val rx = -4f - armW
        addBox(cube(rx, 12f, -2f, armW, 12, 4, 40, 16, wTex = armW), p.rArm, -5f, 22f, 0f, true)
        addBox(cube(rx, 12f, -2f, armW, 12, 4, 40, 32, 0.25f, wTex = armW), p.rArm, -5f, 22f, 0f, true)
        addBox(cube(4f, 12f, -2f, armW, 12, 4, 32, 48, wTex = armW), p.lArm, 5f, 22f, 0f, true)
        addBox(cube(4f, 12f, -2f, armW, 12, 4, 48, 48, 0.25f, wTex = armW), p.lArm, 5f, 22f, 0f, true)
        addBox(cube(-4f, 0f, -2f, 4, 12, 4, 0, 16), p.rLeg, -2f, 12f, 0f, false)
        addBox(cube(-4f, 0f, -2f, 4, 12, 4, 0, 32, 0.25f), p.rLeg, -2f, 12f, 0f, false)
        addBox(cube(0f, 0f, -2f, 4, 12, 4, 16, 48), p.lLeg, 2f, 12f, 0f, false)
        addBox(cube(0f, 0f, -2f, 4, 12, 4, 0, 48, 0.25f), p.lLeg, 2f, 12f, 0f, false)
        if (capeBmp != null) {
            // Плащ: наружная сторона (UV 1,1) смотрит назад.
            val capeRot = floatArrayOf(-p.cape, PI.toFloat(), 0f)
            addBox(Box(-5f, 8f, -3.2f, 5f, 24f, -2.2f, 0, 0, 10, 16, 1, TEX_CAPE), capeRot, 0f, 24f, -2.7f, true)
        }
        if (hat) {
            // Новогодняя шапка поверх головы.
            fun hb(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, c: Int) =
                addBox(Box(x0, y0, z0, x1, y1, z1, tex = TEX_NONE, color = c), p.head, 0f, 24f, 0f, true)
            hb(-4.7f, 31.2f, -4.7f, 4.7f, 33.2f, 4.7f, 0xFFF2F2F2.toInt())
            hb(-3.9f, 33.2f, -3.9f, 3.9f, 35.6f, 3.6f, 0xFFC8282E.toInt())
            hb(-2.6f, 35.6f, -3.4f, 2.6f, 37.6f, 1.6f, 0xFFC8282E.toInt())
            hb(-1.5f, 37.0f, -4.6f, 1.5f, 39.0f, -1.6f, 0xFFC8282E.toInt())
            hb(-1.3f, 37.4f, -6.4f, 1.3f, 40.0f, -3.8f, 0xFFF2F2F2.toInt())
        }
        faces.sortBy { it.depth }

        drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            // Тень под ногами.
            val fy = cy - (0f - cam.focus) * scale * cp
            nc.drawOval(cx - 9f * scale, fy - 2.2f * scale * (0.3f + abs(spitch)), cx + 9f * scale, fy + 2.2f * scale * (0.3f + abs(spitch)), shadow)
            for (f in faces) {
                val lvl = ((f.light - 0.5f) / 0.025f).toInt().coerceIn(0, 20)
                if (f.tex == TEX_NONE) {
                    val c = f.color
                    val r = (android.graphics.Color.red(c) * f.light).toInt(); val g = (android.graphics.Color.green(c) * f.light).toInt(); val b = (android.graphics.Color.blue(c) * f.light).toInt()
                    solid.color = android.graphics.Color.rgb(r, g, b)
                    path.reset(); path.moveTo(f.pts[0], f.pts[1]); path.lineTo(f.pts[2], f.pts[3]); path.lineTo(f.pts[4], f.pts[5]); path.lineTo(f.pts[6], f.pts[7]); path.close()
                    nc.drawPath(path, solid)
                    continue
                }
                val b = if (f.tex == TEX_CAPE) capeBmp ?: continue else bmp
                val s = if (f.tex == TEX_CAPE) cs else ts
                val r = f.src ?: continue
                val l = r.left * s; val tp = r.top * s; val rr = r.right * s; val bt = r.bottom * s
                srcPts[0] = l; srcPts[1] = tp; srcPts[2] = rr; srcPts[3] = tp; srcPts[4] = rr; srcPts[5] = bt; srcPts[6] = l; srcPts[7] = bt
                if (!matrix.setPolyToPoly(srcPts, 0, f.pts, 0, 4)) continue
                paint.colorFilter = filters[lvl]
                nc.save()
                nc.concat(matrix)
                dstRect.set(l, tp, rr, bt)
                nc.drawBitmap(b, Rect(l.toInt(), tp.toInt(), rr.toInt(), bt.toInt()), dstRect, paint)
                nc.restore()
            }
        }
    }
}
