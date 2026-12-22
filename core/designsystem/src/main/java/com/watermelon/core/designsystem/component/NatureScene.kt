package com.watermelon.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * A nature landscape drawn in code (no image downloads): sunset mountains, ocean, pine forest,
 * starry night, desert dunes or northern lights. [seed] (a playlist id) picks the scene and its
 * details, so every playlist keeps its own picture.
 */
@Composable
fun NatureScene(seed: String, modifier: Modifier = Modifier) {
    val scene = remember(seed) { Scene.from(seed) }
    Canvas(modifier) { scene.draw(this) }
}

private enum class Kind { SUNSET_MOUNTAINS, OCEAN, FOREST, STARRY_NIGHT, DUNES, AURORA }

private class Scene(private val kind: Kind, private val seed: Int, private val variant: Int, hueShift: Float) {

    /** Small per-playlist colour shift, so the same scene never looks identical twice. */
    private val hsv = FloatArray(3)
    private val shift = hueShift
    private fun t(c: Color): Color {
        android.graphics.Color.colorToHSV(c.toArgbInt(), hsv)
        hsv[0] = ((hsv[0] + shift) % 360f + 360f) % 360f
        return Color(android.graphics.Color.HSVToColor((c.alpha * 255).toInt(), hsv))
    }
    private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
        (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
    )

