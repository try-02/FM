package com.fmanager.org.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Ikon file & folder flat satu warna (dua tingkat opasitas, bentuk membulat) sesuai mockup.html v7.
 * Disimpan sebagai instance statis agar berbagi cache raster VectorPainter di Compose 1.13.
 */
object AppIcons {
    val Folder: ImageVector by lazy {
        ImageVector.Builder(
            name = "AppFolder",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black), fillAlpha = 0.45f) {
                moveTo(3f, 7f)
                curveTo(3f, 5.34f, 4.34f, 4f, 6f, 4f)
                lineTo(9.2f, 4f)
                curveTo(10.1f, 4f, 10.7f, 4.35f, 11.3f, 5f)
                lineTo(12.5f, 6.2f)
                lineTo(18f, 6.2f)
                curveTo(19.66f, 6.2f, 21f, 7.54f, 21f, 9.2f)
                lineTo(21f, 11f)
                lineTo(3f, 11f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(6.5f, 8.5f)
                lineTo(17.5f, 8.5f)
                curveTo(19.71f, 8.5f, 21.5f, 10.29f, 21.5f, 12.5f)
                lineTo(21.5f, 16f)
                curveTo(21.5f, 18.21f, 19.71f, 20f, 17.5f, 20f)
                lineTo(6.5f, 20f)
                curveTo(4.29f, 20f, 2.5f, 18.21f, 2.5f, 16f)
                lineTo(2.5f, 12.5f)
                curveTo(2.5f, 10.29f, 4.29f, 8.5f, 6.5f, 8.5f)
                close()
            }
        }.build()
    }

    val File: ImageVector by lazy {
        ImageVector.Builder(
            name = "AppFile",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black), fillAlpha = 0.45f) {
                moveTo(8f, 3f)
                lineTo(14f, 3f)
                lineTo(19f, 8f)
                lineTo(19f, 18f)
                curveTo(19f, 19.66f, 17.66f, 21f, 16f, 21f)
                lineTo(8f, 21f)
                curveTo(6.34f, 21f, 5f, 19.66f, 5f, 18f)
                lineTo(5f, 6f)
                curveTo(5f, 4.34f, 6.34f, 3f, 8f, 3f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(9f, 11.5f)
                lineTo(15f, 11.5f)
                curveTo(15.55f, 11.5f, 16f, 11.95f, 16f, 12.5f)
                curveTo(16f, 13.05f, 15.55f, 13.5f, 15f, 13.5f)
                lineTo(9f, 13.5f)
                curveTo(8.45f, 13.5f, 8f, 13.05f, 8f, 12.5f)
                curveTo(8f, 11.95f, 8.45f, 11.5f, 9f, 11.5f)
                close()

                moveTo(9f, 15.5f)
                lineTo(12f, 15.5f)
                curveTo(12.55f, 15.5f, 13f, 15.95f, 13f, 16.5f)
                curveTo(13f, 17.05f, 12.55f, 17.5f, 12f, 17.5f)
                lineTo(9f, 17.5f)
                curveTo(8.45f, 17.5f, 8f, 17.05f, 8f, 16.5f)
                curveTo(8f, 15.95f, 8.45f, 15.5f, 9f, 15.5f)
                close()
            }
        }.build()
    }

    val FileArchive: ImageVector by lazy {
        ImageVector.Builder(
            name = "AppFileArchive",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black), fillAlpha = 0.45f) {
                moveTo(4f, 9f)
                lineTo(20f, 9f)
                lineTo(20f, 16.5f)
                curveTo(20f, 18.16f, 18.66f, 19.5f, 17f, 19.5f)
                lineTo(7f, 19.5f)
                curveTo(5.34f, 19.5f, 4f, 18.16f, 4f, 16.5f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 4.5f)
                lineTo(19f, 4.5f)
                curveTo(20.1f, 4.5f, 21f, 5.4f, 21f, 6.5f)
                lineTo(21f, 7.5f)
                curveTo(21f, 8.6f, 20.1f, 9.5f, 19f, 9.5f)
                lineTo(5f, 9.5f)
                curveTo(3.9f, 9.5f, 3f, 8.6f, 3f, 7.5f)
                lineTo(3f, 6.5f)
                curveTo(3f, 5.4f, 3.9f, 4.5f, 5f, 4.5f)
                close()

                moveTo(10f, 12f)
                lineTo(14f, 12f)
                curveTo(14.55f, 12f, 15f, 12.45f, 15f, 13f)
                curveTo(15f, 13.55f, 14.55f, 14f, 14f, 14f)
                lineTo(10f, 14f)
                curveTo(9.45f, 14f, 9f, 13.55f, 9f, 13f)
                curveTo(9f, 12.45f, 9.45f, 12f, 10f, 12f)
                close()
            }
        }.build()
    }

    val FileImage: ImageVector by lazy {
        ImageVector.Builder(
            name = "AppFileImage",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black), fillAlpha = 0.45f) {
                moveTo(7f, 4.5f)
                lineTo(17f, 4.5f)
                curveTo(18.93f, 4.5f, 20.5f, 6.07f, 20.5f, 8f)
                lineTo(20.5f, 16f)
                curveTo(20.5f, 17.93f, 18.93f, 19.5f, 17f, 19.5f)
                lineTo(7f, 19.5f)
                curveTo(5.07f, 19.5f, 3.5f, 17.93f, 3.5f, 16f)
                lineTo(3.5f, 8f)
                curveTo(3.5f, 6.07f, 5.07f, 4.5f, 7f, 4.5f)
                close()
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(8.5f, 7.9f)
                curveTo(9.38f, 7.9f, 10.1f, 8.62f, 10.1f, 9.5f)
                curveTo(10.1f, 10.38f, 9.38f, 11.1f, 8.5f, 11.1f)
                curveTo(7.62f, 11.1f, 6.9f, 10.38f, 6.9f, 9.5f)
                curveTo(6.9f, 8.62f, 7.62f, 7.9f, 8.5f, 7.9f)
                close()

                moveTo(5.5f, 17.2f)
                lineTo(10.2f, 12.5f)
                lineTo(13.2f, 15.5f)
                lineTo(15.6f, 13.1f)
                lineTo(18.5f, 17.2f)
                close()
            }
        }.build()
    }
}