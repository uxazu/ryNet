package dev.yzewe.rynet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.hypot

private val Decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

@Composable
fun LogoMark(color: Color, modifier: Modifier = Modifier) {
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(1100, easing = Decelerate)) }
    val path = remember { Path() }
    val xs = remember { FloatArray(LogoPoints.N) }
    val ys = remember { FloatArray(LogoPoints.N) }
    Canvas(modifier) {
        val n = (LogoPoints.N * drawn.value).toInt()
        if (n < 2) return@Canvas
        val h = size.minDimension / (1 + LogoPoints.stroke)
        for (i in 0 until n) {
            xs[i] = center.x + LogoPoints.x[i] * h
            ys[i] = center.y + LogoPoints.y[i] * h
        }
        path.smoothOpen(xs, ys, n)
        drawPath(path, color, style = Stroke(LogoPoints.stroke * h, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun Path.addSmooth(x: FloatArray, y: FloatArray, n: Int) {
    moveTo(x[0], y[0])
    for (i in 1 until n - 1) quadraticTo(x[i], y[i], (x[i] + x[i + 1]) / 2, (y[i] + y[i + 1]) / 2)
    lineTo(x[n - 1], y[n - 1])
}

private val LOGO = floatArrayOf(
    310.3f, 540.6f,
    321.7f, 539.8f, 333.2f, 539f, 344.7f, 538.2f,
    391f, 535f, 433f, 565.1f, 444.9f, 610f,
    456.8f, 654.8f, 435.1f, 701.8f, 393.3f, 721.8f,
    384.3f, 726.1f, 375.4f, 730.4f, 366.5f, 734.7f,
    337.4f, 748.6f, 321.8f, 780.8f, 329f, 812.3f,
    336.1f, 843.7f, 364.1f, 866f, 396.3f, 866f,
    467.7f, 866f, 539f, 866f, 610.4f, 866f,
    657.2f, 866f, 699.5f, 838.2f, 718.1f, 795.3f,
    736.7f, 752.3f, 728f, 702.4f, 696f, 668.3f,
    691.4f, 663.4f, 686.8f, 658.5f, 682.2f, 653.5f,
    657.2f, 626.9f, 653.6f, 586.6f, 673.5f, 555.9f,
    678f, 549.1f, 682.4f, 542.2f, 686.9f, 535.4f,
    736.3f, 459.2f, 731.4f, 360f, 674.7f, 289.1f,
    618f, 218.2f, 522.2f, 191.6f, 437.1f, 223.1f,
    352f, 254.7f, 296.6f, 337.2f, 299.8f, 428f,
)

private object LogoPoints {
    const val N = 360
    val x = FloatArray(N)
    val y = FloatArray(N)
    val stroke: Float

    init {
        val steps = 48
        val segs = (LOGO.size - 2) / 6
        val m = segs * steps + 1
        val dx = FloatArray(m).also { it[0] = LOGO[0] }
        val dy = FloatArray(m).also { it[0] = LOGO[1] }
        for (sg in 0 until segs) {
            val o = 2 + sg * 6
            for (j in 1..steps) {
                val t = j / steps.toFloat()
                val u = 1 - t
                val a = u * u * u
                val b = 3 * u * u * t
                val c = 3 * u * t * t
                val d = t * t * t
                dx[sg * steps + j] = a * LOGO[o - 2] + b * LOGO[o] + c * LOGO[o + 2] + d * LOGO[o + 4]
                dy[sg * steps + j] = a * LOGO[o - 1] + b * LOGO[o + 1] + c * LOGO[o + 3] + d * LOGO[o + 5]
            }
        }
        val len = FloatArray(m)
        for (k in 1 until m) len[k] = len[k - 1] + hypot(dx[k] - dx[k - 1], dy[k] - dy[k - 1])
        val h = dy.max() - dy.min()
        var k = 0
        for (i in 0 until N) {
            val at = len[m - 1] * i / (N - 1)
            while (k < m - 2 && len[k + 1] < at) k++
            val f = ((at - len[k]) / (len[k + 1] - len[k])).coerceIn(0f, 1f)
            x[i] = (dx[k] + (dx[k + 1] - dx[k]) * f - 512f) / h
            y[i] = (dy[k] + (dy[k + 1] - dy[k]) * f - 538f) / h
        }
        stroke = 68f / h
    }
}

private fun Path.smoothOpen(x: FloatArray, y: FloatArray, n: Int) {
    reset()
    if (n >= 2) addSmooth(x, y, n)
}
