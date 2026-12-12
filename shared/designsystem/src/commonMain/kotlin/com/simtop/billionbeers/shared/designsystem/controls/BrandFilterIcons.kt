package com.simtop.billionbeers.shared.designsystem.controls

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

// Outline artwork on a 24-unit grid. The enclosing controls supply accessible labels.
@Suppress("MagicNumber")
private fun outline(name: String, draw: PathBuilder.() -> Unit) =
  ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .apply {
      path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
      ) {
        draw()
      }
    }
    .build()

@Suppress("MagicNumber")
val FilterIcon =
  outline("Filter") {
    moveTo(3f, 6f)
    horizontalLineTo(21f)
    moveTo(6f, 12f)
    horizontalLineTo(18f)
    moveTo(10f, 18f)
    horizontalLineTo(14f)
  }

@Suppress("MagicNumber")
val RenameIcon =
  outline("Rename") {
    moveTo(4f, 16f)
    lineTo(16.5f, 3.5f)
    lineTo(20.5f, 7.5f)
    lineTo(8f, 20f)
    lineTo(3f, 21f)
    close()
    moveTo(14f, 6f)
    lineTo(18f, 10f)
    moveTo(13f, 21f)
    horizontalLineTo(21f)
  }

@Suppress("MagicNumber")
val DeleteIcon =
  outline("Delete") {
    moveTo(3f, 6f)
    horizontalLineTo(21f)
    moveTo(9f, 6f)
    verticalLineTo(3f)
    horizontalLineTo(15f)
    verticalLineTo(6f)
    moveTo(5.5f, 6f)
    lineTo(7f, 21f)
    horizontalLineTo(17f)
    lineTo(18.5f, 6f)
    moveTo(10f, 10f)
    verticalLineTo(17f)
    moveTo(14f, 10f)
    verticalLineTo(17f)
  }
