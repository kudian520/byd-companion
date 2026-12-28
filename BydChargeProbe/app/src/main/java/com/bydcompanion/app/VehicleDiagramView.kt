package com.bydcompanion.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * 俯视车身状态图：修长流线型俯视轿车，四轮胎压气泡按真实位置标注，
 * 车身叠加中央门锁徽章、四扇车窗逐窗色条、四扇车门逐门锁点、尾门状态条。
 * 车头朝上（左前 = 左上，右前 = 右上，与驾驶员视角一致）。
 */
data class VehicleVisual(
    val tireKpa: Array<Int?>? = null,
    val tireStatus: Array<Int?>? = null,
    val doorLocks: Array<Int?>? = null, // 2 = 已上锁
    val windows: Array<Int?>? = null,   // 1 = 已关闭
    val trunkLid: Int? = null,          // 0 = 已关闭
    val locked: Boolean? = null
) {
    /** 中央锁徽章状态。 */
    val lockState: Boolean? get() = locked

    /** 四门/窗是否均闭合；null = 无判据。 */
    val bodyClosed: Boolean? get() {
        val w = windows?.filterNotNull().orEmpty()
        if (w.isEmpty()) return null
        if (w.any { it != 1 }) return false
        return trunkLid == null || trunkLid == 0
    }
}

