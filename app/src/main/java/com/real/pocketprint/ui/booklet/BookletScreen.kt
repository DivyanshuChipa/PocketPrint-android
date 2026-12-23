package com.real.pocketprint.ui.booklet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.PictureAsPdf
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private enum class BookletMode(val label: String, val subtitle: String) {
    DIARY("Foldable Diary", "Saddle-stitch booklet (Fronts + Backs)"),
    SIMPLE_2UP("Simple 2-Up", "2 pages side-by-side per A4 sheet"),
}

private data class ImposedSheet(
    val sheetNumber: Int,
    val frontLeft: Int?,  // 1-based page number, null = blank padding page
    val frontRight: Int?,
    val backLeft: Int? = null,
    val backRight: Int? = null,
)

private const val A4_LANDSCAPE_PT_W = 842
private const val A4_LANDSCAPE_PT_H = 595
private const val RENDER_SCALE = 2f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookletScreen(
    onBack: () -> Unit,
    onOpenPrintPreview: (Uri, String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceName by rememberSaveable { mutableStateOf("") }
    var totalPages by rememberSaveable { mutableIntStateOf(0) }
    var mode by rememberSaveable { mutableStateOf(BookletMode.DIARY) }
    var showFoldLine by rememberSaveable { mutableStateOf(true) }

    var frontPdfUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var backPdfUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var isGenerating by remember { mutableStateOf(false) }

    val pdfPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            sourceUriString = uri.toString()
            sourceName = queryDisplayName(context, uri)
            frontPdfUriString = null
            backPdfUriString = null
            scope.launch {
                val count = withContext(Dispatchers.IO) { readPdfPageCount(context, uri) }
                totalPages = count
                if (count <= 0) {
                    Toast.makeText(context, "Could not read PDF pages.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val sheets = remember(totalPages, mode) {
        if (totalPages > 0) buildImposedSheets(totalPages, mode == BookletMode.DIARY) else emptyList()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Booklet / Diary", style = MaterialTheme.typography.titleLarge)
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
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // deko ider booklet/diary buttons ko nav bar ke upar safe rakha hai 📖✨
                        .navigationBarsPadding()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (frontPdfUriString == null) {
                        Button(
                            enabled = totalPages > 0 && !isGenerating,
                            onClick = {
                                val srcUri = sourceUriString?.let(Uri::parse) ?: return@Button
                                isGenerating = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        generateBookletPdfs(
                                            context = context,
                                            sourceUri = srcUri,
                                            sheets = sheets,
                                            isDiary = mode == BookletMode.DIARY,
                                            showFoldLine = showFoldLine,
                                        )
                                    }
                                    isGenerating = false
                                    if (result != null) {
                                        frontPdfUriString = result.first.toString()
                                        backPdfUriString = result.second?.toString()
                                        if (mode == BookletMode.SIMPLE_2UP) {
                                            onOpenPrintPreview(result.first, "2-Up · $sourceName")
                                        }
                                    } else {
                                        Toast.makeText(context, "Could not generate booklet PDF.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            if (isGenerating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Building ${sheets.size} A4 sheet${if (sheets.size == 1) "" else "s"}…")
                            } else {
                                Icon(Icons.Rounded.AutoStories, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (mode == BookletMode.DIARY) {
                                        "Prepare Diary (${sheets.size} sheet${if (sheets.size == 1) "" else "s"})"
                                    } else {
                                        "Prepare 2-Up PDF (${sheets.size} sheet${if (sheets.size == 1) "" else "s"})"
                                    },
                                )
                            }
                        }
                    } else if (mode == BookletMode.DIARY) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    frontPdfUriString?.let {
                                        onOpenPrintPreview(Uri.parse(it), "Diary Fronts · $sourceName")
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.FlipToFront, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("1. Fronts")
                            }
                            OutlinedButton(
                                onClick = {
                                    backPdfUriString?.let {
                                        onOpenPrintPreview(Uri.parse(it), "Diary Backs · $sourceName")
                                    }
                                },
                                enabled = backPdfUriString != null,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.FlipToBack, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("2. Backs")
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                frontPdfUriString?.let {
                                    onOpenPrintPreview(Uri.parse(it), "2-Up · $sourceName")
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.PictureAsPdf, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Open 2-Up Print Preview")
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
            Surface(
                onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (sourceUriString == null) "Select PDF Document" else sourceName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (totalPages > 0) {
                                "$totalPages page${if (totalPages == 1) "" else "s"} · Tap to change"
                            } else {
                                "Tap to pick a multi-page PDF"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookletMode.entries.forEach { option ->
                    FilterChip(
                        selected = mode == option,
                        onClick = {
                            mode = option
                            frontPdfUriString = null
                            backPdfUriString = null
                        },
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
                    selected = showFoldLine,
                    onClick = {
                        showFoldLine = !showFoldLine
                        frontPdfUriString = null
                        backPdfUriString = null
                    },
                    label = { Text("Fold line") },
                )
            }

            if (mode == BookletMode.DIARY) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                ) {
                    Text(
                        text = "Diary Print Guide: First print Fronts, then flip the printed stack without rotating and re-insert into the tray to print Backs. Fold all sheets in half to make a booklet!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (sheets.isNotEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Sheet Layout (${sheets.size} A4 Landscape sheet${if (sheets.size == 1) "" else "s"})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        sheets.take(8).forEach { sheet ->
                            val fmt: (Int?) -> String = { p -> p?.toString() ?: "Blank" }
                            if (mode == BookletMode.DIARY) {
                                Text(
                                    text = "Sheet ${sheet.sheetNumber}:  Front [${fmt(sheet.frontLeft)} | ${fmt(sheet.frontRight)}]   ·   Back [${fmt(sheet.backLeft)} | ${fmt(sheet.backRight)}]",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Text(
                                    text = "Sheet ${sheet.sheetNumber}:  [${fmt(sheet.frontLeft)} | ${fmt(sheet.frontRight)}]",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (sheets.size > 8) {
                            Text(
                                text = "+ ${sheets.size - 8} more sheet(s)…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildImposedSheets(totalPages: Int, isDiary: Boolean): List<ImposedSheet> {
    if (!isDiary) {
        val sheets = mutableListOf<ImposedSheet>()
        var page = 1
        var sheetNum = 1
        while (page <= totalPages) {
            val left = page
            val right = if (page + 1 <= totalPages) page + 1 else null
            sheets.add(ImposedSheet(sheetNum++, frontLeft = left, frontRight = right))
            page += 2
        }
        return sheets
    }
    val padded = ((totalPages + 3) / 4) * 4
    val sheetCount = padded / 4
    return (0 until sheetCount).map { i ->
        val fLeft = padded - (2 * i)
        val fRight = 1 + (2 * i)
        val bLeft = 2 + (2 * i)
        val bRight = padded - (2 * i) - 1
        ImposedSheet(
            sheetNumber = i + 1,
            frontLeft = fLeft.takeIf { it <= totalPages },
            frontRight = fRight.takeIf { it <= totalPages },
            backLeft = bLeft.takeIf { it <= totalPages },
            backRight = bRight.takeIf { it <= totalPages },
        )
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            cursor.getString(idx)?.let { return it }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Selected.pdf"
}

private fun readPdfPageCount(context: Context, uri: Uri): Int = runCatching {
    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
        PdfRenderer(pfd).use { it.pageCount }
    } ?: 0
}.getOrDefault(0)

private fun generateBookletPdfs(
    context: Context,
    sourceUri: Uri,
    sheets: List<ImposedSheet>,
    isDiary: Boolean,
    showFoldLine: Boolean,
): Pair<Uri, Uri?>? = runCatching {
    context.contentResolver.openFileDescriptor(sourceUri, "r")?.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            val frontFile = File(context.cacheDir, "booklet_fronts_${System.currentTimeMillis()}.pdf")
            writeSidePdf(
                renderer = renderer,
                pairs = sheets.map { it.frontLeft to it.frontRight },
                outFile = frontFile,
                showFoldLine = showFoldLine,
            )
            val backUri = if (isDiary) {
                val backFile = File(context.cacheDir, "booklet_backs_${System.currentTimeMillis()}.pdf")
                writeSidePdf(
                    renderer = renderer,
                    pairs = sheets.map { it.backLeft to it.backRight },
                    outFile = backFile,
                    showFoldLine = showFoldLine,
                )
                Uri.fromFile(backFile)
            } else {
                null
            }
            Uri.fromFile(frontFile) to backUri
        }
    }
}.getOrNull()

private fun writeSidePdf(
    renderer: PdfRenderer,
    pairs: List<Pair<Int?, Int?>>,
    outFile: File,
    showFoldLine: Boolean,
) {
    val doc = PdfDocument()
    val margin = 18f
    val gap = 24f
    val cellW = (A4_LANDSCAPE_PT_W - margin * 2f - gap) / 2f
    val cellH = A4_LANDSCAPE_PT_H - margin * 2f
    val leftCell = RectF(margin, margin, margin + cellW, margin + cellH)
    val rightCell = RectF(margin + cellW + gap, margin, margin + cellW * 2f + gap, margin + cellH)
    val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val linePaint = Paint().apply {
        color = AndroidColor.LTGRAY
        style = Paint.Style.STROKE
        strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    try {
        pairs.forEachIndexed { idx, (leftPage, rightPage) ->
            val pageInfo = PdfDocument.PageInfo.Builder(A4_LANDSCAPE_PT_W, A4_LANDSCAPE_PT_H, idx + 1).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(AndroidColor.WHITE)
            leftPage?.let { drawPdfPageIntoCell(renderer, it - 1, canvas, leftCell, bmpPaint) }
            rightPage?.let { drawPdfPageIntoCell(renderer, it - 1, canvas, rightCell, bmpPaint) }
            if (showFoldLine) {
                val midX = A4_LANDSCAPE_PT_W / 2f
                canvas.drawLine(midX, 0f, midX, A4_LANDSCAPE_PT_H.toFloat(), linePaint)
            }
            doc.finishPage(page)
        }
        FileOutputStream(outFile).use { doc.writeTo(it) }
    } finally {
        doc.close()
    }
}

private fun drawPdfPageIntoCell(
    renderer: PdfRenderer,
    zeroBasedIndex: Int,
    canvas: Canvas,
    cell: RectF,
    paint: Paint,
) {
    if (zeroBasedIndex !in 0 until renderer.pageCount) return
    renderer.openPage(zeroBasedIndex).use { srcPage ->
        val scale = minOf(cell.width() / srcPage.width, cell.height() / srcPage.height)
        val drawW = srcPage.width * scale
        val drawH = srcPage.height * scale
        val bmpW = (drawW * RENDER_SCALE).toInt().coerceAtLeast(1)
        val bmpH = (drawH * RENDER_SCALE).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bmp).drawColor(AndroidColor.WHITE)
            srcPage.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
            val left = cell.left + (cell.width() - drawW) / 2f
            val top = cell.top + (cell.height() - drawH) / 2f
            canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
        } finally {
            bmp.recycle()
        }
    }
}
