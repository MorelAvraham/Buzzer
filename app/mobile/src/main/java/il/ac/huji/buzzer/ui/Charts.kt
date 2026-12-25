package il.ac.huji.buzzer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import il.ac.huji.buzzer.analysis.BallPath
import il.ac.huji.buzzer.ui.theme.Court
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/** A time on the graph worth pointing at. */
data class Mark(val atSeconds: Double, val label: String? = null, val strong: Boolean = false)

/** A round number at or above [peak], so the graph does not rescale with every sample. */
fun niceTop(peak: Float): Float = max(600f, (ceil(peak / 300f) * 300f))

/**
 * The turning speed of the hand over time. [bins] cover [seconds] from [fromSecond], evenly.
 * With [seconds] marks on the bottom, or "now" on the right for the live graph.
 */
@Composable
fun SpeedChart(
    bins: List<Float>,
    fromSecond: Double,
    seconds: Double,
    modifier: Modifier = Modifier,
    marks: List<Mark> = emptyList(),
    top: Float = niceTop(bins.maxOrNull() ?: 0f),
    live: Boolean = false,
    height: Dp = 180.dp,
    description: String,
) {
    val c = Court.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val bottom = size.height - 22.dp.toPx()
        val roof = 18.dp.toPx()
        fun y(v: Float) = bottom - (v / top).coerceIn(0f, 1f) * (bottom - roof)
        fun x(s: Double) = ((s - fromSecond) / seconds * size.width).toFloat()

        for (v in listOf(0f, top / 2, top)) {
            drawLine(c.edge, Offset(0f, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            if (v > 0) label(measurer, "${v.toInt()} °/s", small, c.muted, 0f, y(v) + 2.dp.toPx())
        }
        if (live) {
            label(measurer, "${seconds.toInt()} s ago", small, c.muted, 0f, bottom + 5.dp.toPx())
            label(measurer, "now", small, c.muted, size.width, bottom + 5.dp.toPx(), alignX = 1f)
        } else {
            val step = tickStep(seconds)
            var s = ceil(fromSecond / step) * step
            while (s <= fromSecond + seconds + 1e-6) {
                val align = if (x(s) < 12.dp.toPx()) 0f else if (x(s) > size.width - 16.dp.toPx()) 1f else 0.5f
                label(measurer, tickText(s, step), small, c.muted, x(s), bottom + 5.dp.toPx(), alignX = align)
                s += step
            }
        }
        for (m in marks) {
            val color = if (m.strong) c.chalk else c.muted
            drawLine(
                color, Offset(x(m.atSeconds), roof), Offset(x(m.atSeconds), bottom),
                if (m.strong) 2.dp.toPx() else 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
            )
            m.label?.let {
                val align = if (x(m.atSeconds) < 24.dp.toPx()) 0f else if (x(m.atSeconds) > size.width - 24.dp.toPx()) 1f else 0.5f
                label(measurer, it, small, color, x(m.atSeconds), 0f, alignX = align)
            }
        }
        if (bins.size > 1) {
            val line = Path()
            bins.forEachIndexed { i, v ->
                val px = i * size.width / (bins.size - 1)
                if (i == 0) line.moveTo(px, y(v)) else line.lineTo(px, y(v))
            }
            val area = Path().apply {
                addPath(line)
                lineTo(size.width, bottom)
                lineTo(0f, bottom)
                close()
            }
            drawPath(area, c.ball.copy(alpha = 0.16f))
            drawPath(line, c.ball, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private fun tickStep(seconds: Double): Double =
    listOf(0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 30.0, 60.0, 120.0, 300.0).firstOrNull { seconds / it <= 7 } ?: 600.0

private fun tickText(s: Double, step: Double): String = when {
    step < 1 -> String.format(Locale.ROOT, "%.1f s", s + 0.0)
    step < 60 -> "${Math.round(s)} s"
    else -> "${Math.round(s / 60)} min"
}

/** The flight of the ball from the side, with the real height of the rim. All in metres, one scale. */
@Composable
fun ArcChart(
    path: BallPath,
    made: Boolean?,
    modifier: Modifier = Modifier,
    releaseHeightM: Double? = null,
    height: Dp = 230.dp,
) {
    val c = Court.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall
    val strong = MaterialTheme.typography.titleSmall
    val release = path.points.first()
    val apex = path.points.maxBy { it.y }
    // The analysis smooths the path, so its height is better than one point of one frame.
    val releaseHeight = releaseHeightM ?: release.y
    val text = String.format(
        Locale.ROOT, "Path of the ball. Released at %.2f metres, highest point %.2f metres.", releaseHeight, apex.y,
    )
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = text }) {
        val left = -1.0
        val right = max(path.rimX, path.points.maxOf { it.x }) + 0.7
        val floorY = size.height - 6.dp.toPx()
        val scale = minOf(size.width / (right - left), (floorY - 26.dp.toPx()) / max(apex.y, 3.95)).toFloat()
        val shift = (size.width - (right - left) * scale).toFloat() / 2
        fun at(x: Double, y: Double) = Offset(shift + ((x - left) * scale).toFloat(), floorY - (y * scale).toFloat())

        drawLine(c.muted, Offset(0f, floorY), Offset(size.width, floorY), 2.dp.toPx())
        // Post and backboard, at their real size: the board is 1.05 m high and starts 2.9 m above the floor.
        val board = path.rimX + 0.38
        drawLine(c.edge, at(board + 0.35, 0.0), at(board + 0.35, 3.3), 5.dp.toPx())
        drawLine(c.edge, at(board + 0.35, 3.3), at(board, 3.3), 4.dp.toPx())
        drawLine(c.chalk, at(board, 2.9), at(board, 3.95), 4.dp.toPx(), StrokeCap.Round)
        val rim = BallPath.RIM_HEIGHT_M
        drawLine(c.chalk, at(path.rimX - 0.225, rim), at(path.rimX + 0.225, rim), 4.dp.toPx(), StrokeCap.Round)
        val net = Path().apply {
            for ((a, b) in listOf(-0.2 to -0.1, -0.07 to -0.03, 0.07 to 0.03, 0.2 to 0.1)) {
                moveTo(at(path.rimX + a, rim).x, at(path.rimX + a, rim).y)
                lineTo(at(path.rimX + b, rim - 0.4).x, at(path.rimX + b, rim - 0.4).y)
            }
        }
        drawPath(net, c.muted, style = Stroke(1.dp.toPx()))

        // Release height, drawn as a measurement from the floor.
        val rx = -0.42
        drawLine(c.muted, at(rx, 0.0), at(rx, release.y), 1.5.dp.toPx())
        for (yy in listOf(0.0, release.y)) drawLine(c.muted, at(rx - 0.1, yy), at(rx + 0.1, yy), 1.5.dp.toPx())
        drawLine(
            c.muted, at(rx, release.y), at(0.0, release.y), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        label(measurer, String.format(Locale.ROOT, "%.2f m", releaseHeight), strong, c.chalk, at(rx, 0.0).x + 7.dp.toPx(), at(0.0, release.y / 2).y - 10.dp.toPx())

        val flight = Path()
        path.points.forEachIndexed { i, q -> at(q.x, q.y).let { if (i == 0) flight.moveTo(it.x, it.y) else flight.lineTo(it.x, it.y) } }
        drawPath(flight, c.ball, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        ball(at(release.x, release.y), max(0.12f * scale, 6.dp.toPx()), c.ball, c.onBall)
        val end = path.points.last()
        if (made != true) drawCircle(c.ball, 4.dp.toPx(), at(end.x, end.y), style = Stroke(2.dp.toPx()))
        drawCircle(c.ball, 3.5.dp.toPx(), at(apex.x, apex.y))
        label(measurer, String.format(Locale.ROOT, "highest %.2f m", apex.y), small, c.muted, at(apex.x, apex.y).x, at(apex.x, apex.y).y - 20.dp.toPx(), alignX = 0.5f)
        label(measurer, "rim 3.05 m", small, c.muted, at(path.rimX - 0.35, rim).x, at(path.rimX, rim - 0.55).y, alignX = 1f)
    }
}

fun DrawScope.ball(center: Offset, r: Float, color: Color, seam: Color) {
    drawCircle(color, r, center)
    val s = Stroke(max(1f, r * 0.12f))
    drawLine(seam, center - Offset(r, 0f), center + Offset(r, 0f), s.width)
    drawLine(seam, center - Offset(0f, r), center + Offset(0f, r), s.width)
    // Two seams that bend towards the middle.
    for (side in listOf(-1f, 1f)) {
        val p = Path().apply {
            moveTo(center.x + side * r * 0.72f, center.y - r * 0.69f)
            quadraticTo(center.x + side * r * 0.2f, center.y, center.x + side * r * 0.72f, center.y + r * 0.69f)
        }
        drawPath(p, seam, style = s)
    }
}

/** Draws [text] with its top at [y]. [alignX] is 0 to start at [x], 0.5 to centre on it and 1 to end at it. */
private fun DrawScope.label(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    color: Color,
    x: Float,
    y: Float,
    alignX: Float = 0f,
) {
    val m = measurer.measure(text, style.copy(color = color))
    drawText(m, topLeft = Offset(x - m.size.width * alignX, y))
}

/** The shooting arm with the three sensor points. The hand is the only one used in stage 1. */
@Composable
fun ArmDiagram(connected: Boolean, live: Boolean, scanning: Boolean, modifier: Modifier = Modifier, height: Dp = 220.dp) {
    val c = Court.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium
    val rings = scanRings(scanning)
    val text = "Drawing of the shooting arm. " + if (connected) "The hand sensor is connected." else "The hand sensor is not connected."
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = text }) {
        val u = size.height / 220f
        val dx = (size.width - 326 * u) / 2
        fun p(x: Float, y: Float) = Offset(dx + x * u, y * u)
        val shoulder = p(36f, 196f)
        val elbow = p(186f, 172f)
        val wrist = p(216f, 74f)
        val hand = p(196f, 46f)
        val skin = c.raised
        drawLine(skin, shoulder, elbow, 42 * u, StrokeCap.Round)
        drawLine(skin, elbow, wrist, 34 * u, StrokeCap.Round)
        drawLine(skin, wrist, hand, 26 * u, StrokeCap.Round)
        ball(p(166f, 20f), 22 * u, c.ball, c.onBall)
        val cable = Path().apply {
            moveTo(p(100f, 185f).x, p(100f, 185f).y)
            lineTo(elbow.x, elbow.y)
            lineTo(wrist.x, wrist.y)
            lineTo(hand.x, hand.y)
        }
        drawPath(cable, if (connected) c.chalk else c.muted, style = Stroke(2 * u, pathEffect = if (connected) null else PathEffect.dashPathEffect(floatArrayOf(6 * u, 5 * u))))
        // Board on the upper arm.
        val b = p(100f, 185.5f)
        drawRoundRect(if (connected) c.chalk else c.muted, b - Offset(15 * u, 9 * u), Size(30 * u, 18 * u), CornerRadius(3 * u))
        // Sensors that come in stage 2: outlined only.
        for (q in listOf(p(148f, 178f), p(203f, 116f))) {
            drawCircle(skin, 8 * u, q)
            drawCircle(c.muted, 8 * u, q, style = Stroke(2 * u))
        }
        for (r in rings) drawCircle(c.chalk.copy(alpha = (1 - r) * 0.8f), (14 + 40 * r) * u, hand, style = Stroke(2 * u))
        val color = if (connected) c.good else c.muted
        if (live) drawCircle(c.good.copy(alpha = 0.25f), 20 * u, hand)
        drawCircle(c.floor, 12 * u, hand)
        drawCircle(color, 10 * u, hand)

        val lx = p(252f, 0f).x
        fun tag(q: Offset, y: Float, t: String, col: Color, later: Boolean = true) {
            val e = Offset(lx, y * u)
            drawLine(c.edge, q + Offset(14 * u, 0f), e - Offset(4 * u, 0f), 1.5f * u)
            label(measurer, t, small, col, lx, e.y - 9.dp.toPx())
            if (later) label(measurer, "stage 2", small, col, lx, e.y + 7.dp.toPx())
        }
        tag(hand, 46f, "Hand", if (connected) c.good else c.chalk, later = false)
        tag(p(203f, 116f), 116f, "Forearm", c.muted)
        tag(p(186f, 176f), 176f, "Upper arm", c.muted)
    }
}
