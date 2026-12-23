package com.real.pocketprint.ui.collage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private enum class CollageMode(
    val label: String,
    val subtitle: String,
    val slotCount: Int,
    val isLandscapeSheet: Boolean,
) {
    TWO_IN_ONE("2-in-1", "A4 Landscape · 2× A5 halves", 2, true),
    FOUR_IN_ONE("4-in-1", "A4 Portrait · 4× A6 grid", 4, false),
}

private const val A4_PORTRAIT_W = 2880
private const val A4_PORTRAIT_H = 4128

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollageScreen(
    onBack: () -> Unit,
    onContinueToPrint: (Uri, String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf(CollageMode.TWO_IN_ONE) }
    var cutLines by rememberSaveable { mutableStateOf(true) }
    var slotUris by rememberSaveable { mutableStateOf(List<String?>(4) { null }) }
    var slotRotations by rememberSaveable { mutableStateOf(List(4) { 0 }) }
    var activeSlotIndex by rememberSaveable { mutableIntStateOf(0) }
    var isComposing by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            val idx = activeSlotIndex.coerceIn(0, 3)
            slotUris = slotUris.toMutableList().also { it[idx] = uri.toString() }
            slotRotations = slotRotations.toMutableList().also { it[idx] = 0 }
        }
    }

    val activeSlotCount = mode.slotCount
    val filledCount = slotUris.take(activeSlotCount).count { it != null }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("2-in-1 / Collage", style = MaterialTheme.typography.titleLarge)
                        Text(
                            mode.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // deko ider collage bottom bar ko nav bar ke upar utha diya hai 🧩✨
                        .navigationBarsPadding()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (filledCount > 0) {
                        OutlinedButton(
                            onClick = {
                                slotUris = List(4) { null }
                                slotRotations = List(4) { 0 }
                            },
                            enabled = !isComposing,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                        }
                    }
                    Button(
                        onClick = {
                            if (isComposing || filledCount == 0) return@Button
                            isComposing = true
                            scope.launch {
                                val sheetUri = composeCollageA4Sheet(
                                    context = context,
                                    mode = mode,
                                    uris = slotUris.take(activeSlotCount).map { it?.let(Uri::parse) },
                                    rotations = slotRotations.take(activeSlotCount),
                                    cutLines = cutLines,
                                )
                                isComposing = false
                                if (sheetUri != null) {
                                    val name = if (mode == CollageMode.TWO_IN_ONE) {
                                        "2-in-1 A4 Sheet.png"
                                    } else {
                                        "4-in-1 A4 Grid.png"
                                    }
                                    onContinueToPrint(sheetUri, name, mode.isLandscapeSheet)
                                } else {
                                    Toast.makeText(context, "Could not prepare collage sheet.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        enabled = filledCount > 0 && !isComposing,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        if (isComposing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Preparing A4 sheet…")
                        } else {
                            Icon(Icons.Rounded.GridView, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Continue to Print ($filledCount/$activeSlotCount)")
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CollageMode.entries.forEach { option ->
                    FilterChip(
                        selected = mode == option,
                        onClick = { mode = option },
                        label = { Text(option.label) },
                        leadingIcon = if (mode == option) {
                            { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else {
                            null
                        },
                    )
                }
                Spacer(Modifier.weight(1f))
                FilterChip(
                    selected = cutLines,
                    onClick = { cutLines = !cutLines },
                    label = { Text("Cut lines") },
                )
            }

            Text(
                text = if (mode == CollageMode.TWO_IN_ONE) {
                    "Tap Left or Right half to place 2 pages/photos side-by-side on A4 Landscape."
                } else {
                    "Tap any of the 4 A6 quadrants to build a 4-in-1 A4 sheet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(
                        if (mode.isLandscapeSheet) A4_PORTRAIT_H.toFloat() / A4_PORTRAIT_W else A4_PORTRAIT_W.toFloat() / A4_PORTRAIT_H,
                    ),
                shape = RoundedCornerShape(14.dp),
                color = Color.White,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 3.dp,
            ) {
                if (mode == CollageMode.TWO_IN_ONE) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CollageSlotCell(
                            index = 0,
                            label = "Page 1",
                            uriString = slotUris[0],
                            rotationDeg = slotRotations[0],
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onPick = {
                                activeSlotIndex = 0
                                imagePicker.launch("image/*")
                            },
                            onRotate = {
                                slotRotations = slotRotations.toMutableList().also {
                                    it[0] = (it[0] + 90) % 360
                                }
                            },
                        )
                        if (cutLines) {
                            VerticalDivider(color = Color(0xFFBDBDBD))
                        }
                        CollageSlotCell(
                            index = 1,
                            label = "Page 2",
                            uriString = slotUris[1],
                            rotationDeg = slotRotations[1],
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onPick = {
                                activeSlotIndex = 1
                                imagePicker.launch("image/*")
                            },
                            onRotate = {
                                slotRotations = slotRotations.toMutableList().also {
                                    it[1] = (it[1] + 90) % 360
                                }
                            },
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CollageSlotCell(
                                index = 0,
                                label = "1 · A6",
                                uriString = slotUris[0],
                                rotationDeg = slotRotations[0],
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                onPick = {
                                    activeSlotIndex = 0
                                    imagePicker.launch("image/*")
                                },
                                onRotate = {
                                    slotRotations = slotRotations.toMutableList().also {
                                        it[0] = (it[0] + 90) % 360
                                    }
                                },
                            )
                            if (cutLines) VerticalDivider(color = Color(0xFFBDBDBD))
                            CollageSlotCell(
                                index = 1,
                                label = "2 · A6",
                                uriString = slotUris[1],
                                rotationDeg = slotRotations[1],
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                onPick = {
                                    activeSlotIndex = 1
                                    imagePicker.launch("image/*")
                                },
                                onRotate = {
                                    slotRotations = slotRotations.toMutableList().also {
                                        it[1] = (it[1] + 90) % 360
                                    }
                                },
                            )
                        }
                        if (cutLines) HorizontalDivider(color = Color(0xFFBDBDBD))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CollageSlotCell(
                                index = 2,
                                label = "3 · A6",
                                uriString = slotUris[2],
                                rotationDeg = slotRotations[2],
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                onPick = {
                                    activeSlotIndex = 2
                                    imagePicker.launch("image/*")
                                },
                                onRotate = {
                                    slotRotations = slotRotations.toMutableList().also {
                                        it[2] = (it[2] + 90) % 360
                                    }
                                },
                            )
                            if (cutLines) VerticalDivider(color = Color(0xFFBDBDBD))
                            CollageSlotCell(
                                index = 3,
                                label = "4 · A6",
                                uriString = slotUris[3],
                                rotationDeg = slotRotations[3],
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                onPick = {
                                    activeSlotIndex = 3
                                    imagePicker.launch("image/*")
                                },
                                onRotate = {
                                    slotRotations = slotRotations.toMutableList().also {
                                        it[3] = (it[3] + 90) % 360
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollageSlotCell(
    index: Int,
    label: String,
    uriString: String?,
    rotationDeg: Int,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
    onRotate: () -> Unit,
) {
    val context = LocalContext.current
    val previewBitmap by produceState<Bitmap?>(initialValue = null, uriString, rotationDeg) {
        value = withContext(Dispatchers.IO) {
            uriString?.let { raw ->
                decodeSampledRotated(context, Uri.parse(raw), maxDim = 900, rotationDeg = rotationDeg)
            }
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF3F5FB))
            .clickable(onClick = onPick),
        contentAlignment = Alignment.Center,
    ) {
        if (previewBitmap != null) {
            Image(
                bitmap = previewBitmap!!.asImageBitmap(),
                contentDescription = label,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
                contentScale = ContentScale.Fit,
            )
            Surface(
                onClick = onRotate,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(32.dp),
                shape = CircleShape,
                color = Color(0xCC161923),
                contentColor = Color.White,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.RotateRight, contentDescription = "Rotate $index", modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddPhotoAlternate,
                    contentDescription = null,
                    tint = Color(0xFF1D4ED8),
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF1A1B23),
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Tap to add",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF5A5E72),
                )
            }
        }
    }
}

private fun decodeSampledRotated(
    context: Context,
    uri: Uri,
    maxDim: Int,
    rotationDeg: Int,
): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
        sampleSize *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    } ?: return null
    if (rotationDeg % 360 == 0) return decoded
    val matrix = Matrix().apply { postRotate(rotationDeg.toFloat()) }
    val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (rotated !== decoded) decoded.recycle()
    rotated
}.getOrNull()

private suspend fun composeCollageA4Sheet(
    context: Context,
    mode: CollageMode,
    uris: List<Uri?>,
    rotations: List<Int>,
    cutLines: Boolean,
): Uri? = coroutineScope {
    val decodedBitmaps = uris.mapIndexed { index, uri ->
        async(Dispatchers.IO) {
            uri?.let { decodeSampledRotated(context, it, maxDim = 2200, rotationDeg = rotations[index]) }
        }
    }.awaitAll()

    withContext(Dispatchers.Default) {
        runCatching {
            val sheetW = if (mode.isLandscapeSheet) A4_PORTRAIT_H else A4_PORTRAIT_W
            val sheetH = if (mode.isLandscapeSheet) A4_PORTRAIT_W else A4_PORTRAIT_H
            val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
            try {
                val canvas = AndroidCanvas(sheet)
                canvas.drawColor(AndroidColor.WHITE)
                val margin = 48f
                val gap = 48f

                val rects: List<RectF> = if (mode == CollageMode.TWO_IN_ONE) {
                    val cellW = (sheetW - margin * 2f - gap) / 2f
                    val cellH = sheetH - margin * 2f
                    listOf(
                        RectF(margin, margin, margin + cellW, margin + cellH),
                        RectF(margin + cellW + gap, margin, margin + cellW * 2f + gap, margin + cellH),
                    )
                } else {
                    val cellW = (sheetW - margin * 2f - gap) / 2f
                    val cellH = (sheetH - margin * 2f - gap) / 2f
                    listOf(
                        RectF(margin, margin, margin + cellW, margin + cellH),
                        RectF(margin + cellW + gap, margin, margin + cellW * 2f + gap, margin + cellH),
                        RectF(margin, margin + cellH + gap, margin + cellW, margin + cellH * 2f + gap),
                        RectF(margin + cellW + gap, margin + cellH + gap, margin + cellW * 2f + gap, margin + cellH * 2f + gap),
                    )
                }

                val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                decodedBitmaps.forEachIndexed { index, bmp ->
                    if (bmp == null || index >= rects.size) return@forEachIndexed
                    val cell = rects[index]
                    val scale = minOf(cell.width() / bmp.width, cell.height() / bmp.height)
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    val left = cell.left + (cell.width() - drawW) / 2f
                    val top = cell.top + (cell.height() - drawH) / 2f
                    canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), bitmapPaint)
                }

                if (cutLines) {
                    val cutPaint = Paint().apply {
                        color = AndroidColor.LTGRAY
                        style = Paint.Style.STROKE
                        strokeWidth = 3f
                        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
                    }
                    val midX = sheetW / 2f
                    canvas.drawLine(midX, 0f, midX, sheetH.toFloat(), cutPaint)
                    if (mode == CollageMode.FOUR_IN_ONE) {
                        val midY = sheetH / 2f
                        canvas.drawLine(0f, midY, sheetW.toFloat(), midY, cutPaint)
                    }
                }

                val outFile = File(context.cacheDir, "collage_a4_${System.currentTimeMillis()}.png")
                FileOutputStream(outFile).use { stream ->
                    sheet.compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
                Uri.fromFile(outFile)
            } finally {
                sheet.recycle()
            }
        }.getOrNull().also {
            decodedBitmaps.forEach { it?.recycle() }
        }
    }
}