    fun draw(d: DrawScope) = with(d) {
        val r = Random(seed)
        // Dawn, day or dusk colours, so two playlists with the same kind of scene still differ.
        val v = variant
        when (kind) {
            Kind.SUNSET_MOUNTAINS -> {
                val (skyC, m) = when (v) {
                    0 -> listOf(Color(0xFF2B1B4A), Color(0xFFB0416B), Color(0xFFF59E5B), Color(0xFFFFD58A)) to
                        listOf(Color(0xFF6B2D5C), Color(0xFF45204A), Color(0xFF26132E))
                    1 -> listOf(Color(0xFF5FA8D3), Color(0xFFA9D6F0), Color(0xFFE8F4FA)) to
                        listOf(Color(0xFF7D93A8), Color(0xFF4F6578), Color(0xFF2A3A47))
                    else -> listOf(Color(0xFF1B2A4E), Color(0xFF5B6FA8), Color(0xFFF2B5A0)) to
                        listOf(Color(0xFF4B4F7A), Color(0xFF2F3157), Color(0xFF181A33))
                }
                sky(skyC)
                sun(Offset(size.width * (0.25f + r.nextFloat() * 0.5f), size.height * 0.58f), size.minDimension * 0.16f, Color(0xFFFFE7A8))
                ridge(r, 0.42f, 0.18f, 5, m[0])
                ridge(r, 0.56f, 0.16f, 7, m[1])
                ridge(r, 0.72f, 0.12f, 9, m[2])
            }
            Kind.OCEAN -> {
                sky(when (v) {
                    0 -> listOf(Color(0xFF0E4C7A), Color(0xFF3F8FC4), Color(0xFFF7C38A))
                    1 -> listOf(Color(0xFF3A1C4F), Color(0xFFC2557A), Color(0xFFFFB37A))
                    else -> listOf(Color(0xFF6EC3F0), Color(0xFFB8E4F8), Color(0xFFFFF1CF))
                }, endFraction = 0.6f)
                val horizon = size.height * 0.6f
                sun(Offset(size.width * (0.3f + r.nextFloat() * 0.4f), horizon), size.minDimension * 0.13f, Color(0xFFFFE2A0))
                drawRect(
                    Brush.verticalGradient(listOf(Color(0xFF1F6E9C), Color(0xFF0A2A45)), startY = horizon, endY = size.height),
                    topLeft = Offset(0f, horizon), size = Size(size.width, size.height - horizon)
                )
                // Sun glitter and waves
                repeat(14) { i ->
                    val y = horizon + (size.height - horizon) * (i + 1) / 15f
                    val w = size.width * (0.05f + 0.25f * (1f - i / 14f)) * (0.6f + r.nextFloat() * 0.6f)
                    drawLine(Color(0x66FFE2A0), Offset(size.width / 2 - w / 2 + (r.nextFloat() - 0.5f) * 40f, y), Offset(size.width / 2 + w / 2, y), strokeWidth = 2.5f)
                }
                waves(r, horizon)
            }
            Kind.FOREST -> {
                val (skyC, g) = when (v) {
                    0 -> listOf(Color(0xFFBFE3D0), Color(0xFF7FB8A4), Color(0xFF3E7A68)) to
                        listOf(Color(0xFF4E8C73), Color(0xFF2F6352), Color(0xFF1B3F34))
                    1 -> listOf(Color(0xFFFFD9A8), Color(0xFFF2A07B), Color(0xFF8C5A6E)) to
                        listOf(Color(0xFF6E4A5E), Color(0xFF47324A), Color(0xFF261B2C))
                    else -> listOf(Color(0xFF9FD3F2), Color(0xFFCDEBC4), Color(0xFF8CC08A)) to
                        listOf(Color(0xFF5E9C5A), Color(0xFF3B7340), Color(0xFF214A2A))
                }
                sky(skyC)
                sun(Offset(size.width * (0.2f + r.nextFloat() * 0.6f), size.height * 0.28f), size.minDimension * 0.09f, Color(0xFFFFF6D8))
                hills(r, 0.55f, g[0])
                pines(r, 0.62f, 0.22f, g[1], 16)
                pines(r, 0.78f, 0.3f, g[2], 12)
            }
            Kind.STARRY_NIGHT -> {
                sky(listOf(Color(0xFF050A1F), Color(0xFF14204A), Color(0xFF2C3E73)))
                repeat(90) {
                    val p = Offset(r.nextFloat() * size.width, r.nextFloat() * size.height * 0.7f)
                    drawCircle(Color.White.copy(alpha = 0.35f + r.nextFloat() * 0.65f), radius = 0.8f + r.nextFloat() * 2.2f, center = p)
                }
                moon(Offset(size.width * (0.6f + r.nextFloat() * 0.25f), size.height * 0.22f), size.minDimension * 0.08f)
                ridge(r, 0.62f, 0.14f, 6, Color(0xFF1A2547))
                pines(r, 0.8f, 0.22f, Color(0xFF0A1022), 14)
            }
            Kind.DUNES -> {
                sky(when (v) {
                    0 -> listOf(Color(0xFFF6B26B), Color(0xFFF9D29D), Color(0xFFFCE8C4))
                    1 -> listOf(Color(0xFF3B2C5E), Color(0xFFB35C6E), Color(0xFFF4A86B))
                    else -> listOf(Color(0xFF7CC4E8), Color(0xFFBFE2F2), Color(0xFFF7E6C4))
                })
                sun(Offset(size.width * (0.2f + r.nextFloat() * 0.6f), size.height * 0.3f), size.minDimension * 0.1f, Color(0xFFFFF3D6))
                dune(r, 0.55f, Color(0xFFE08E4A))
                dune(r, 0.7f, Color(0xFFC96F35))
                dune(r, 0.85f, Color(0xFF9E4F24))
            }
            Kind.AURORA -> {
                sky(listOf(Color(0xFF020B16), Color(0xFF07243A), Color(0xFF0B3A4A)))
                repeat(60) {
                    drawCircle(Color.White.copy(alpha = 0.3f + r.nextFloat() * 0.6f), radius = 0.8f + r.nextFloat() * 1.8f,
                        center = Offset(r.nextFloat() * size.width, r.nextFloat() * size.height * 0.6f))
                }
                aurora(r, Color(0xFF3CF0A8))
                aurora(r, Color(0xFF7C6CF2))
                ridge(r, 0.66f, 0.14f, 6, Color(0xFF0B2A33))
                ridge(r, 0.8f, 0.1f, 8, Color(0xFF041418))
            }
        }
    }

    private fun DrawScope.sky(colors: List<Color>, endFraction: Float = 1f) =
        drawRect(Brush.verticalGradient(colors.map(::t), endY = size.height * endFraction))