class VehicleDiagramView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var visual: VehicleVisual = VehicleVisual()
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isAntiAlias = true }
    private val ok = Color.rgb(34, 158, 82)
    private val warn = Color.rgb(255, 149, 0)
    private val idle = Color.rgb(199, 199, 204)
    private val bodyLine = Color.rgb(176, 198, 224)
    private val bodyGlow = Color.rgb(255, 255, 255)
    private val seam = Color.rgb(198, 214, 233)
    private val glass = Color.rgb(196, 219, 244)
    private val glassLine = Color.rgb(162, 190, 222)
    private val roofGlass = Color.rgb(226, 238, 251)
    private val tire = Color.rgb(48, 56, 68)
    private val tireInner = Color.rgb(108, 119, 135)
    private val txt = Color.rgb(28, 28, 30)
    private val danger = Color.rgb(255, 69, 58)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f + dp(2f)
        // 修长轿车比例：宽约为高的 0.46，细节按车宽/车高归一化，横竖屏一致
        val carH = min(h * 0.74f, dp(196f))
        val carW = min(min(w * 0.24f, dp(88f)), carH * 0.48f)
        val left = cx - carW / 2f
        val top = cy - carH / 2f
        val right = left + carW
        val bottom = top + carH

        // 车头方向标识
        paint.color = Color.rgb(140, 146, 158)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = dp(10.5f)
        canvas.drawText("前", cx, top - dp(8f), paint)

        // ── 四轮（先画，车身覆盖内侧形成轮拱）──
        val wheelW = carW * 0.135f
        val wheelH = carH * 0.15f
        val wheelFrontY = top + carH * 0.105f
        val wheelRearY = bottom - carH * 0.105f - wheelH
        val wheels = floatArrayOf(
            left - wheelW + carW * 0.035f, wheelFrontY,
            right - carW * 0.035f, wheelFrontY,
            left - wheelW + carW * 0.035f, wheelRearY,
            right - carW * 0.035f, wheelRearY
        )
        for (i in 0..3) {
            val wx = wheels[i * 2]
            val wy = wheels[i * 2 + 1]
            paint.color = tire
            canvas.drawRoundRect(wx, wy, wx + wheelW, wy + wheelH, dp(3f), dp(3f), paint)
            paint.color = tireInner
            canvas.drawRoundRect(wx + wheelW * 0.26f, wy + dp(3.5f),
                wx + wheelW * 0.74f, wy + wheelH - dp(3.5f), dp(1.2f), dp(1.2f), paint)
            // 胎面细纹
            paint.color = Color.rgb(72, 80, 94)
            paint.strokeWidth = dp(0.8f)
            paint.style = Paint.Style.STROKE
            for (k in 1..3) {
                val ty = wy + wheelH * (k / 4f)
                canvas.drawLine(wx + wheelW * 0.16f, ty, wx + wheelW * 0.84f, ty, paint)
            }
            paint.style = Paint.Style.FILL
        }

        // ── 流线型俯视车身轮廓 ──
        val body = Path().apply {
            moveTo(cx - carW * 0.26f, top)
            quadTo(cx, top - dp(3f), cx + carW * 0.26f, top)
            cubicTo(right - carW * 0.03f, top + carH * 0.02f,
                right, top + carH * 0.07f, right, top + carH * 0.17f)
            lineTo(right, bottom - carH * 0.15f)
            cubicTo(right, bottom - carH * 0.06f,
                cx + carW * 0.32f, bottom + dp(2f), cx + carW * 0.24f, bottom)
            quadTo(cx, bottom + dp(2.5f), cx - carW * 0.24f, bottom)
            cubicTo(cx - carW * 0.32f, bottom + dp(2f),
                left, bottom - carH * 0.06f, left, bottom - carH * 0.15f)
            lineTo(left, top + carH * 0.17f)
            cubicTo(left, top + carH * 0.07f,
                left + carW * 0.03f, top + carH * 0.02f, cx - carW * 0.26f, top)
            close()
        }
        // 轻微投影
        paint.color = Color.argb(24, 40, 70, 110)
        canvas.save()
        canvas.translate(0f, dp(2f))
        canvas.drawPath(body, paint)
        canvas.restore()
        // 车身渐变 + 外描边
        paint.shader = LinearGradient(left, top, right, bottom,
            Color.rgb(249, 252, 255), Color.rgb(228, 239, 251), Shader.TileMode.CLAMP)
        paint.style = Paint.Style.FILL
        canvas.drawPath(body, paint)
        paint.shader = null
        paint.color = bodyLine
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.2f)
        canvas.drawPath(body, paint)
        paint.style = Paint.Style.FILL

        // 车身两侧高光线
        paint.color = bodyGlow
        paint.strokeWidth = dp(1.2f)
        paint.style = Paint.Style.STROKE
        canvas.drawLine(left + carW * 0.07f, top + carH * 0.18f,
            left + carW * 0.07f, bottom - carH * 0.16f, paint)
        canvas.drawLine(right - carW * 0.07f, top + carH * 0.18f,
            right - carW * 0.07f, bottom - carH * 0.16f, paint)
        paint.style = Paint.Style.FILL

        // 轮拱弧线
        paint.color = Color.rgb(160, 181, 208)
        paint.strokeWidth = dp(1f)
        paint.style = Paint.Style.STROKE
        for (i in 0..3) {
            val wx = wheels[i * 2]
            val wy = wheels[i * 2 + 1]
            val ax = if (i % 2 == 0) left + carW * 0.02f else right - carW * 0.02f
            canvas.drawArc(RectF(ax - carW * 0.06f, wy - dp(2f),
                ax + carW * 0.06f, wy + wheelH + dp(2f)),
                if (i % 2 == 0) 90f else -90f, 180f, false, paint)
        }
        paint.style = Paint.Style.FILL

        // ── 前格栅 / 前唇 ──
        paint.color = Color.rgb(206, 220, 238)
        canvas.drawRoundRect(cx - carW * 0.17f, top + dp(2.5f),
            cx + carW * 0.17f, top + dp(6.5f), dp(2f), dp(2f), paint)
        paint.color = Color.rgb(170, 190, 214)
        paint.strokeWidth = dp(0.7f)
        paint.style = Paint.Style.STROKE
        canvas.drawLine(cx - carW * 0.13f, top + dp(4.5f),
            cx + carW * 0.13f, top + dp(4.5f), paint)
        paint.style = Paint.Style.FILL

        // 前大灯（暖白 + 透镜点）
        val lampW = carW * 0.15f
        val lampH = dp(4.5f)
        paint.color = Color.rgb(255, 246, 218)
        canvas.drawRoundRect(left + carW * 0.10f, top + dp(6f),
            left + carW * 0.10f + lampW, top + dp(6f) + lampH, dp(2f), dp(2f), paint)
        canvas.drawRoundRect(right - carW * 0.10f - lampW, top + dp(6f),
            right - carW * 0.10f, top + dp(6f) + lampH, dp(2f), dp(2f), paint)
        paint.color = Color.WHITE
        canvas.drawCircle(left + carW * 0.10f + lampW * 0.35f, top + dp(6f) + lampH / 2f, dp(1.4f), paint)
        canvas.drawCircle(right - carW * 0.10f - lampW * 0.35f, top + dp(6f) + lampH / 2f, dp(1.4f), paint)

        // 尾灯（贯穿细条）
        val tailW = carW * 0.16f
        paint.color = Color.rgb(255, 198, 194)
        canvas.drawRoundRect(left + carW * 0.10f, bottom - dp(9.5f),
            left + carW * 0.10f + tailW, bottom - dp(5f), dp(1.6f), dp(1.6f), paint)
        canvas.drawRoundRect(right - carW * 0.10f - tailW, bottom - dp(9.5f),
            right - carW * 0.10f, bottom - dp(5f), dp(1.6f), dp(1.6f), paint)
        paint.color = Color.rgb(255, 176, 170)
        canvas.drawRect(left + carW * 0.10f + tailW, bottom - dp(7.8f),
            right - carW * 0.10f - tailW, bottom - dp(6.7f), paint)

        // 后视镜（镜面高光）
        val mirrorY = top + carH * 0.225f
        paint.color = Color.rgb(234, 243, 253)
        canvas.drawRoundRect(left - carW * 0.11f, mirrorY,
            left + carW * 0.03f, mirrorY + dp(7f), dp(2.5f), dp(2.5f), paint)
        canvas.drawRoundRect(right - carW * 0.03f, mirrorY,
            right + carW * 0.11f, mirrorY + dp(7f), dp(2.5f), dp(2.5f), paint)
        paint.color = Color.rgb(192, 214, 240)
        canvas.drawRoundRect(left - carW * 0.09f, mirrorY + dp(1.5f),
            left - carW * 0.01f, mirrorY + dp(4.5f), dp(1f), dp(1f), paint)
        canvas.drawRoundRect(right + carW * 0.01f, mirrorY + dp(1.5f),
            right + carW * 0.09f, mirrorY + dp(4.5f), dp(1f), dp(1f), paint)

        // ── 前挡风玻璃（梯形 + 雨刮）──
        val wind = Path().apply {
            moveTo(left + carW * 0.11f, top + carH * 0.165f)
            lineTo(right - carW * 0.11f, top + carH * 0.165f)
            lineTo(right - carW * 0.075f, top + carH * 0.275f)
            lineTo(left + carW * 0.075f, top + carH * 0.275f)
            close()
        }
        paint.color = glass
        canvas.drawPath(wind, paint)
        paint.color = glassLine
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(0.9f)
        canvas.drawPath(wind, paint)
        paint.color = Color.rgb(150, 178, 210)
        paint.strokeWidth = dp(0.8f)
        canvas.drawLine(left + carW * 0.12f, top + carH * 0.245f,
            cx + carW * 0.04f, top + carH * 0.225f, paint)
        canvas.drawLine(right - carW * 0.12f, top + carH * 0.245f,
            cx - carW * 0.04f, top + carH * 0.225f, paint)
        paint.style = Paint.Style.FILL

        // ── 后挡风玻璃（梯形 + 雨刮）──
        val rear = Path().apply {
            moveTo(left + carW * 0.075f, bottom - carH * 0.25f)
            lineTo(right - carW * 0.075f, bottom - carH * 0.25f)
            lineTo(right - carW * 0.11f, bottom - carH * 0.145f)
            lineTo(left + carW * 0.11f, bottom - carH * 0.145f)
            close()
        }
        paint.color = glass
        canvas.drawPath(rear, paint)
        paint.color = glassLine
        paint.style = Paint.Style.STROKE
        canvas.drawPath(rear, paint)
        paint.color = Color.rgb(150, 178, 210)
        canvas.drawLine(cx - carW * 0.20f, bottom - carH * 0.17f,
            cx + carW * 0.20f, bottom - carH * 0.17f, paint)
        paint.style = Paint.Style.FILL

        // ── 车顶 + 天窗 + 鲨鱼鳍 ──
        val roofTop = top + carH * 0.285f
        val roofBottom = bottom - carH * 0.26f
        paint.color = Color.rgb(251, 253, 255)
        canvas.drawRoundRect(left + carW * 0.075f, roofTop,
            right - carW * 0.075f, roofBottom, dp(9f), dp(9f), paint)
        paint.color = roofGlass
        canvas.drawRoundRect(left + carW * 0.18f, roofTop + dp(6f),
            right - carW * 0.18f, roofBottom - dp(8f), dp(5f), dp(5f), paint)
        // 天窗中分缝
        paint.color = glassLine
        paint.strokeWidth = dp(0.7f)
        paint.style = Paint.Style.STROKE
        canvas.drawLine(cx, roofTop + dp(6f), cx, roofBottom - dp(8f), paint)
        paint.style = Paint.Style.FILL
        // 鲨鱼鳍天线
        paint.color = Color.rgb(212, 226, 242)
        val finPath = Path().apply {
            moveTo(cx - carW * 0.035f, roofBottom - dp(3f))
            lineTo(cx, roofBottom - dp(9f))
            lineTo(cx + carW * 0.035f, roofBottom - dp(3f))
            close()
        }
        canvas.drawPath(finPath, paint)

        // ── 车门分缝线、B 柱与门把手 ──
        paint.color = seam
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(0.9f)
        val doorTop = top + carH * 0.30f
        val doorBottom = bottom - carH * 0.27f
        val bPillar = doorTop + (doorBottom - doorTop) * 0.47f
        canvas.drawLine(left + carW * 0.05f, doorTop, left + carW * 0.05f, doorBottom, paint)
        canvas.drawLine(right - carW * 0.05f, doorTop, right - carW * 0.05f, doorBottom, paint)
        canvas.drawLine(left + carW * 0.05f, bPillar, left + carW * 0.17f, bPillar, paint)
        canvas.drawLine(right - carW * 0.17f, bPillar, right - carW * 0.05f, bPillar, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(176, 196, 220)
        val handleW = carW * 0.09f
        val hFrontY = doorTop + (bPillar - doorTop) * 0.68f
        val hRearY = bPillar + (doorBottom - bPillar) * 0.68f
        for (hy in floatArrayOf(hFrontY, hRearY)) {
            canvas.drawRoundRect(left + carW * 0.075f, hy,
                left + carW * 0.075f + handleW, hy + dp(2.6f), dp(1.2f), dp(1.2f), paint)
            canvas.drawRoundRect(right - carW * 0.075f - handleW, hy,
                right - carW * 0.075f, hy + dp(2.6f), dp(1.2f), dp(1.2f), paint)
        }

        // ── 四窗状态色条（逐窗上色：左前 / 右前 / 左后 / 右后）──
        val winArr = visual.windows
        val barW = carW * 0.085f
        val barH = (doorBottom - doorTop) * 0.34f
        val frontY = doorTop + dp(2.5f)
        val rearY = bPillar + dp(3f)
        val winBars = floatArrayOf(
            left + carW * 0.025f, frontY,                    // 左前
            right - carW * 0.025f - barW, frontY,            // 右前
            left + carW * 0.025f, rearY,                     // 左后
            right - carW * 0.025f - barW, rearY              // 右后
        )
        for (i in 0..3) {
            val bx = winBars[i * 2]
            val by = winBars[i * 2 + 1]
            // 白色描边衬托，让状态色条在浅色车身上更醒目
            paint.color = Color.WHITE
            canvas.drawRoundRect(bx - dp(1.2f), by - dp(1.2f),
                bx + barW + dp(1.2f), by + barH + dp(1.2f), dp(3.4f), dp(3.4f), paint)
            paint.color = when (winArr?.getOrNull(i)) {
                1 -> ok      // 已关闭
                null -> idle // 无判据
                else -> warn // 未关 / 透气档
            }
            canvas.drawRoundRect(bx, by, bx + barW, by + barH, dp(2.6f), dp(2.6f), paint)
        }

        // ── 四门逐门小锁点（色条内侧、与对应车窗同高：外条=窗，内点=门锁）──
        val lockArr = visual.doorLocks
        val dotR = min(dp(4.2f), carW * 0.05f)
        val doorLockXs = floatArrayOf(
            left + carW * 0.195f,  // 左前
            right - carW * 0.195f, // 右前
            left + carW * 0.195f,  // 左后
            right - carW * 0.195f  // 右后
        )
        val doorLockYs = floatArrayOf(
            frontY + barH * 0.42f,
            frontY + barH * 0.42f,
            rearY + barH * 0.42f,
            rearY + barH * 0.42f
        )
        for (i in 0..3) {
            val lx = doorLockXs[i]
            val ly = doorLockYs[i]
            val st = lockArr?.getOrNull(i)
            paint.color = Color.WHITE
            canvas.drawCircle(lx, ly, dotR + dp(1.2f), paint)
            paint.color = when (st) {
                2 -> ok      // 已上锁
                null -> idle // 无判据
                else -> warn // 未上锁
            }
            canvas.drawCircle(lx, ly, dotR, paint)
            drawLock(canvas, lx, ly, dotR * 1.5f, Color.WHITE, st != 2)
        }

        // ── 尾门状态条 ──
        val trunk = visual.trunkLid
        val trunkW = carW * 0.44f
        val trunkY = bottom - dp(6f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(cx - trunkW / 2f - dp(1.2f), trunkY - dp(1.2f),
            cx + trunkW / 2f + dp(1.2f), trunkY + dp(5f), dp(2.8f), dp(2.8f), paint)
        paint.color = when {
            trunk == null -> idle
            trunk == 0 -> ok
            else -> warn
        }
        canvas.drawRoundRect(cx - trunkW / 2f, trunkY,
            cx + trunkW / 2f, trunkY + dp(3.8f), dp(1.9f), dp(1.9f), paint)

        // ── 中央锁徽章 ──
        val badgeColor = when (visual.lockState) {
            true -> ok
            false -> warn
            null -> Color.rgb(142, 142, 147)
        }
        val badgeR = min(dp(13.5f), carW * 0.19f)
        val badgeCy = roofTop + (roofBottom - roofTop) * 0.44f
        paint.color = Color.WHITE
        canvas.drawCircle(cx, badgeCy, badgeR + dp(2.2f), paint)
        paint.color = badgeColor
        canvas.drawCircle(cx, badgeCy, badgeR, paint)
        drawLock(canvas, cx, badgeCy, badgeR * 1.55f, Color.WHITE, visual.lockState == false)

        // ── 四轮胎压气泡（左前 / 右前 / 左后 / 右后）──
        val kpa = visual.tireKpa
        val st = visual.tireStatus
        if (kpa != null) {
            val bubbleW = min(dp(52f), (left - carW * 0.14f - dp(6f)).coerceAtLeast(dp(38f)))
            val bubbleH = dp(28f)
            val ys = floatArrayOf(
                wheelFrontY + wheelH / 2f - bubbleH / 2f,
                wheelFrontY + wheelH / 2f - bubbleH / 2f,
                wheelRearY + wheelH / 2f - bubbleH / 2f,
                wheelRearY + wheelH / 2f - bubbleH / 2f
            )
            val xs = floatArrayOf(
                left - carW * 0.14f - bubbleW, // 左前
                right + carW * 0.14f,          // 右前
                left - carW * 0.14f - bubbleW, // 左后
                right + carW * 0.14f           // 右后
            )
            for (i in 0..3) {
                val v = kpa.getOrNull(i)
                if (v == null || v <= 0) continue
                val abnormal = (st?.getOrNull(i)?.let { it != 0 } == true) || v < 180 || v > 340
                paint.color = if (abnormal) Color.rgb(255, 241, 240) else Color.WHITE
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(xs[i], ys[i], xs[i] + bubbleW, ys[i] + bubbleH, dp(8f), dp(8f), paint)
                paint.color = if (abnormal) danger else Color.rgb(214, 228, 245)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.2f)
                canvas.drawRoundRect(xs[i], ys[i], xs[i] + bubbleW, ys[i] + bubbleH, dp(8f), dp(8f), paint)
                paint.style = Paint.Style.FILL
                paint.color = if (abnormal) danger else txt
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = dp(13f)
                val text = if (abnormal) "!$v" else "$v"
                val fm = paint.fontMetrics
                val baseline = ys[i] + bubbleH / 2f - (fm.ascent + fm.descent) / 2f
                canvas.drawText(text, xs[i] + bubbleW / 2f, baseline, paint)
            }
            paint.color = Color.rgb(134, 134, 139)
            paint.textSize = dp(10f)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("胎压 kPa", cx, bottom + dp(14f), paint)
        }
    }

    /** 中央锁形：closed=false 时锁梁微抬，配合橙色表示未上锁。 */
    private fun drawLock(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int, open: Boolean) {
        val bodyW = size * 0.72f
        val bodyH = size * 0.52f
        val bx = cx - bodyW / 2f
        val by = cy - bodyH / 2f + size * 0.14f
        paint.color = color
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(bx, by, bx + bodyW, by + bodyH,
            min(dp(1.8f), size * 0.25f), min(dp(1.8f), size * 0.25f), paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = min(dp(2f), size * 0.2f)
        val arcR = size * 0.24f
        val arcCy = by - (if (open) size * 0.10f else 0f)
        val arcCx = cx + (if (open) size * 0.08f else 0f)
        val rect = RectF(arcCx - arcR, arcCy - arcR, arcCx + arcR, arcCy + arcR)
        val path = Path()
        path.addArc(rect, 180f, 180f)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL

        // 锁孔
        paint.color = Color.rgb(230, 234, 240)
        canvas.drawCircle(cx, by + bodyH * 0.48f, min(dp(1.6f), size * 0.11f), paint)
        paint.color = color
    }
}
