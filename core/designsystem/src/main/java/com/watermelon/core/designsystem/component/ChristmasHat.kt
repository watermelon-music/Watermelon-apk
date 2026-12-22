package com.watermelon.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import java.util.Calendar

/** December 1 through January 1 (phone's local date): the holiday hat is on. */
fun isHolidaySeason(now: Calendar = Calendar.getInstance()): Boolean {
    val month = now.get(Calendar.MONTH)
    val day = now.get(Calendar.DAY_OF_MONTH)
    return month == Calendar.DECEMBER || (month == Calendar.JANUARY && day == 1)
}

@Composable
fun rememberHolidaySeason(): Boolean = remember { isHolidaySeason() }

/**
 * A Santa hat that sits on the top-right of a round profile frame, tilted to the right with
 * the tip flopping back over. Drawn in code, so there's no image to load.
 */
@Composable
fun ChristmasHat(size: Dp, modifier: Modifier = Modifier) {
    val red = Color(0xFFD62828)
    val shade = Color(0xFF9E1B1B)
    val fur = Color(0xFFF8F8F8)
    val furShade = Color(0xFFDADADA)
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // Drawn leaning left, then mirrored so it leans right on the frame's top-right.
        scale(scaleX = -1f, scaleY = 1f) { rotate(degrees = -22f) {
            // Cone, flopping over to the right.
            val cone = Path().apply {
                moveTo(w * 0.10f, h * 0.78f)
                cubicTo(w * 0.22f, h * 0.30f, w * 0.48f, h * 0.06f, w * 0.80f, h * 0.20f)
                cubicTo(w * 0.70f, h * 0.30f, w * 0.80f, h * 0.55f, w * 0.90f, h * 0.78f)
                close()
            }
            drawPath(cone, red)
            // Fold shading.
            val fold = Path().apply {
                moveTo(w * 0.56f, h * 0.18f)
                cubicTo(w * 0.66f, h * 0.15f, w * 0.74f, h * 0.17f, w * 0.80f, h * 0.20f)
                cubicTo(w * 0.72f, h * 0.30f, w * 0.74f, h * 0.48f, w * 0.80f, h * 0.62f)
                cubicTo(w * 0.66f, h * 0.45f, w * 0.62f, h * 0.30f, w * 0.56f, h * 0.18f)
                close()
            }
            drawPath(fold, shade)
            // Fur brim.
            drawRoundRect(
                color = fur,
                topLeft = Offset(w * 0.02f, h * 0.70f),
                size = Size(w * 0.96f, h * 0.22f),
                cornerRadius = CornerRadius(h * 0.11f)
            )
            drawRoundRect(
                color = furShade,
                topLeft = Offset(w * 0.06f, h * 0.84f),
                size = Size(w * 0.88f, h * 0.06f),
                cornerRadius = CornerRadius(h * 0.03f)
            )
            // Pom-pom.
            drawCircle(fur, radius = w * 0.11f, center = Offset(w * 0.84f, h * 0.22f))
            drawCircle(furShade, radius = w * 0.05f, center = Offset(w * 0.87f, h * 0.26f))
        } }
    }
}

private class Flake(val x: Float, val speed: Float, val phase: Float, val radius: Float, val drift: Float)

/**
 * Snow falling inside a round frame. Give it the photo's size and clip it to a circle; the
 * flakes loop forever and are positioned from one shared clock, so it costs one animation.
 */
@Composable
fun SnowfallOverlay(modifier: Modifier = Modifier, flakes: Int = 14) {
    val field = remember(flakes) {
        val r = kotlin.random.Random(7)
        List(flakes) {
            Flake(
                x = r.nextFloat(),
                speed = 0.6f + r.nextFloat() * 0.8f,
                phase = r.nextFloat(),
                radius = 0.018f + r.nextFloat() * 0.03f,
                drift = r.nextFloat() * 6.28f
            )
        }
    }
    val clock by rememberInfiniteTransition(label = "snow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Restart),
        label = "snowClock"
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        field.forEach { f ->
            // Whole laps of the clock keep each flake's loop seamless.
            val t = (clock * f.speed.let { if (it < 1f) 1f else 2f } + f.phase) % 1f
            val y = -h * 0.05f + t * h * 1.1f
            val x = (f.x + 0.04f * kotlin.math.sin(t * 6.28f * 2 + f.drift)) * w
            drawCircle(Color.White.copy(alpha = 0.85f), radius = f.radius * w, center = Offset(x, y))
        }
    }
}
