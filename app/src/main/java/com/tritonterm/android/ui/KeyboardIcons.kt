package com.tritonterm.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal object KeyboardIcons {
    private fun outline(name: String, draw: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw
            )
        }.build()

    val Shift = outline("Shift") {
        moveTo(12f, 3f); lineTo(22f, 13f); horizontalLineTo(17f)
        verticalLineTo(21f); horizontalLineTo(7f); verticalLineTo(13f)
        horizontalLineTo(2f); close()
    }

    val Backspace = outline("Backspace") {
        moveTo(2f, 12f); lineTo(8f, 5f); horizontalLineTo(20f)
        quadTo(22f, 5f, 22f, 7f); verticalLineTo(17f)
        quadTo(22f, 19f, 20f, 19f); horizontalLineTo(8f); close()
        moveTo(11f, 9f); lineTo(17f, 15f)
        moveTo(11f, 15f); lineTo(17f, 9f)
    }
}
