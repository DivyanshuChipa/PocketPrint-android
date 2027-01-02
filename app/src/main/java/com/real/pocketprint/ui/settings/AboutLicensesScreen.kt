package com.real.pocketprint.ui.settings

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private data class CreditEntry(
    val name: String,
    val detail: String,
    val badge: String,
)

private val engineCredits = listOf(
    CreditEntry("ESC/P2 Raster Engine", "Epson L-Series USB OTG (360 / 720 DPI)", "Native Kotlin"),
    CreditEntry("XQX + ITU-T T.82 (JBIG1)", "HP LaserJet M1005 600 DPI monochrome", "Native Kotlin"),
    CreditEntry("HP PCL-XL (PCL6)", "PackBits RLE 600 DPI network/USB engine", "Native Kotlin"),
    CreditEntry("Pantum PL (JBIG1)", "Pantum P2200-series 600 DPI monochrome", "Native Kotlin"),
    CreditEntry("de.gmuth:ipp-client", "Wi-Fi IPP / Mopria print job submission", "Apache 2.0"),
)

private val specialThanksCredits = listOf(
    CreditEntry("Girls Higher Secondary School, Chachoda (MP)", "Printer access & protocol sample support", "Testing"),
    CreditEntry("Jitender & Abhishek", "Computer lab printer access & testing help", "Lab Support"),
    CreditEntry("Keshav Vishwakarma", "Shop printer access & live USB/passport testing", "Testing"),
    CreditEntry("Closed Beta Testers", "Early testing & feedback for Play Store launch", "Beta Team"),
)

private val libraryCredits = listOf(
    CreditEntry("AndroidX & Jetpack Compose", "UI toolkit, Navigation & Lifecycle", "Apache 2.0"),
    CreditEntry("Material Components (M3)", "Adaptive light & dark theme system", "Apache 2.0"),
    CreditEntry("Kotlin Coroutines", "Multi-threaded raster & USB pipelines", "Apache 2.0"),
    CreditEntry("ML Kit Document Scanner", "On-device edge detection & shadow clean", "Google Terms"),
    CreditEntry("ML Kit Subject Segmentation", "On-device passport background removal", "Google Terms"),
    CreditEntry("Google Mobile Ads SDK", "Adaptive banners & capped interstitials", "Google Terms"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutLicensesScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val appIconBitmap = remember(context) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            val size = 160
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            }.asImageBitmap()
        }.getOrNull()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("About & Licenses") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (appIconBitmap != null) {
                                Image(
                                    bitmap = appIconBitmap,
                                    contentDescription = "PocketPrint Logo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(14.dp)),
                                )
                            } else {
                                Surface(
                                    modifier = Modifier.size(56.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Icon(
                                        Icons.Rounded.Print,
                                        contentDescription = null,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "PocketPrint",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Version 1.9.0 · USB Print, Scan & IPP Studio",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            "Built for shops, students, and homes — direct USB OTG & Wi-Fi IPP printing with on-device ID Card, Passport Grid, Collage, Booklet, and Document Scan tools.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketprint.intratools.in")),
                                        )
                                    }.onFailure {
                                        Toast.makeText(context, "Could not open browser.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Website")
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketprint.intratools.in/privacy")),
                                        )
                                    }.onFailure {
                                        Toast.makeText(context, "Could not open browser.", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Privacy Policy")
                            }
                        }
                    }
                }
            }

            item {
                CreditsCard(title = "Print Engines & Protocols", entries = engineCredits)
            }

            item {
                CreditsCard(title = "Open-Source Libraries & SDKs", entries = libraryCredits)
            }

            item {
                CreditsCard(title = "Special Thanks & Hardware Testers", entries = specialThanksCredits)
            }
        }
    }
}

@Composable
private fun CreditsCard(
    title: String,
    entries: List<CreditEntry>,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text(
                            entry.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = entry.badge,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
