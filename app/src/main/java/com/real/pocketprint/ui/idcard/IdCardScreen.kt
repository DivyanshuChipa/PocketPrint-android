package com.real.pocketprint.ui.idcard

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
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
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DocumentScanner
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.unit.dp
import com.real.pocketprint.printer.PaperProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val CR80_ASPECT_RATIO = 85.6f / 54f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdCardScreen(
    onBack: () -> Unit,
    onContinueToPreview: (sheetUri: Uri) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isComposing by rememberSaveable { mutableStateOf(false) }
    var frontRawUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var backRawUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var frontUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var backUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var cropTargetSide by rememberSaveable { mutableStateOf<String?>(null) }
    var scanTargetSide by rememberSaveable { mutableStateOf<String?>(null) }
    val frontUri = frontUriString?.let(Uri::parse)
    val backUri = backUriString?.let(Uri::parse)

    val scannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val targetSide = scanTargetSide
        scanTargetSide = null
        if (result.resultCode == Activity.RESULT_OK && targetSide != null) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pageUri = scanResult?.pages?.firstOrNull()?.imageUri
            if (pageUri != null) {
                if (targetSide == "front") {
                    frontRawUriString = pageUri.toString()
                } else {
                    backRawUriString = pageUri.toString()
                }
                cropTargetSide = targetSide
            } else {
                Toast.makeText(context, "Scan did not produce an image.", Toast.LENGTH_SHORT).show()
            }
        } else if (result.resultCode != Activity.RESULT_CANCELED && result.resultCode != Activity.RESULT_OK) {
            Toast.makeText(context, "ID card scan failed.", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchScanner(side: String) {
        val activity = context.findActivity()
        if (activity == null) {
            Toast.makeText(context, "Unable to open scanner.", Toast.LENGTH_SHORT).show()
            return
        }
        scanTargetSide = side
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setGalleryImportAllowed(true)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(activity)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                scanTargetSide = null
                Toast.makeText(
                    context,
                    "Scanner unavailable: ${error.localizedMessage ?: "Google Play Services required"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
    }

    val frontPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        uri?.let {
            frontRawUriString = it.toString()
            cropTargetSide = "front"
        }
    }

    val backPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        uri?.let {
            backRawUriString = it.toString()
            cropTargetSide = "back"
        }
    }

    val activeCropUri = when (cropTargetSide) {
        "front" -> frontRawUriString?.let(Uri::parse)
        "back" -> backRawUriString?.let(Uri::parse)
        else -> null
    }
    if (cropTargetSide != null && activeCropUri != null) {
        val side = cropTargetSide!!
        IdCardCropDialog(
            title = if (side == "front") "Front Side" else "Back Side",
            sourceUri = activeCropUri,
            outputFilePrefix = "id_${side}_cropped",
            onDismiss = { cropTargetSide = null },
            onCropped = { croppedUri ->
                if (side == "front") {
                    frontUriString = croppedUri.toString()
                } else {
                    backUriString = croppedUri.toString()
                }
                cropTargetSide = null
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("ID Card Print") },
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
                tonalElevation = 3.dp,
                color = MaterialTheme.colorScheme.surface,
                // deko ider ID Card bottom button ko nav bar ke upar safe rakha hai 🪪✨
                modifier = Modifier.navigationBarsPadding(),
            ) {
                Button(
                    enabled = !isComposing && frontUri != null && backUri != null,
                    onClick = {
                        if (frontUri != null && backUri != null) {
                            isComposing = true
                            scope.launch {
                                val sheetUri = withContext(Dispatchers.IO) {
                                    composeIdCardA6Sheet(context, frontUri, backUri)
                                }
                                isComposing = false
                                if (sheetUri != null) {
                                    onContinueToPreview(sheetUri)
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .height(52.dp),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    if (isComposing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(Icons.Rounded.CreditCard, contentDescription = null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (isComposing) "Preparing A6 Sheet…" else "Continue to A6 Preview")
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Upload both sides of your ID card (CR80 · 85.6 × 54 mm). Both will be placed on a single A6 sheet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            IdCardSideCard(
                title = "Front Side",
                subtitle = "Choose from gallery or scan to remove shadows",
                uri = frontUri,
                onPickClick = { frontPicker.launch("image/*") },
                onScanClick = { launchScanner("front") },
                onCropClick = {
                    if (frontRawUriString != null) cropTargetSide = "front"
                },
            )

            IdCardSideCard(
                title = "Back Side",
                subtitle = "Choose from gallery or scan to remove shadows",
                uri = backUri,
                onPickClick = { backPicker.launch("image/*") },
                onScanClick = { launchScanner("back") },
                onCropClick = {
                    if (backRawUriString != null) cropTargetSide = "back"
                },
            )
        }
    }
}

@Composable
private fun IdCardSideCard(
    title: String,
    subtitle: String,
    uri: Uri?,
    onPickClick: () -> Unit,
    onScanClick: () -> Unit,
    onCropClick: () -> Unit,
) {
    val context = LocalContext.current
    val previewBitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            uri?.let { targetUri ->
                runCatching {
                    context.contentResolver.openInputStream(targetUri)?.use { input ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeStream(input, null, bounds)
                        var sampleSize = 1
                        while (bounds.outWidth / sampleSize > 1200 || bounds.outHeight / sampleSize > 1200) {
                            sampleSize *= 2
                        }
                        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                        context.contentResolver.openInputStream(targetUri)?.use { stream ->
                            BitmapFactory.decodeStream(stream, null, opts)
                        }
                    }
                }.getOrNull()
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (uri != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color(0xFFE0E1F4),
        ),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (uri != null) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (uri != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onCropClick,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Crop")
                        }
                        OutlinedButton(
                            onClick = onPickClick,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Replace")
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(CR80_ASPECT_RATIO)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onPickClick),
                contentAlignment = Alignment.Center,
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap!!.asImageBitmap(),
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddPhotoAlternate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onPickClick,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Gallery")
                            }
                            Button(
                                onClick = onScanClick,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DocumentScanner,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Scan & Clean")
                            }
                        }
                    }
                }
            }
            if (uri != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(
                        onClick = onScanClick,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DocumentScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Re-scan & Clean")
                    }
                }
            }
        }
    }
}

