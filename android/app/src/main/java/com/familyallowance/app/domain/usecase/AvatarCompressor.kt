package com.familyallowance.app.domain.usecase

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

data class CompressedAvatar(
    val mimeType: String,
    val base64: String,
    val width: Int,
    val height: Int,
)

/**
 * Center-crops and scales a profile bitmap to <= 128x128 WebP, iteratively reducing quality
 * and dimensions until Base64 length is strictly < 45,000 characters (safely below the
 * 50,000-character Google Sheets cell limit).
 */
object AvatarCompressor {

    const val MAX_BASE64_CHARS = 45_000
    const val MIME_WEBP = "image/webp"
    private const val MAX_DECODE_DIMENSION = 512

    /**
     * Safely decodes a content Uri on a background thread using a software bitmap
     * allocator (required on Android 9+ where ImageDecoder defaults to HARDWARE)
     * and downsamples large photos before compressing.
     */
    fun decodeAndCompress(context: Context, uri: Uri): CompressedAvatar {
        val bitmap: Bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val maxSide = max(info.size.width, info.size.height)
                if (maxSide > MAX_DECODE_DIMENSION) {
                    val sample = max(1, maxSide / MAX_DECODE_DIMENSION)
                    decoder.setTargetSampleSize(sample)
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sampleSize = 1
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            while (maxSide / (sampleSize * 2) >= MAX_DECODE_DIMENSION) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: throw IllegalArgumentException("Could not open selected image")
        }

        return try {
            compress(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun compress(source: Bitmap): CompressedAvatar {
        val side = min(source.width, source.height)
        val xOffset = (source.width - side) / 2
        val yOffset = (source.height - side) / 2
        val square = Bitmap.createBitmap(source, xOffset, yOffset, side, side)

        val dimensions = listOf(128, 96, 64)
        val qualities = listOf(85, 75, 65, 55, 45, 35, 25, 15)

        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

        try {
            for (targetDim in dimensions) {
                val scaled = if (square.width == targetDim && square.height == targetDim) {
                    square
                } else {
                    Bitmap.createScaledBitmap(square, targetDim, targetDim, true)
                }
                try {
                    for (quality in qualities) {
                        val out = ByteArrayOutputStream()
                        if (!scaled.compress(format, quality, out)) continue
                        val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        if (encoded.isNotEmpty() && encoded.length < MAX_BASE64_CHARS) {
                            return CompressedAvatar(
                                mimeType = MIME_WEBP,
                                base64 = encoded,
                                width = targetDim,
                                height = targetDim,
                            )
                        }
                    }
                } finally {
                    if (scaled !== square) {
                        scaled.recycle()
                    }
                }
            }
        } finally {
            if (square !== source) {
                square.recycle()
            }
        }

        throw IllegalStateException("Unable to compress avatar below $MAX_BASE64_CHARS Base64 characters")
    }
}
