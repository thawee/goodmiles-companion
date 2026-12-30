package io.github.thawee.goodmiles.companion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Crisp lightweight vector icons for navigation tabs and pairing buttons (zero external icon-pack bloat). */
@Composable
fun CabinTabIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current,
) = Canvas(modifier) {
    val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val path =
        Path().apply {
            moveTo(size.width * 0.14f, size.height * 0.48f)
            lineTo(size.width * 0.50f, size.height * 0.16f)
            lineTo(size.width * 0.86f, size.height * 0.48f)
            moveTo(size.width * 0.24f, size.height * 0.44f)
            lineTo(size.width * 0.24f, size.height * 0.84f)
            lineTo(size.width * 0.76f, size.height * 0.84f)
            lineTo(size.width * 0.76f, size.height * 0.44f)
        }
    drawPath(path, tint, style = s)
    drawCircle(tint, radius = size.minDimension * 0.09f, center = Offset(size.width * 0.50f, size.height * 0.62f))
}

@Composable
fun LevelerTabIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current,
) = Canvas(modifier) {
    val stroke = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round)
    val r = size.minDimension * 0.40f
    val c = Offset(size.width / 2f, size.height / 2f)
    drawCircle(tint, radius = r, center = c, style = stroke)
    drawLine(tint, Offset(c.x - r, c.y), Offset(c.x + r, c.y), strokeWidth = stroke.width * 0.7f)
    drawLine(tint, Offset(c.x, c.y - r), Offset(c.x, c.y + r), strokeWidth = stroke.width * 0.7f)
    drawCircle(tint, radius = size.minDimension * 0.13f, center = c)
}

@Composable
fun TripTabIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current,
) = Canvas(modifier) {
    val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val w = size.width
    val h = size.height
    drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.34f), style = s)
    val pin =
        Path().apply {
            moveTo(w * 0.22f, h * 0.38f)
            cubicTo(w * 0.22f, h * 0.12f, w * 0.78f, h * 0.12f, w * 0.78f, h * 0.38f)
            cubicTo(w * 0.78f, h * 0.62f, w * 0.50f, h * 0.88f, w * 0.50f, h * 0.88f)
            cubicTo(w * 0.50f, h * 0.88f, w * 0.22f, h * 0.62f, w * 0.22f, h * 0.38f)
        }
    drawPath(pin, tint, style = s)
}

@Composable
fun VanTabIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current,
) = Canvas(modifier) {
    val s = Stroke(width = size.minDimension * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val w = size.width
    val h = size.height
    drawRoundRect(
        color = tint,
        topLeft = Offset(w * 0.12f, h * 0.24f),
        size = Size(w * 0.76f, h * 0.44f),
        cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
        style = s,
    )
    drawLine(tint, Offset(w * 0.14f, h * 0.48f), Offset(w * 0.86f, h * 0.48f), strokeWidth = s.width * 0.8f)
    drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.30f, h * 0.74f), style = s)
    drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.70f, h * 0.74f), style = s)
}

@Composable
fun QrScanIcon(
    size: Dp = 18.dp,
    tint: Color = LocalContentColor.current,
) = Canvas(Modifier.size(size)) {
    val s = Stroke(width = this.size.minDimension * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val w = this.size.width
    val h = this.size.height
    val c = w * 0.26f
    // Four scan corner brackets
    drawLine(tint, Offset(w * 0.12f, h * 0.12f), Offset(w * 0.12f + c, h * 0.12f), s.width)
    drawLine(tint, Offset(w * 0.12f, h * 0.12f), Offset(w * 0.12f, h * 0.12f + c), s.width)
    drawLine(tint, Offset(w * 0.88f, h * 0.12f), Offset(w * 0.88f - c, h * 0.12f), s.width)
    drawLine(tint, Offset(w * 0.88f, h * 0.12f), Offset(w * 0.88f, h * 0.12f + c), s.width)
    drawLine(tint, Offset(w * 0.12f, h * 0.88f), Offset(w * 0.12f + c, h * 0.88f), s.width)
    drawLine(tint, Offset(w * 0.12f, h * 0.88f), Offset(w * 0.12f, h * 0.88f - c), s.width)
    drawLine(tint, Offset(w * 0.88f, h * 0.88f), Offset(w * 0.88f - c, h * 0.88f), s.width)
    drawLine(tint, Offset(w * 0.88f, h * 0.88f), Offset(w * 0.88f, h * 0.88f - c), s.width)
    // Center scan line
    drawLine(tint, Offset(w * 0.24f, h * 0.50f), Offset(w * 0.76f, h * 0.50f), s.width * 0.9f)
}
