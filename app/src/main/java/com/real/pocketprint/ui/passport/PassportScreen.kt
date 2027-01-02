package com.real.pocketprint.ui.passport

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.real.pocketprint.printer.PaperProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PassportPaper(val label: String) {
    A6("A6"),
    A4("A4"),
}

enum class PassportGridPreset(
    val paper: PassportPaper,
    val label: String,
    val rows: Int,
    val cols: Int,
    val isLandscapeSheet: Boolean,
    val isCompact: Boolean = false,
) {
    A6_1X3(PassportPaper.A6, "1×3 (Half · 3)", rows = 1, cols = 3, isLandscapeSheet = false),
    A6_2X3(PassportPaper.A6, "2×3 (Full · 6)", rows = 2, cols = 3, isLandscapeSheet = false),
    A6_3X3(PassportPaper.A6, "3×3 (Compact · 9)", rows = 3, cols = 3, isLandscapeSheet = false, isCompact = true),
    A4_1X5(PassportPaper.A4, "1×5 (5)", rows = 1, cols = 5, isLandscapeSheet = false),
    A4_2X5(PassportPaper.A4, "2×5 (10)", rows = 2, cols = 5, isLandscapeSheet = false),
    A4_3X5(PassportPaper.A4, "3×5 (15)", rows = 3, cols = 5, isLandscapeSheet = false),
    A4_4X5(PassportPaper.A4, "4×5 (20)", rows = 4, cols = 5, isLandscapeSheet = false),
    A4_6X5(PassportPaper.A4, "6×5 (30)", rows = 6, cols = 5, isLandscapeSheet = false),
}

enum class PassportCaptionMode(val label: String) {
    NONE("None"),
    NAME("Name"),
    DATE("Date (DOP)"),
    NAME_AND_DATE("Name + Date"),
}

