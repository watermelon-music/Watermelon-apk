package com.watermelon.app.screens

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Crop the picked photo before uploading: pinch or use the slider to zoom, drag to move,
 * double-tap to reset. The circle is exactly what friends will see.
 */
@Composable
fun AvatarCropDialog(
    uri: Uri,
    onCancel: () -> Unit,
    onUpload: (Bitmap, Rect) -> Unit
) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        val b = withContext(Dispatchers.IO) { runCatching { AvatarImage.loadUpright(context, uri) }.getOrNull() }
        if (b == null) failed = true else bitmap = b
    }
    // The bitmap is handed to onUpload (which recycles it after encoding) or dropped on cancel.
    var handedOver by remember { mutableStateOf(false) }
    DisposableEffect(uri) { onDispose { if (!handedOver) bitmap?.recycle() } }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Move and zoom", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), color = Color.White)
            Text(
                "Pinch or use the slider to zoom, drag to move. Double-tap to reset.",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
            )

            var zoom by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            var circlePx by remember { mutableFloatStateOf(0f) }
            var baseScale by remember { mutableFloatStateOf(1f) }

            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center
            ) {
                val b = bitmap
                val density = LocalDensity.current
                val sidePx = with(density) { minOf(maxWidth, maxHeight).toPx() }
                val circle = sidePx * 0.86f
                circlePx = circle
                if (b == null) {
                    if (failed) Text("Couldn't open that photo. Try another one.", color = Color.White)
                    else CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                } else {
                    // Smallest scale where the photo still fills the circle.
                    val s0 = circle / min(b.width, b.height)
                    baseScale = s0
                    fun clamp(o: Offset, z: Float): Offset {
                        val maxX = max(0f, (b.width * s0 * z - circle) / 2f)
                        val maxY = max(0f, (b.height * s0 * z - circle) / 2f)
                        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
                    }
                    val image = remember(b) { b.asImageBitmap() }
                    Box(
                        Modifier
                            .size(with(density) { sidePx.toDp() })
                            .clipToBounds()
                            .pointerInput(b) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    val z = (zoom * gestureZoom).coerceIn(1f, 5f)
                                    zoom = z
                                    offset = clamp(offset + pan, z)
                                }
                            }
                            .pointerInput(b) {
                                detectTapGestures(onDoubleTap = { zoom = 1f; offset = Offset.Zero })
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = image,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .size(
                                    with(density) { (b.width * s0).toDp() },
                                    with(density) { (b.height * s0).toDp() }
                                )
                                .graphicsLayer {
                                    scaleX = zoom; scaleY = zoom
                                    translationX = offset.x; translationY = offset.y
                                }
                        )
                        // Dim everything outside the circle.
                        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                            drawRect(Color.Black.copy(alpha = 0.6f))
                            drawCircle(Color.Transparent, radius = circle / 2f, blendMode = BlendMode.Clear)
                            drawCircle(Color.White.copy(alpha = 0.9f), radius = circle / 2f, style = Stroke(width = 2.dp.toPx()))
                        }
                    }
                    LaunchedEffect(zoom) { offset = clamp(offset, zoom) }
                }
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ZoomOut, null, tint = Color.White.copy(alpha = 0.7f))
                Slider(
                    value = zoom,
                    onValueChange = { zoom = it },
                    valueRange = 1f..5f,
                    enabled = bitmap != null,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                    )
                )
                Icon(Icons.Default.ZoomIn, null, tint = Color.White.copy(alpha = 0.7f))
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(50.dp)) { Text("Cancel", color = Color.White) }
                Button(
                    onClick = {
                        val b = bitmap ?: return@Button
                        // Circle (screen px) → square in photo pixels.
                        val scale = baseScale * zoom
                        val side = circlePx / scale
                        val cx = b.width / 2f - offset.x / scale
                        val cy = b.height / 2f - offset.y / scale
                        val l = (cx - side / 2f).roundToInt()
                        val t = (cy - side / 2f).roundToInt()
                        val s = side.roundToInt()
                        handedOver = true
                        onUpload(b, Rect(l, t, l + s, t + s))
                    },
                    enabled = bitmap != null,
                    modifier = Modifier.weight(1f).height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("Upload") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
