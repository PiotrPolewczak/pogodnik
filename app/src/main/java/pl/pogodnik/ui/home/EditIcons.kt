package pl.pogodnik.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ikony paska edycji kafelków, rysowane we własnym kodzie (projekt nie dołącza biblioteki ikon Material),
 * w powszechnie znanych formach: kropki uchwytu, strzałki rozsuwania/zsuwania, przekreślone oko.
 */
enum class EditIcon { DRAG, WIDEN, NARROW, TALLER, SHORTER, HIDE }

@Composable
fun EditIconGlyph(icon: EditIcon, color: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    Canvas(modifier.size(size)) {
        val stroke = 2.dp.toPx()
        when (icon) {
            EditIcon.DRAG -> dragDots(color)
            EditIcon.WIDEN -> arrows(color, stroke, outward = true)
            EditIcon.NARROW -> arrows(color, stroke, outward = false)
            EditIcon.TALLER -> rotate(90f) { arrows(color, stroke, outward = true) }
            EditIcon.SHORTER -> rotate(90f) { arrows(color, stroke, outward = false) }
            EditIcon.HIDE -> eyeOff(color, stroke)
        }
    }
}

/** 2×3 kropki — znany „uchwyt do przeciągania”. */
private fun DrawScope.dragDots(color: Color) {
    val r = size.minDimension * 0.08f
    listOf(0.38f, 0.62f).forEach { x ->
        listOf(0.25f, 0.5f, 0.75f).forEach { y -> drawCircle(color, r, Offset(size.width * x, size.height * y)) }
    }
}

/**
 * Pozioma kreska środkowa i dwie strzałki: na zewnątrz (←|→, „poszerz”) albo do środka (→|←, „zwęź”).
 * Obrót o 90° daje wersję pionową (wyższy/niższy).
 */
private fun DrawScope.arrows(color: Color, stroke: Float, outward: Boolean) {
    val w = size.width
    val h = size.height
    val cy = h / 2
    val head = w * 0.16f
    // Kreska środkowa (krawędź kafelka).
    drawLine(color, Offset(w / 2, h * 0.2f), Offset(w / 2, h * 0.8f), stroke, StrokeCap.Round)
    listOf(-1f, 1f).forEach { side ->
        val inner = w / 2 + side * w * 0.12f
        val outer = w / 2 + side * w * 0.46f
        drawLine(color, Offset(inner, cy), Offset(outer, cy), stroke, StrokeCap.Round)
        val tip = if (outward) outer else inner
        val back = tip + (if (outward) -side else side) * head
        val path = Path().apply {
            moveTo(back, cy - head)
            lineTo(tip, cy)
            lineTo(back, cy + head)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Oko z ukośnym przekreśleniem — „ukryj”. */
private fun DrawScope.eyeOff(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    val eye = Path().apply {
        moveTo(w * 0.06f, h * 0.5f)
        quadraticTo(w * 0.5f, h * 0.02f, w * 0.94f, h * 0.5f)
        quadraticTo(w * 0.5f, h * 0.98f, w * 0.06f, h * 0.5f)
        close()
    }
    drawPath(eye, color, style = Stroke(stroke, join = StrokeJoin.Round))
    drawCircle(color, radius = w * 0.13f, center = Offset(w / 2, h / 2), style = Stroke(stroke))
    drawLine(color, Offset(w * 0.12f, h * 0.88f), Offset(w * 0.88f, h * 0.12f), stroke, StrokeCap.Round)
}
