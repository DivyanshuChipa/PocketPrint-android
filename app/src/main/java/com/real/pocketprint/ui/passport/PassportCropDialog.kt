package com.real.pocketprint.ui.passport

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val PASSPORT_RATIO = 35f / 45f
const val PASSPORT_OUTPUT_WIDTH_PX = 496
const val PASSPORT_OUTPUT_HEIGHT_PX = 638

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassportCropDialog(
    sourceUri: Uri,
    onDismiss: () -> Unit,
    onCropped: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rotationDegrees by remember(sourceUri) { mutableIntStateOf(0) }
    var userScale by remember(sourceUri) { mutableFloatStateOf(1f) }
    var offsetX by remember(sourceUri) { mutableFloatStateOf(0f) }
    var offsetY by remember(sourceUri) { mutableFloatStateOf(0f) }
    var isSaving by remember { mutableStateOf(false) }

    val baseBitmap by produceState<Bitmap?>(initialValue = null, sourceUri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, bounds)
                    var sampleSize = 1
                    while (bounds.outWidth / sampleSize > 2400 || bounds.outHeight / sampleSize > 2400) {
                        sampleSize *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, opts)
                    }
                }
            }.getOrNull()
        }
    }

    val rotatedBitmap = remember(baseBitmap, rotationDegrees) {
        val src = baseBitmap ?: return@remember null
        if (rotationDegrees % 360 == 0) return@remember src
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    DisposableEffect(rotatedBitmap, baseBitmap) {
        onDispose {
            if (rotatedBitmap != null && rotatedBitmap !== baseBitmap && !rotatedBitmap.isRecycled) {
                rotatedBitmap.recycle()
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            containerColor = Color(0xFF101218),
            topBar = {
                TopAppBar(
                    title = { Text("Crop Passport (35 × 45 mm)", color = Color.White) },
                    modifier = Modifier.statusBarsPadding(),
                    navigationIcon = {
                        IconButton(enabled = !isSaving, onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = Color.White)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF101218)),
                )
            },
            bottomBar = {
                Surface(
                    color = Color(0xFF181B24),
                    // deko ider Rotate/Reset/Done buttons ko nav bar ke upar utha diya hai ✨
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !isSaving && rotatedBitmap != null,
                            onClick = {
                                rotationDegrees = (rotationDegrees + 90) % 360
                                userScale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                        ) {
                            Icon(Icons.Rounded.RotateRight, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text("Rotate", color = Color.White)
                        }
                        OutlinedButton(
                            enabled = !isSaving && rotatedBitmap != null,
                            onClick = {
                                userScale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            },
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text("Reset", color = Color.White)
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize(),
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF101218))
                        .pointerInput(rotatedBitmap) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                userScale = (userScale * zoom).coerceIn(0.6f, 5f)
                                offsetX += pan.x
                                offsetY += pan.y
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val density = LocalDensity.current
                    val containerW = with(density) { maxWidth.toPx() }
                    val containerH = with(density) { maxHeight.toPx() }
                    val maxCropW = containerW * 0.82f
                    val maxCropH = containerH * 0.72f
                    val cropW = minOf(maxCropW, maxCropH * PASSPORT_RATIO)
                    val cropH = cropW / PASSPORT_RATIO

                    val bmp = rotatedBitmap
                    if (bmp != null) {
                        val baseScale = maxOf(cropW / bmp.width.toFloat(), cropH / bmp.height.toFloat())
                        val totalScale = baseScale * userScale
                        val drawW = with(density) { (bmp.width * baseScale).toDp() }
                        val drawH = with(density) { (bmp.height * baseScale).toDp() }

                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Passport crop preview",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .width(drawW)
                                .height(drawH)
                                .graphicsLayer(
                                    scaleX = userScale,
                                    scaleY = userScale,
                                    translationX = offsetX,
                                    translationY = offsetY,
                                ),
                        )

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val left = (size.width - cropW) / 2f
                            val top = (size.height - cropH) / 2f
                            val cropRect = Rect(Offset(left, top), Size(cropW, cropH))
                            val holePath = Path().apply { addRect(cropRect) }
                            clipPath(holePath, clipOp = ClipOp.Difference) {
                                drawRect(Color.Black.copy(alpha = 0.62f))
                            }
                            drawRect(
                                color = Color.White,
                                topLeft = cropRect.topLeft,
                                size = cropRect.size,
                                style = Stroke(width = 2.dp.toPx()),
                            )

                            // Subtle on-screen head-and-shoulder alignment guide (not saved to output)
                            val guideStroke = Stroke(
                                width = 1.2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                            )
                            val ovalW = cropW * 0.56f
                            val ovalH = cropH * 0.50f
                            drawOval(
                                color = Color.White.copy(alpha = 0.5f),
                                topLeft = Offset(left + (cropW - ovalW) / 2f, top + cropH * 0.12f),
                                size = Size(ovalW, ovalH),
                                style = guideStroke,
                            )
                            val shoulderY = top + cropH * 0.72f
                            drawLine(
                                color = Color.White.copy(alpha = 0.4f),
                                start = Offset(left + cropW * 0.12f, shoulderY),
                                end = Offset(left + cropW * 0.88f, shoulderY),
                                strokeWidth = 1.2.dp.toPx(),
                            )
                        }

                        Button(
                            enabled = !isSaving,
                            onClick = {
                                isSaving = true
                                scope.launch {
                                    val savedUri = withContext(Dispatchers.IO) {
                                        renderAndSaveCroppedPassport(
                                            cacheDir = context.cacheDir,
                                            bmp = bmp,
                                            cropW = cropW,
                                            totalScale = totalScale,
                                            offsetX = offsetX,
                                            offsetY = offsetY,
                                        )
                                    }
                                    isSaving = false
                                    if (savedUri != null) {
                                        onCropped(savedUri)
                                    }
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp),
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .width(18.dp)
                                        .height(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.Rounded.Done, contentDescription = null)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(if (isSaving) "Cropping…" else "Done")
                        }
                    } else {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            }
        }
    }
}

private fun renderAndSaveCroppedPassport(
    cacheDir: File,
    bmp: Bitmap,
    cropW: Float,
    totalScale: Float,
    offsetX: Float,
    offsetY: Float,
): Uri? = runCatching {
    val output = Bitmap.createBitmap(PASSPORT_OUTPUT_WIDTH_PX, PASSPORT_OUTPUT_HEIGHT_PX, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(output)
    canvas.drawColor(AndroidColor.WHITE)

    val outScale = PASSPORT_OUTPUT_WIDTH_PX.toFloat() / cropW.coerceAtLeast(1f)
    val matrix = Matrix().apply {
        postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        postScale(totalScale * outScale, totalScale * outScale)
        postTranslate(
            PASSPORT_OUTPUT_WIDTH_PX / 2f + offsetX * outScale,
            PASSPORT_OUTPUT_HEIGHT_PX / 2f + offsetY * outScale,
        )
    }
    canvas.drawBitmap(bmp, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))

    val outFile = File(cacheDir, "passport_cropped_${System.currentTimeMillis()}.png")
    FileOutputStream(outFile).use { stream ->
        output.compress(Bitmap.CompressFormat.PNG, 100, stream)
    }
    output.recycle()
    Uri.fromFile(outFile)
}.getOrNull()
