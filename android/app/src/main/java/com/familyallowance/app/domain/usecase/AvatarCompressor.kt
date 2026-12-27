package com.familyallowance.app.domain.usecase

import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream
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
                        scaled.compress(format, quality, out)
                        val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        if (encoded.length < MAX_BASE64_CHARS) {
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
