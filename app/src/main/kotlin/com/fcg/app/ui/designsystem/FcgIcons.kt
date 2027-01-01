package com.fcg.app.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Original FCG icon set (P2.0 §10.1): 24 dp grid, 1.75 dp round stroke, simple geometric forms
 * drawn for this project. No icons are copied from Material Symbols, references or third parties.
 */
object FcgIcons {
    private fun strokeIcon(name: String, draw: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "Fcg.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                draw()
            }
        }.build()

    private fun filledIcon(name: String, draw: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "Fcg.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
            ) {
                draw()
            }
        }.build()

    private fun androidx.compose.ui.graphics.vector.PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, true, true, cx, cy + r)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        arcTo(r, r, 0f, true, true, cx, cy - r)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        close()
    }

    private fun androidx.compose.ui.graphics.vector.PathBuilder.roundedRect(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        radius: Float,
    ) {
        moveTo(x + radius, y)
        lineTo(x + width - radius, y)
        quadTo(x + width, y, x + width, y + radius)
        lineTo(x + width, y + height - radius)
        quadTo(x + width, y + height, x + width - radius, y + height)
        lineTo(x + radius, y + height)
        quadTo(x, y + height, x, y + height - radius)
        lineTo(x, y + radius)
        quadTo(x, y, x + radius, y)
        close()
    }

    val Gallery: ImageVector by lazy {
        strokeIcon("Gallery") {
            roundedRect(3f, 4f, 18f, 16f, 2.5f)
            circle(8.25f, 9f, 1.5f)
            moveTo(4f, 17f)
            lineTo(9.5f, 12f)
            lineTo(12.5f, 14.8f)
            lineTo(15.5f, 11.8f)
            lineTo(20f, 16f)
        }
    }

    val Timeline: ImageVector by lazy {
        strokeIcon("Timeline") {
            roundedRect(3f, 5f, 18f, 15f, 2.5f)
            moveTo(3f, 9.5f)
            lineTo(21f, 9.5f)
            moveTo(8f, 3f)
            lineTo(8f, 6.5f)
            moveTo(16f, 3f)
            lineTo(16f, 6.5f)
            moveTo(7.5f, 13.5f)
            lineTo(10.5f, 13.5f)
            moveTo(7.5f, 16.5f)
            lineTo(14.5f, 16.5f)
        }
    }

    val Albums: ImageVector by lazy {
        strokeIcon("Albums") {
            roundedRect(4f, 4f, 12f, 12f, 2f)
            moveTo(8f, 19.5f)
            lineTo(18f, 19.5f)
            quadTo(20f, 19.5f, 20f, 17.5f)
            lineTo(20f, 8f)
        }
    }

    val Folder: ImageVector by lazy {
        strokeIcon("Folder") {
            moveTo(3.5f, 7.5f)
            quadTo(3.5f, 6f, 5f, 6f)
            lineTo(9f, 6f)
            lineTo(11f, 8.25f)
            lineTo(19f, 8.25f)
            quadTo(20.5f, 8.25f, 20.5f, 9.75f)
            lineTo(20.5f, 17f)
            quadTo(20.5f, 18.5f, 19f, 18.5f)
            lineTo(5f, 18.5f)
            quadTo(3.5f, 18.5f, 3.5f, 17f)
            close()
        }
    }

    val Photo: ImageVector by lazy {
        strokeIcon("Photo") {
            roundedRect(3.5f, 5f, 17f, 14f, 2.5f)
            circle(8.25f, 9.5f, 1.4f)
            moveTo(4.5f, 16.5f)
            lineTo(9.5f, 12f)
            lineTo(12.75f, 14.8f)
            lineTo(15.5f, 12.2f)
            lineTo(19.5f, 16f)
        }
    }

    val Video: ImageVector by lazy {
        strokeIcon("Video") {
            roundedRect(3f, 6f, 12.5f, 12f, 2.5f)
            moveTo(15.5f, 10.25f)
            lineTo(21f, 7f)
            lineTo(21f, 17f)
            lineTo(15.5f, 13.75f)
            close()
        }
    }

    val File: ImageVector by lazy {
        strokeIcon("File") {
            moveTo(6f, 3.5f)
            lineTo(14f, 3.5f)
            lineTo(19f, 8.5f)
            lineTo(19f, 19f)
            quadTo(19f, 20.5f, 17.5f, 20.5f)
            lineTo(6.5f, 20.5f)
            quadTo(5f, 20.5f, 5f, 19f)
            lineTo(5f, 5f)
            quadTo(5f, 3.5f, 6f, 3.5f)
            close()
            moveTo(14f, 3.5f)
            lineTo(14f, 8.5f)
            lineTo(19f, 8.5f)
        }
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            circle(10.5f, 10.5f, 6f)
            moveTo(15f, 15f)
            lineTo(20.5f, 20.5f)
        }
    }

    val Sort: ImageVector by lazy {
        strokeIcon("Sort") {
            moveTo(4f, 7f)
            lineTo(14f, 7f)
            moveTo(4f, 12f)
            lineTo(11f, 12f)
            moveTo(4f, 17f)
            lineTo(8f, 17f)
            moveTo(17f, 5f)
            lineTo(17f, 19f)
            moveTo(13.75f, 15.75f)
            lineTo(17f, 19f)
            lineTo(20.25f, 15.75f)
        }
    }

    val Filter: ImageVector by lazy {
        strokeIcon("Filter") {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(7f, 12f)
            lineTo(17f, 12f)
            moveTo(10f, 17f)
            lineTo(14f, 17f)
            circle(8f, 7f, 1.75f)
            circle(16f, 12f, 1.75f)
            circle(12f, 17f, 1.75f)
        }
    }

    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            circle(12f, 12f, 3f)
            circle(12f, 12f, 7f)
            moveTo(12f, 3f)
            lineTo(12f, 5f)
            moveTo(12f, 19f)
            lineTo(12f, 21f)
            moveTo(3f, 12f)
            lineTo(5f, 12f)
            moveTo(19f, 12f)
            lineTo(21f, 12f)
            moveTo(5.64f, 5.64f)
            lineTo(7.05f, 7.05f)
            moveTo(16.95f, 16.95f)
            lineTo(18.36f, 18.36f)
            moveTo(18.36f, 5.64f)
            lineTo(16.95f, 7.05f)
            moveTo(7.05f, 16.95f)
            lineTo(5.64f, 18.36f)
        }
    }

    val Back: ImageVector by lazy {
        strokeIcon("Back") {
            moveTo(19f, 12f)
            lineTo(5f, 12f)
            moveTo(11f, 6f)
            lineTo(5f, 12f)
            lineTo(11f, 18f)
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            moveTo(5f, 12.5f)
            lineTo(9.75f, 17.25f)
            lineTo(19f, 7f)
        }
    }

    val More: ImageVector by lazy {
        filledIcon("More") {
            circle(6f, 12f, 1.6f)
            circle(12f, 12f, 1.6f)
            circle(18f, 12f, 1.6f)
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            circle(17.5f, 5.5f, 2.5f)
            circle(6.5f, 12f, 2.5f)
            circle(17.5f, 18.5f, 2.5f)
            moveTo(8.75f, 10.75f)
            lineTo(15.25f, 6.75f)
            moveTo(8.75f, 13.25f)
            lineTo(15.25f, 17.25f)
        }
    }

    val Delete: ImageVector by lazy {
        strokeIcon("Delete") {
            moveTo(4.5f, 7f)
            lineTo(19.5f, 7f)
            moveTo(9f, 7f)
            lineTo(9f, 4.5f)
            lineTo(15f, 4.5f)
            lineTo(15f, 7f)
            moveTo(6.5f, 7f)
            lineTo(7.5f, 19.5f)
            lineTo(16.5f, 19.5f)
            lineTo(17.5f, 7f)
            moveTo(10f, 10.5f)
            lineTo(10f, 16.5f)
            moveTo(14f, 10.5f)
            lineTo(14f, 16.5f)
        }
    }

    val Eye: ImageVector by lazy {
        strokeIcon("Eye") {
            moveTo(2.5f, 12f)
            quadTo(7f, 5.5f, 12f, 5.5f)
            quadTo(17f, 5.5f, 21.5f, 12f)
            quadTo(17f, 18.5f, 12f, 18.5f)
            quadTo(7f, 18.5f, 2.5f, 12f)
            close()
            circle(12f, 12f, 2.75f)
        }
    }

    val EyeOff: ImageVector by lazy {
        strokeIcon("EyeOff") {
            moveTo(4f, 4f)
            lineTo(20f, 20f)
            moveTo(9.5f, 6f)
            quadTo(10.75f, 5.5f, 12f, 5.5f)
            quadTo(17f, 5.5f, 21.5f, 12f)
            quadTo(19.5f, 15f, 16.75f, 16.6f)
            moveTo(6.25f, 8f)
            quadTo(4f, 9.75f, 2.5f, 12f)
            quadTo(7f, 18.5f, 12f, 18.5f)
            quadTo(13.5f, 18.5f, 14.9f, 17.9f)
            moveTo(9.9f, 9.9f)
            quadTo(12f, 7.9f, 14.1f, 9.9f)
            quadTo(16.1f, 12f, 14.1f, 14.1f)
            quadTo(12f, 16.1f, 9.9f, 14.1f)
            quadTo(8.2f, 12.4f, 9.9f, 9.9f)
            close()
        }
    }

    val Info: ImageVector by lazy {
        strokeIcon("Info") {
            circle(12f, 12f, 8.5f)
            moveTo(12f, 11f)
            lineTo(12f, 16.5f)
            circle(12f, 7.75f, 0.85f)
        }
    }

    val Warning: ImageVector by lazy {
        strokeIcon("Warning") {
            moveTo(12f, 3.5f)
            lineTo(21.5f, 20f)
            lineTo(2.5f, 20f)
            close()
            moveTo(12f, 9f)
            lineTo(12f, 14f)
            circle(12f, 17f, 0.75f)
        }
    }

    val Error: ImageVector by lazy {
        strokeIcon("Error") {
            circle(12f, 12f, 8.5f)
            moveTo(9f, 9f)
            lineTo(15f, 15f)
            moveTo(15f, 9f)
            lineTo(9f, 15f)
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            roundedRect(5f, 10.5f, 14f, 10f, 2f)
            moveTo(8f, 10.5f)
            lineTo(8f, 7.5f)
            quadTo(8f, 3.5f, 12f, 3.5f)
            quadTo(16f, 3.5f, 16f, 7.5f)
            lineTo(16f, 10.5f)
            circle(12f, 15.5f, 1.25f)
        }
    }

    val CloudBackup: ImageVector by lazy {
        strokeIcon("CloudBackup") {
            moveTo(7f, 18.5f)
            quadTo(3f, 18.5f, 3f, 14.75f)
            quadTo(3f, 11.5f, 6.5f, 11f)
            quadTo(7.75f, 6.5f, 12.25f, 6.5f)
            quadTo(16.25f, 6.5f, 17.25f, 10.75f)
            quadTo(21f, 11f, 21f, 14.75f)
            quadTo(21f, 18.5f, 17f, 18.5f)
            moveTo(12f, 17.5f)
            lineTo(12f, 11f)
            moveTo(9.25f, 13.75f)
            lineTo(12f, 11f)
            lineTo(14.75f, 13.75f)
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            moveTo(19.5f, 12f)
            arcTo(7.5f, 7.5f, 0f, true, true, 16.9f, 6.55f)
            moveTo(17.25f, 3.25f)
            lineTo(17.25f, 7f)
            lineTo(13.5f, 7f)
        }
    }

    val Play: ImageVector by lazy {
        filledIcon("Play") {
            moveTo(8f, 5.25f)
            lineTo(19f, 12f)
            lineTo(8f, 18.75f)
            close()
        }
    }

    val Pause: ImageVector by lazy {
        filledIcon("Pause") {
            roundedRect(6.5f, 5f, 4f, 14f, 1f)
            roundedRect(13.5f, 5f, 4f, 14f, 1f)
        }
    }

    val ChevronLeft: ImageVector by lazy {
        strokeIcon("ChevronLeft") {
            moveTo(15f, 5f)
            lineTo(8f, 12f)
            lineTo(15f, 19f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            moveTo(9f, 5f)
            lineTo(16f, 12f)
            lineTo(9f, 19f)
        }
    }

    val Select: ImageVector by lazy {
        strokeIcon("Select") {
            roundedRect(4f, 4f, 16f, 16f, 3f)
            moveTo(8f, 12.25f)
            lineTo(11f, 15.25f)
            lineTo(16.25f, 9f)
        }
    }

    val Grid: ImageVector by lazy {
        strokeIcon("Grid") {
            roundedRect(4f, 4f, 6.5f, 6.5f, 1.25f)
            roundedRect(13.5f, 4f, 6.5f, 6.5f, 1.25f)
            roundedRect(4f, 13.5f, 6.5f, 6.5f, 1.25f)
            roundedRect(13.5f, 13.5f, 6.5f, 6.5f, 1.25f)
        }
    }

    val Display: ImageVector by lazy {
        strokeIcon("Display") {
            roundedRect(3f, 5f, 18f, 12f, 2f)
            moveTo(12f, 17f)
            lineTo(12f, 20.5f)
            moveTo(8f, 20.5f)
            lineTo(16f, 20.5f)
            moveTo(8f, 11f)
            circle(8f, 11f, 1.75f)
            moveTo(13f, 9f)
            lineTo(18f, 9f)
            moveTo(13f, 13f)
            lineTo(16.5f, 13f)
        }
    }

    val Accessibility: ImageVector by lazy {
        strokeIcon("Accessibility") {
            circle(12f, 5.5f, 2f)
            moveTo(5f, 9f)
            lineTo(19f, 9f)
            moveTo(12f, 9f)
            lineTo(12f, 14f)
            moveTo(12f, 14f)
            lineTo(8.5f, 20f)
            moveTo(12f, 14f)
            lineTo(15.5f, 20f)
        }
    }

    val Help: ImageVector by lazy {
        strokeIcon("Help") {
            circle(12f, 12f, 8.5f)
            moveTo(9.4f, 9.4f)
            quadTo(9.6f, 6.75f, 12.2f, 6.85f)
            quadTo(14.9f, 7f, 14.8f, 9.6f)
            quadTo(14.7f, 11.4f, 12.8f, 12.35f)
            quadTo(12f, 12.75f, 12f, 14f)
            circle(12f, 17f, 0.8f)
        }
    }

    val Unavailable: ImageVector by lazy {
        strokeIcon("Unavailable") {
            roundedRect(3.5f, 5f, 17f, 14f, 2.5f)
            moveTo(5f, 5.5f)
            lineTo(19f, 18.5f)
            moveTo(8f, 16.5f)
            lineTo(11.5f, 13.2f)
            moveTo(14.5f, 11.8f)
            lineTo(18.5f, 15.8f)
            circle(8.25f, 9.5f, 1.4f)
        }
    }

    val ZoomReset: ImageVector by lazy {
        strokeIcon("ZoomReset") {
            roundedRect(4f, 4f, 16f, 16f, 2.5f)
            moveTo(8f, 9f)
            lineTo(11f, 9f)
            moveTo(9.5f, 7.5f)
            lineTo(9.5f, 10.5f)
            moveTo(14f, 9f)
            lineTo(17f, 9f)
            moveTo(14f, 15f)
            lineTo(17f, 15f)
            moveTo(8f, 15f)
            lineTo(11f, 15f)
            moveTo(9.5f, 13.5f)
            lineTo(9.5f, 16.5f)
        }
    }
}
