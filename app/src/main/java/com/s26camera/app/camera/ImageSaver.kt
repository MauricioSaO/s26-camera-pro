package com.s26camera.app.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SavedPhotoResult(
    val uri: Uri?,
    val thumbnail: Bitmap?,
    val finalMegapixelsLabel: String? = null
)

object ImageSaver {

    fun saveCapturedImage(
        context: Context,
        imageProxy: ImageProxy,
        softwareZoomScale: Float,
        mirrorHorizontally: Boolean,
        aspectRatio: CameraAspectRatio,
        photoResolution: PhotoResolutionOption,
        jpegQuality: Int
    ): SavedPhotoResult {
        return try {
            val buffer = imageProxy.planes[0].buffer
            val rawBytes = ByteArray(buffer.remaining())
            buffer.get(rawBytes)

            val origPixels = imageProxy.width.toLong() * imageProxy.height.toLong()
            val needsSquareCrop = aspectRatio == CameraAspectRatio.RATIO_1_1

            // Check if user selected 24M or 12M while sensor delivered higher (e.g. 50MP),
            // or selected 24M/50M when HAL capped third-party apps at 12MP.
            val targetPixels = photoResolution.targetPixels.toLong()
            val needsResize = when (photoResolution) {
                PhotoResolutionOption.RES_12M -> origPixels > 15_000_000L
                PhotoResolutionOption.RES_24M -> origPixels > 27_000_000L || origPixels in 10_000_000L..20_000_000L
                PhotoResolutionOption.RES_50M -> origPixels in 10_000_000L..42_000_000L
            }

            val needsTransform = softwareZoomScale > 1.01f ||
                mirrorHorizontally ||
                needsSquareCrop ||
                needsResize
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees

            var outWidth = imageProxy.width
            var outHeight = imageProxy.height

            val finalBytes: ByteArray = if (!needsTransform) {
                rawBytes
            } else {
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                    ?: return SavedPhotoResult(null, null)

                val oriented = if (rotationDegrees != 0 || mirrorHorizontally) {
                    val matrix = Matrix().apply {
                        if (rotationDegrees != 0) {
                            postRotate(rotationDegrees.toFloat())
                        }
                        if (mirrorHorizontally) {
                            postScale(-1f, 1f)
                        }
                    }
                    Bitmap.createBitmap(
                        decoded, 0, 0, decoded.width, decoded.height, matrix, true
                    ).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }

                val zoomed = if (softwareZoomScale > 1.01f) {
                    val cropWidth = (oriented.width / softwareZoomScale)
                        .toInt()
                        .coerceIn(1, oriented.width)
                    val cropHeight = (oriented.height / softwareZoomScale)
                        .toInt()
                        .coerceIn(1, oriented.height)
                    val left = ((oriented.width - cropWidth) / 2).coerceAtLeast(0)
                    val top = ((oriented.height - cropHeight) / 2).coerceAtLeast(0)

                    Bitmap.createBitmap(oriented, left, top, cropWidth, cropHeight).also {
                        if (it !== oriented) oriented.recycle()
                    }
                } else {
                    oriented
                }

                val aspectCropped = if (needsSquareCrop && zoomed.width != zoomed.height) {
                    val side = min(zoomed.width, zoomed.height)
                    val left = ((zoomed.width - side) / 2).coerceAtLeast(0)
                    val top = ((zoomed.height - side) / 2).coerceAtLeast(0)
                    Bitmap.createBitmap(zoomed, left, top, side, side).also {
                        if (it !== zoomed) zoomed.recycle()
                    }
                } else {
                    zoomed
                }

                val curPixels = aspectCropped.width.toLong() * aspectCropped.height.toLong()
                val finalBitmap = if (needsResize && curPixels > 0L && softwareZoomScale <= 1.05f) {
                    val scale = sqrt(targetPixels.toDouble() / curPixels.toDouble())
                        .coerceIn(0.45, 2.05)
                    if (kotlin.math.abs(scale - 1.0) > 0.06) {
                        val targetW = (aspectCropped.width * scale).roundToInt().coerceAtLeast(1)
                        val targetH = (aspectCropped.height * scale).roundToInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(aspectCropped, targetW, targetH, true).also {
                            if (it !== aspectCropped) aspectCropped.recycle()
                        }
                    } else {
                        aspectCropped
                    }
                } else {
                    aspectCropped
                }

                outWidth = finalBitmap.width
                outHeight = finalBitmap.height

                val out = ByteArrayOutputStream()
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(80, 100), out)
                finalBitmap.recycle()
                out.toByteArray()
            }

            val mpLabel = String.format(Locale.US, "%.0fM", (outWidth.toLong() * outHeight.toLong()) / 1_000_000f)
            val uri = writeJpegToMediaStore(context, finalBytes)
            val thumb = decodeThumbnail(finalBytes, rotationDegrees, mirrorHorizontally, needsTransform)
            SavedPhotoResult(uri, thumb, mpLabel)
        } finally {
            imageProxy.close()
        }
    }

    fun createRawOutputOptions(context: Context): ImageCapture.OutputFileOptions {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
            .format(System.currentTimeMillis())
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "S26_RAW_$timestamp.dng")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/x-adobe-dng")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/S26Camera"
                )
            }
        }
        return ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ).build()
    }

    private fun decodeThumbnail(
        jpegBytes: ByteArray,
        rotationDegrees: Int,
        mirrorHorizontally: Boolean,
        alreadyTransformed: Boolean
    ): Bitmap? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
            val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
                ?: return null
            if (alreadyTransformed || (rotationDegrees == 0 && !mirrorHorizontally)) {
                return bmp
            }
            val matrix = Matrix().apply {
                if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
                if (mirrorHorizontally) postScale(-1f, 1f)
            }
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true).also {
                if (it !== bmp) bmp.recycle()
            }
        }.getOrNull()
    }

    private fun writeJpegToMediaStore(context: Context, bytes: ByteArray): Uri? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
            .format(System.currentTimeMillis())
        val displayName = "S26_$timestamp.jpg"

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/S26Camera"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            ?: return null

        resolver.openOutputStream(uri)?.use { stream ->
            stream.write(bytes)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            contentValues.clear()
            contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, contentValues, null, null)
        }

        return uri
    }
}
