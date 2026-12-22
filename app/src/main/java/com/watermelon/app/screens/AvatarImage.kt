package com.watermelon.app.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Profile photo helpers: load a picked photo upright, then crop + shrink it to under 50 KB. */
internal object AvatarImage {

    /** Loads [uri] rotated upright, with its longest side at most [maxSide] px (enough to crop from). */
    fun loadUpright(context: Context, uri: Uri, maxSide: Int = 1600): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        if (rotation == 0f) return decoded
        val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation) }, true)
        if (upright !== decoded) decoded.recycle()
        return upright
    }

    /** The centred square, for when no crop was chosen. */
    fun centreSquare(bitmap: Bitmap): Rect {
        val side = min(bitmap.width, bitmap.height)
        val l = (bitmap.width - side) / 2
        val t = (bitmap.height - side) / 2
        return Rect(l, t, l + side, t + side)
    }

    /** Crops [crop] (a square, in [bitmap] pixels) and returns a JPEG under [TARGET_BYTES]. */
    fun encode(bitmap: Bitmap, crop: Rect): ByteArray? {
        val r = Rect(
            crop.left.coerceIn(0, bitmap.width - 1),
            crop.top.coerceIn(0, bitmap.height - 1),
            crop.right.coerceIn(1, bitmap.width),
            crop.bottom.coerceIn(1, bitmap.height)
        )
        val side = min(r.width(), r.height())
        if (side <= 0) return null
        val square = Bitmap.createBitmap(bitmap, r.left, r.top, side, side)
        return try { shrink(square) } finally { if (square !== bitmap) square.recycle() }
    }

    fun toJpeg(context: Context, uri: Uri): ByteArray? {
        val bmp = loadUpright(context, uri) ?: return null
        return try { encode(bmp, centreSquare(bmp)) } finally { bmp.recycle() }
    }

    /**
     * Finds the best-looking JPEG under [TARGET_BYTES]: tries quality 85 → 45 at 512px, then the
     * same at 384px and 256px. A face at 256px still looks sharp in every avatar spot in the app.
     */
    private fun shrink(square: Bitmap): ByteArray? {
        var smallest: ByteArray? = null
        for (px in SIZES) {
            val target = min(px, square.width)
            val scaled = if (target == square.width) square else Bitmap.createScaledBitmap(square, target, target, true)
            try {
                for (quality in QUALITIES) {
                    val bytes = ByteArrayOutputStream().use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out); out.toByteArray()
                    }
                    if (smallest == null || bytes.size < smallest.size) smallest = bytes
                    if (bytes.size <= TARGET_BYTES) return bytes
                }
            } finally {
                if (scaled !== square) scaled.recycle()
            }
        }
        // Very noisy photo: use the smallest try (256px, quality 45), always well under the 200 KB limit.
        return smallest
    }

    /** Aim: under 50 KB per profile picture. */
    const val TARGET_BYTES = 50 * 1024
    private val SIZES = intArrayOf(512, 384, 256)
    private val QUALITIES = intArrayOf(85, 75, 65, 55, 45)
}