private fun formatDopDate(millis: Long): String {
    val formatter = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
    return formatter.format(Date(millis))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassportScreen(
    onBack: () -> Unit = {},
    onContinueToPreview: (sheetUri: Uri, paperLabel: String) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rawPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var croppedPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var photoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedStudioBg by rememberSaveable { mutableStateOf(PassportStudioBg.ORIGINAL) }
    var cachedForeground by remember { mutableStateOf<Bitmap?>(null) }
    var isRemovingBg by rememberSaveable { mutableStateOf(false) }
    var showCropDialog by rememberSaveable { mutableStateOf(false) }
    var selectedPaper by rememberSaveable { mutableStateOf(PassportPaper.A6) }
    var selectedGrid by rememberSaveable { mutableStateOf(PassportGridPreset.A6_2X3) }
    var captionMode by rememberSaveable { mutableStateOf(PassportCaptionMode.NONE) }
    var personName by rememberSaveable { mutableStateOf("") }
    var dopMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    var isComposing by rememberSaveable { mutableStateOf(false) }

    val rawPhotoUri = rawPhotoUriString?.let(Uri::parse)
    val photoUri = photoUriString?.let(Uri::parse)
    val dopText = "DOP: ${formatDopDate(dopMillis)}"

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        uri?.let {
            rawPhotoUriString = it.toString()
            showCropDialog = true
        }
    }

    if (showCropDialog && rawPhotoUri != null) {
        PassportCropDialog(
            sourceUri = rawPhotoUri,
            onDismiss = { showCropDialog = false },
            onCropped = { croppedUri ->
                croppedPhotoUriString = croppedUri.toString()
                photoUriString = croppedUri.toString()
                selectedStudioBg = PassportStudioBg.ORIGINAL
                cachedForeground = null
                showCropDialog = false
            },
        )
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = dopMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { dopMillis = it }
                        showDatePicker = false
                    },
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    val previewBitmap by produceState<Bitmap?>(initialValue = null, photoUri) {
        value = withContext(Dispatchers.IO) {
            photoUri?.let { targetUri ->
                runCatching {
                    context.contentResolver.openInputStream(targetUri)?.use { input ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeStream(input, null, bounds)
                        var sampleSize = 1
                        while (bounds.outWidth / sampleSize > 900 || bounds.outHeight / sampleSize > 900) {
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

    val availableGrids = PassportGridPreset.values().filter { it.paper == selectedPaper }
    val showNameField = captionMode == PassportCaptionMode.NAME || captionMode == PassportCaptionMode.NAME_AND_DATE
    val showDateField = captionMode == PassportCaptionMode.DATE || captionMode == PassportCaptionMode.NAME_AND_DATE

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Passport Print") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // deko ider passport Save/Print buttons ko nav bar ke upar safe rakha hai 📸✨
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        enabled = !isComposing && photoUri != null,
                        onClick = {
                            if (photoUri != null) {
                                isComposing = true
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        val sheetUri = composePassportSheet(
                                            context = context,
                                            photoUri = photoUri,
                                            grid = selectedGrid,
                                            captionMode = captionMode,
                                            personName = personName.trim().uppercase(Locale.getDefault()),
                                            dopText = dopText,
                                        )
                                        sheetUri?.let {
                                            saveImageUriToGallery(
                                                context = context,
                                                sourceUri = it,
                                                fileName = "PocketPrint_Passport_${selectedPaper.label}_${System.currentTimeMillis()}.png",
                                            )
                                        } ?: false
                                    }
                                    isComposing = false
                                    Toast.makeText(
                                        context,
                                        if (saved) "Saved to Gallery (Pictures/PocketPrint)" else "Could not save sheet.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Save to Gallery", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                    Button(
                        enabled = !isComposing && photoUri != null,
                        onClick = {
                            if (photoUri != null) {
                                isComposing = true
                                scope.launch {
                                    val sheetUri = withContext(Dispatchers.IO) {
                                        composePassportSheet(
                                            context = context,
                                            photoUri = photoUri,
                                            grid = selectedGrid,
                                            captionMode = captionMode,
                                            personName = personName.trim().uppercase(Locale.getDefault()),
                                            dopText = dopText,
                                        )
                                    }
                                    isComposing = false
                                    if (sheetUri != null) {
                                        onContinueToPreview(sheetUri, selectedPaper.label)
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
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
                            Icon(Icons.Rounded.Badge, contentDescription = null)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (isComposing) {
                                "Preparing…"
                            } else {
                                "Print (${selectedGrid.rows * selectedGrid.cols} on ${selectedPaper.label})"
                            },
                        )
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PassportPhotoPickerCard(
                photoUri = photoUri,
                previewBitmap = previewBitmap,
                onPickClick = { photoPicker.launch("image/*") },
                onCropClick = { if (rawPhotoUri != null) showCropDialog = true },
            )

            if (croppedPhotoUriString != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Studio Background (Remove BG)", style = MaterialTheme.typography.titleSmall)
                        if (isRemovingBg) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PassportStudioBg.values().forEach { bg ->
                            FilterChip(
                                selected = selectedStudioBg == bg,
                                enabled = !isRemovingBg,
                                onClick = {
                                    if (bg == PassportStudioBg.ORIGINAL) {
                                        selectedStudioBg = bg
                                        photoUriString = croppedPhotoUriString
                                        return@FilterChip
                                    }
                                    val baseUri = Uri.parse(croppedPhotoUriString)
                                    scope.launch {
                                        isRemovingBg = true
                                        runCatching {
                                            val fg = cachedForeground ?: PassportBgRemover
                                                .segmentForeground(context, baseUri)
                                                .also { cachedForeground = it }
                                            PassportBgRemover.compositeToCacheUri(context, fg, bg)
                                        }.onSuccess { outUri ->
                                            selectedStudioBg = bg
                                            photoUriString = outUri.toString()
                                        }.onFailure { error ->
                                            Toast.makeText(
                                                context,
                                                "BG removal unavailable: ${error.localizedMessage ?: "try again"}",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                        isRemovingBg = false
                                    }
                                },
                                label = { Text(bg.label) },
                                leadingIcon = if (selectedStudioBg == bg) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                } else null,
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Paper Size", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PassportPaper.values().forEach { paper ->
                        FilterChip(
                            selected = selectedPaper == paper,
                            onClick = {
                                selectedPaper = paper
                                selectedGrid = PassportGridPreset.values().first { it.paper == paper }
                            },
                            label = { Text(paper.label) },
                            leadingIcon = if (selectedPaper == paper) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                            } else null,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Photo Grid (35 × 45 mm)", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    availableGrids.forEach { grid ->
                        FilterChip(
                            selected = selectedGrid == grid,
                            onClick = { selectedGrid = grid },
                            label = { Text(grid.label) },
                            leadingIcon = if (selectedGrid == grid) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                            } else null,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Name & Date Strip (Optional)", style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PassportCaptionMode.values().forEach { mode ->
                        FilterChip(
                            selected = captionMode == mode,
                            onClick = { captionMode = mode },
                            label = { Text(mode.label) },
                            leadingIcon = if (captionMode == mode) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                            } else null,
                        )
                    }
                }
                if (showNameField) {
                    OutlinedTextField(
                        value = personName,
                        onValueChange = { personName = it },
                        label = { Text("Name (e.g. DIVYANSHU)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (showDateField) {
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(dopText)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Live Sheet Preview", style = MaterialTheme.typography.titleSmall)
                PassportSheetLivePreview(
                    grid = selectedGrid,
                    previewBitmap = previewBitmap,
                    captionMode = captionMode,
                    personName = personName.trim().uppercase(Locale.getDefault()),
                    dopText = dopText,
                )
            }
        }
    }
}

@Composable
private fun PassportPhotoPickerCard(
    photoUri: Uri?,
    previewBitmap: Bitmap?,
    onPickClick: () -> Unit,
    onCropClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (photoUri != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .aspectRatio(35f / 45f)
                    .clip(RoundedCornerShape(10.dp))
                    // deko ider dark mode mein bhi passport photo box theme ke saath match hoga 🌙✨
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onPickClick),
                contentAlignment = Alignment.Center,
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = "Selected passport photo",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (photoUri != null) "Passport Photo Selected" else "Select Passport Photo",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (photoUri != null) "Standard 35 × 45 mm ratio" else "Tap to choose portrait photo",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (photoUri != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    OutlinedButton(
                        onClick = onPickClick,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Replace")
                    }
                    OutlinedButton(
                        onClick = onCropClick,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Crop")
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onPickClick,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Choose")
                }
            }
        }
    }
}

@Composable
private fun PassportSheetLivePreview(
    grid: PassportGridPreset,
    previewBitmap: Bitmap?,
    captionMode: PassportCaptionMode,
    personName: String,
    dopText: String,
) {
    val sheetAspect = when {
        grid.paper == PassportPaper.A6 && grid.isLandscapeSheet -> 148f / 105f
        grid.paper == PassportPaper.A6 -> 105f / 148f
        else -> 210f / 297f
    }
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(if (grid.isLandscapeSheet) 0.92f else 0.65f)
                .aspectRatio(sheetAspect),
            shape = RoundedCornerShape(4.dp),
            color = Color.White,
            shadowElevation = 4.dp,
            border = BorderStroke(1.dp, Color(0xFFE0E1F4)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = if (grid.paper == PassportPaper.A6) 16.dp else 10.dp,
                        start = 10.dp,
                        end = 10.dp,
                        bottom = 10.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Top),
            ) {
                repeat(grid.rows) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        repeat(grid.cols) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .width(if (grid.paper == PassportPaper.A4) 36.dp else 52.dp)
                                    .aspectRatio(35f / 45f)
                                    .border(BorderStroke(0.75.dp, Color(0xFFB5BAC9)))
                                    .background(Color(0xFFF6F8FC)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(if (captionMode == PassportCaptionMode.NONE) 1f else 0.80f),
                                    ) {
                                        if (previewBitmap != null) {
                                            Image(
                                                bitmap = previewBitmap.asImageBitmap(),
                                                contentDescription = null,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop,
                                            )
                                        }
                                    }
                                    if (captionMode != PassportCaptionMode.NONE) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(0.20f)
                                                .background(Color.White),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            if ((captionMode == PassportCaptionMode.NAME || captionMode == PassportCaptionMode.NAME_AND_DATE) && personName.isNotEmpty()) {
                                                Text(
                                                    text = personName,
                                                    fontSize = 4.sp,
                                                    lineHeight = 4.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.Black,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Clip,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                            if (captionMode == PassportCaptionMode.DATE || captionMode == PassportCaptionMode.NAME_AND_DATE) {
                                                Text(
                                                    text = dopText,
                                                    fontSize = 3.5.sp,
                                                    lineHeight = 4.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color.Black,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Clip,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun composePassportSheet(
    context: Context,
    photoUri: Uri,
    grid: PassportGridPreset,
    captionMode: PassportCaptionMode,
    personName: String,
    dopText: String,
): Uri? = runCatching {
    val sheetWidth: Int
    val sheetHeight: Int
    val photoW: Float
    val photoH: Float
    val gapPx: Float
    val topY: Float

    if (grid.paper == PassportPaper.A6) {
        sheetWidth = PaperProfiles.A6_RASTER_WIDTH
        sheetHeight = PaperProfiles.A6_STANDARD_HEIGHT
        gapPx = 28f
        val marginX = 30f
        photoW = (sheetWidth - marginX * 2f - gapPx * (grid.cols - 1)) / grid.cols
        photoH = photoW * (45f / 35f)
        topY = 120f
    } else {
        sheetWidth = PaperProfiles.A4_RASTER_WIDTH
        sheetHeight = PaperProfiles.A4_STANDARD_HEIGHT
        gapPx = 36f
        photoW = PASSPORT_OUTPUT_WIDTH_PX.toFloat()
        photoH = PASSPORT_OUTPUT_HEIGHT_PX.toFloat()
        topY = if (grid.rows >= 6) 60f else 140f
    }

    val totalRowWidth = grid.cols * photoW + (grid.cols - 1) * gapPx
    val startX = (sheetWidth - totalRowWidth) / 2f

    val croppedPhoto = context.contentResolver.openInputStream(photoUri)?.use(BitmapFactory::decodeStream)
        ?: return null

    val sheet = Bitmap.createBitmap(sheetWidth, sheetHeight, Bitmap.Config.ARGB_8888)
    try {
        val canvas = AndroidCanvas(sheet)
        canvas.drawColor(AndroidColor.WHITE)

        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(155, 160, 175)
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }
        val stripBgPaint = Paint().apply {
            color = AndroidColor.WHITE
            style = Paint.Style.FILL
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val hasCaption = captionMode != PassportCaptionMode.NONE
        val stripFraction = 0.18f

        for (r in 0 until grid.rows) {
            for (c in 0 until grid.cols) {
                val left = startX + c * (photoW + gapPx)
                val top = topY + r * (photoH + gapPx)
                val cellRect = RectF(left, top, left + photoW, top + photoH)

                if (hasCaption) {
                    val stripH = photoH * stripFraction
                    val imageRect = RectF(left, top, left + photoW, top + photoH - stripH)
                    canvas.drawBitmap(croppedPhoto, null, imageRect, bitmapPaint)

                    val stripRect = RectF(left, top + photoH - stripH, left + photoW, top + photoH)
                    canvas.drawRect(stripRect, stripBgPaint)

                    val showName = (captionMode == PassportCaptionMode.NAME || captionMode == PassportCaptionMode.NAME_AND_DATE) && personName.isNotEmpty()
                    val showDate = captionMode == PassportCaptionMode.DATE || captionMode == PassportCaptionMode.NAME_AND_DATE
                    val centerX = left + photoW / 2f

                    if (showName && showDate) {
                        textPaint.textSize = (stripH * 0.36f).coerceIn(18f, 44f)
                        canvas.drawText(personName, centerX, stripRect.top + stripH * 0.44f, textPaint)
                        textPaint.textSize = (stripH * 0.30f).coerceIn(15f, 36f)
                        canvas.drawText(dopText, centerX, stripRect.top + stripH * 0.84f, textPaint)
                    } else if (showName) {
                        textPaint.textSize = (stripH * 0.42f).coerceIn(20f, 48f)
                        canvas.drawText(personName, centerX, stripRect.centerY() + textPaint.textSize * 0.35f, textPaint)
                    } else if (showDate) {
                        textPaint.textSize = (stripH * 0.38f).coerceIn(18f, 42f)
                        canvas.drawText(dopText, centerX, stripRect.centerY() + textPaint.textSize * 0.35f, textPaint)
                    }
                } else {
                    canvas.drawBitmap(croppedPhoto, null, cellRect, bitmapPaint)
                }

                canvas.drawRect(cellRect, cutPaint)
            }
        }

        val outFile = File(context.cacheDir, "passport_${grid.paper.label.lowercase()}_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { stream ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        Uri.fromFile(outFile)
    } finally {
        croppedPhoto.recycle()
        sheet.recycle()
    }
}.getOrNull()

private fun saveImageUriToGallery(
    context: Context,
    sourceUri: Uri,
    fileName: String,
): Boolean = runCatching {
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PocketPrint")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val destUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        try {
            resolver.openOutputStream(destUri)?.use { out ->
                resolver.openInputStream(sourceUri)?.use { input ->
                    input.copyTo(out)
                } ?: return false
            } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(destUri, values, null, null)
            true
        } catch (t: Throwable) {
            resolver.delete(destUri, null, null)
            throw t
        }
    } else {
        @Suppress("DEPRECATION")
        val bmp = resolver.openInputStream(sourceUri)?.use(BitmapFactory::decodeStream) ?: return false
        try {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.insertImage(resolver, bmp, fileName, "PocketPrint Passport Sheet") != null
        } finally {
            bmp.recycle()
        }
    }
}.getOrDefault(false)
