package com.real.pocketprint.ui.passport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class PassportStudioBg(val label: String, val colorInt: Int?) {
    ORIGINAL("Original", null),
    WHITE("White", AndroidColor.WHITE),
    SKY_BLUE("Sky Blue", AndroidColor.parseColor("#BFDFFF")),
    CREAM("Cream", AndroidColor.parseColor("#FAF3E0")),
}

/**
 * On-device ML Kit Subject Segmentation helper for Passport Studio backgrounds.
 * Runs locally via Google Play Services (zero APK bloat, zero cloud upload).
 */
object PassportBgRemover {
    suspend fun segmentForeground(context: Context, sourceUri: Uri): Bitmap =
        withContext(Dispatchers.IO) {
            val bitmap = context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: error("Could not read passport photo.")

            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundBitmap()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)

            try {
                suspendCancellableCoroutine { cont ->
                    segmenter.process(inputImage)
                        .addOnSuccessListener { result ->
                            val fg = result.foregroundBitmap
                            if (fg != null) {
                                cont.resume(fg)
                            } else {
                                cont.resumeWithException(IllegalStateException("Could not detect subject in photo."))
                            }
                        }
                        .addOnFailureListener { error ->
                            cont.resumeWithException(error)
                        }
                }
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
                runCatching { segmenter.close() }
            }
        }

    suspend fun compositeToCacheUri(
        context: Context,
        foreground: Bitmap,
        bg: PassportStudioBg,
    ): Uri = withContext(Dispatchers.IO) {
        val bgColor = bg.colorInt ?: AndroidColor.WHITE
        val output = Bitmap.createBitmap(foreground.width, foreground.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(output)
            canvas.drawColor(bgColor)
            canvas.drawBitmap(foreground, 0f, 0f, null)
            val file = File(context.cacheDir, "passport_bg_${bg.name.lowercase()}.jpg")
            FileOutputStream(file).use { stream ->
                output.compress(Bitmap.CompressFormat.JPEG, 95, stream)
            }
            Uri.fromFile(file)
        } finally {
            output.recycle()
        }
    }
}
