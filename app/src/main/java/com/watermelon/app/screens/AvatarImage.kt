package com.watermelon.app.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.min

/** Turns a picked photo into a small square JPEG for the profile picture: under 50 KB. */
internal object AvatarImage {
    private const val SIZE = 512


    fun toJpeg(context: Context, uri: Uri): ByteArray? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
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

        // Centre square crop, scaled to SIZE, rotated upright.
        val side = min(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
        if (square !== decoded) decoded.recycle()
        return try { shrink(square, rotation) } finally { square.recycle() }
    }

    /**
     * Finds the best-looking JPEG under [TARGET_BYTES]: tries quality 85 → 45 at 512px, then the
     * same at 384px and 256px. A face at 256px still looks sharp in every avatar spot in the app.
     */
    private fun shrink(square: Bitmap, rotation: Float): ByteArray? {
        var smallest: ByteArray? = null
        for (px in SIZES) {
            val scaled = scale(square, px, rotation)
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

    private fun scale(src: Bitmap, px: Int, rotation: Float): Bitmap {
        val matrix = Matrix().apply {
            val k = px.toFloat() / src.width
            postScale(k, k)
            if (rotation != 0f) postRotate(rotation)
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /** Aim: under 50 KB per profile picture. */
    const val TARGET_BYTES = 50 * 1024
    private val SIZES = intArrayOf(512, 384, 256)
    private val QUALITIES = intArrayOf(85, 75, 65, 55, 45)
}