    private fun DrawScope.sun(center: Offset, radius: Float, color: Color) {
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent), center, radius * 3f), radius * 3f, center)
        drawCircle(color, radius, center)
    }

    private fun DrawScope.moon(center: Offset, radius: Float) {
        drawCircle(Brush.radialGradient(listOf(Color(0x55DCE6FF), Color.Transparent), center, radius * 3.5f), radius * 3.5f, center)
        drawCircle(Color(0xFFF1F4FF), radius, center)
        drawCircle(Color(0xFFD5DCF0), radius * 0.22f, center + Offset(-radius * 0.3f, -radius * 0.2f))
        drawCircle(Color(0xFFD5DCF0), radius * 0.14f, center + Offset(radius * 0.35f, radius * 0.3f))
    }

    /** Jagged mountain range whose peaks sit around [base] (fraction of height) ± [amp]. */
    private fun DrawScope.ridge(r: Random, base: Float, amp: Float, peaks: Int, color: Color) {
        val path = Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, size.height * (base + amp * r.nextFloat() * 0.5f))
            val step = size.width / (peaks * 2)
            var x = 0f
            repeat(peaks * 2) { i ->
                x += step
                val up = i % 2 == 0
                val y = size.height * (base + if (up) -amp * (0.3f + r.nextFloat() * 0.7f) else amp * r.nextFloat() * 0.4f)
                lineTo(x, y)
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, t(color))
    }

    private fun DrawScope.hills(r: Random, base: Float, color: Color) {
        val phase = r.nextFloat() * 2f * PI.toFloat()
        val path = Path().apply {
            moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width) {
                lineTo(x, size.height * (base + 0.05f * sin(x / size.width * 3f * PI.toFloat() + phase)))
                x += 8f
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, t(color))
    }

    private fun DrawScope.pines(r: Random, base: Float, height: Float, color: Color, count: Int) {
        val ground = size.height * base
        val color = t(color)
        drawRect(color, topLeft = Offset(0f, ground), size = Size(size.width, size.height - ground))
        repeat(count) {
            val cx = r.nextFloat() * size.width
            val h = size.height * height * (0.6f + r.nextFloat() * 0.6f)
            val w = h * 0.38f
            drawPath(Path().apply {
                moveTo(cx, ground - h)
                lineTo(cx - w / 2, ground + 2f)
                lineTo(cx + w / 2, ground + 2f)
                close()
            }, color)
        }
    }

    private fun DrawScope.waves(r: Random, horizon: Float) {
        repeat(6) { row ->
            val y = horizon + (size.height - horizon) * (0.25f + row * 0.13f)
            val phase = r.nextFloat() * 6f
            val path = Path().apply {
                moveTo(0f, y)
                var x = 0f
                while (x <= size.width) {
                    lineTo(x, y + 4f * sin(x / 30f + phase))
                    x += 6f
                }
            }
            drawPath(path, Color.White.copy(alpha = 0.12f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
        }
    }

    private fun DrawScope.dune(r: Random, base: Float, color: Color) {
        val phase = r.nextFloat() * 2f * PI.toFloat()
        val path = Path().apply {
            moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width) {
                lineTo(x, size.height * (base + 0.06f * sin(x / size.width * 2f * PI.toFloat() + phase)))
                x += 8f
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, t(color))
    }

    private fun DrawScope.aurora(r: Random, color: Color) {
        val phase = r.nextFloat() * 6f
        val top = size.height * (0.12f + r.nextFloat() * 0.15f)
        val path = Path().apply {
            moveTo(0f, top)
            var x = 0f
            while (x <= size.width) {
                lineTo(x, top + size.height * 0.08f * sin(x / size.width * 4f + phase))
                x += 8f
            }
            lineTo(size.width, top + size.height * 0.35f)
            lineTo(0f, top + size.height * 0.35f)
            close()
        }
        drawPath(path, Brush.verticalGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent), startY = top, endY = top + size.height * 0.35f))
    }

    companion object {
        fun from(seed: String): Scene {
            val h = seed.hashCode()
            // Scramble the id's hash so similar ids still pick unrelated scenes and colours.
            val r = Random(h.toLong() * 0x9E3779B97F4A7C15uL.toLong())
            val kinds = Kind.values()
            return Scene(kinds[r.nextInt(kinds.size)], h, r.nextInt(3), r.nextFloat() * 50f - 25f)
        }
    }
}
