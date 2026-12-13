package id.vamos.agent

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Vector icons drawn on Canvas — never font glyphs, so no tofu boxes. */

@Composable
fun PowerIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.11f
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(size.width * 0.18f, size.height * 0.22f),
            size = Size(size.width * 0.64f, size.height * 0.64f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2, size.height * 0.08f),
            end = Offset(size.width / 2, size.height * 0.46f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun BoltIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.56f, 0f)
            lineTo(size.width * 0.16f, size.height * 0.58f)
            lineTo(size.width * 0.44f, size.height * 0.58f)
            lineTo(size.width * 0.36f, size.height)
            lineTo(size.width * 0.86f, size.height * 0.40f)
            lineTo(size.width * 0.56f, size.height * 0.40f)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
fun CheckIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.16f
        drawLine(color, Offset(size.width * 0.12f, size.height * 0.55f),
            Offset(size.width * 0.40f, size.height * 0.82f), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width * 0.40f, size.height * 0.82f),
            Offset(size.width * 0.90f, size.height * 0.20f), stroke, StrokeCap.Round)
    }
}

enum class TabIconKind { GRID, CHAT, PULSE, SHIELD, GEAR }

@Composable
fun TabIcon(kind: TabIconKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = size.minDimension * 0.10f
        when (kind) {
            TabIconKind.GRID -> {
                val cell = w * 0.38f
                val gap = w * 0.12f
                val r = CornerRadius(w * 0.08f, w * 0.08f)
                listOf(0f to 0f, (cell + gap) to 0f, 0f to (cell + gap),
                    (cell + gap) to (cell + gap)).forEach { (x, y) ->
                    drawRoundRect(color, Offset(x, y), Size(cell, cell), r)
                }
            }
            TabIconKind.CHAT -> {
                drawRoundRect(
                    color, Offset(w * 0.06f, h * 0.10f),
                    Size(w * 0.88f, h * 0.62f),
                    CornerRadius(w * 0.18f, w * 0.18f),
                    style = Stroke(stroke),
                )
                val tail = Path().apply {
                    moveTo(w * 0.28f, h * 0.72f)
                    lineTo(w * 0.28f, h * 0.96f)
                    lineTo(w * 0.55f, h * 0.72f)
                }
                drawPath(tail, color, style = Stroke(stroke, cap = StrokeCap.Round))
                listOf(0.32f, 0.50f, 0.68f).forEach { fx ->
                    drawCircle(color, w * 0.055f, Offset(w * fx, h * 0.41f))
                }
            }
            TabIconKind.PULSE -> {
                val path = Path().apply {
                    moveTo(w * 0.04f, h * 0.55f)
                    lineTo(w * 0.32f, h * 0.55f)
                    lineTo(w * 0.46f, h * 0.18f)
                    lineTo(w * 0.62f, h * 0.88f)
                    lineTo(w * 0.74f, h * 0.55f)
                    lineTo(w * 0.96f, h * 0.55f)
                }
                drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            TabIconKind.SHIELD -> {
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.04f)
                    lineTo(w * 0.88f, h * 0.16f)
                    lineTo(w * 0.88f, h * 0.48f)
                    cubicTo(w * 0.88f, h * 0.76f, w * 0.70f, h * 0.90f,
                        w * 0.50f, h * 0.98f)
                    cubicTo(w * 0.30f, h * 0.90f, w * 0.12f, h * 0.76f,
                        w * 0.12f, h * 0.48f)
                    lineTo(w * 0.12f, h * 0.16f)
                    close()
                }
                drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
                drawLine(color, Offset(w * 0.36f, h * 0.50f),
                    Offset(w * 0.47f, h * 0.62f), stroke, StrokeCap.Round)
                drawLine(color, Offset(w * 0.47f, h * 0.62f),
                    Offset(w * 0.66f, h * 0.36f), stroke, StrokeCap.Round)
            }
            TabIconKind.GEAR -> {
                drawCircle(color, w * 0.20f, Offset(w / 2, h / 2),
                    style = Stroke(stroke))
                for (i in 0 until 8) {
                    val angle = Math.toRadians(i * 45.0)
                    val inner = w * 0.32f
                    val outer = w * 0.46f
                    drawLine(
                        color,
                        Offset(w / 2 + (inner * Math.cos(angle)).toFloat(),
                            h / 2 + (inner * Math.sin(angle)).toFloat()),
                        Offset(w / 2 + (outer * Math.cos(angle)).toFloat(),
                            h / 2 + (outer * Math.sin(angle)).toFloat()),
                        stroke * 1.5f, StrokeCap.Round,
                    )
                }
            }
        }
    }
}