private fun composeIdCardA6Sheet(
    context: Context,
    frontUri: Uri,
    backUri: Uri,
): Uri? = runCatching {
    val sheetWidth = PaperProfiles.A6_RASTER_WIDTH
    val sheetHeight = PaperProfiles.A6_STANDARD_HEIGHT
    val cardWidth = CR80_OUTPUT_WIDTH_PX.toFloat()
    val cardHeight = CR80_OUTPUT_HEIGHT_PX.toFloat()
    val gapPx = 120f
    val left = (sheetWidth - cardWidth) / 2f
    val topStart = (sheetHeight - (cardHeight * 2f + gapPx)) / 2f

    val frontBitmap = context.contentResolver.openInputStream(frontUri)?.use(BitmapFactory::decodeStream)
        ?: return null
    val backBitmap = context.contentResolver.openInputStream(backUri)?.use(BitmapFactory::decodeStream)
        ?: run {
            frontBitmap.recycle()
            return null
        }

    val sheet = Bitmap.createBitmap(sheetWidth, sheetHeight, Bitmap.Config.ARGB_8888)
    try {
        val canvas = AndroidCanvas(sheet)
        canvas.drawColor(AndroidColor.WHITE)

        val frontRect = RectF(left, topStart, left + cardWidth, topStart + cardHeight)
        val backTop = topStart + cardHeight + gapPx
        val backRect = RectF(left, backTop, left + cardWidth, backTop + cardHeight)

        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(frontBitmap, null, frontRect, bitmapPaint)
        canvas.drawBitmap(backBitmap, null, backRect, bitmapPaint)

        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(155, 160, 175)
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }
        canvas.drawRect(frontRect, cutPaint)
        canvas.drawRect(backRect, cutPaint)

        val outFile = File(context.cacheDir, "id_card_a6_sheet_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { stream ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        Uri.fromFile(outFile)
    } finally {
        frontBitmap.recycle()
        backBitmap.recycle()
        sheet.recycle()
    }
}.getOrNull()

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
