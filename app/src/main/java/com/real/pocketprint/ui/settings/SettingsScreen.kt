package com.real.pocketprint.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.real.pocketprint.util.AdaptiveBannerAd
import com.real.pocketprint.util.FeedbackApi

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    developerModeEnabled: Boolean = false,
    onDeveloperModeChanged: (Boolean) -> Unit = {},
    onReplayWelcomeClick: () -> Unit = {},
    onOpenLicensesClick: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val darkTheme = isSystemInDarkTheme()
    var printersExpanded by rememberSaveable { mutableStateOf(false) }
    var devExpanded by rememberSaveable { mutableStateOf(false) }
    var aboutExpanded by rememberSaveable { mutableStateOf(false) }
    var showFeedbackDialog by rememberSaveable { mutableStateOf(false) }
    var feedbackPrinterModel by rememberSaveable { mutableStateOf("") }
    var feedbackMessage by rememberSaveable { mutableStateOf("") }
    var isSubmittingFeedback by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Settings", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Drivers, diagnostics & app info",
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
            // deko ider bhi banner ad ko nav bar ke upar utha diya hai 🛡️✨
            AdaptiveBannerAd(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ExpandableSettingsCard(
                    icon = Icons.Rounded.Print,
                    title = "Supported Printers",
                    subtitle = "Epson, HP M1005/M438, Pantum & Wi-Fi IPP",
                    expanded = printersExpanded,
                    onToggle = { printersExpanded = !printersExpanded },
                ) {
                    val greenBg = if (darkTheme) Color(0xFF0B4619) else Color(0xFFD6F5DC)
                    val greenFg = if (darkTheme) Color(0xFFD6F5DC) else Color(0xFF0B4619)
                    val blueBg = if (darkTheme) Color(0xFF35437B) else Color(0xFFDCE1FF)
                    val blueFg = if (darkTheme) Color(0xFFDCE1FF) else Color(0xFF001551)

                    PrinterSupportRow(
                        name = "Epson EcoTank & L-Series",
                        models = "L3210, L3215, L3250, L3110, L3150",
                        badge = "USB ESC/P2",
                        badgeContainer = greenBg,
                        badgeContent = greenFg,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "HP LaserJet M1005 MFP",
                        models = "Black & White Laser · 600 DPI",
                        badge = "USB XQX",
                        badgeContainer = greenBg,
                        badgeContent = greenFg,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "HP LaserJet MFP M438nda",
                        models = "M437–M443 · 600 DPI Mono (USB & IPP)",
                        badge = "USB PCL-XL",
                        badgeContainer = greenBg,
                        badgeContent = greenFg,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "Pantum P2200-series",
                        models = "Black & White Laser · 600 DPI",
                        badge = "USB PL",
                        badgeContainer = greenBg,
                        badgeContent = greenFg,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "Wi-Fi IPP / Mopria Printers",
                        models = "Canon, Brother, HP, Epson Wi-Fi",
                        badge = "Wi-Fi IPP",
                        badgeContainer = blueBg,
                        badgeContent = blueFg,
                    )
                }
            }



            item {
                ExpandableSettingsCard(
                    icon = Icons.Rounded.Code,
                    title = "Developer Mode",
                    subtitle = "USB OTG diagnostics & PRN capture",
                    expanded = devExpanded,
                    onToggle = { devExpanded = !devExpanded },
                    statusBadge = if (developerModeEnabled) "On" else "Off",
                    statusActive = developerModeEnabled,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Enable Developer Options",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "Show raw VID/PID, endpoints, test captures, PRN dump & debug logs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = developerModeEnabled,
                            onCheckedChange = onDeveloperModeChanged,
                        )
                    }
                }
            }

            item {
                SettingsActionCard(
                    icon = Icons.Rounded.Print,
                    title = "System Print Service",
                    subtitle = "Enable PocketPrint in Android Printing settings",
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
                        }.onFailure {
                            Toast.makeText(
                                context,
                                "Open Settings -> Printing to enable PocketPrint.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
            }

            item {
                SettingsActionCard(
                    icon = Icons.Rounded.Feedback,
                    title = "Request Printer / Feedback",
                    subtitle = "Suggest a printer model or report an issue",
                    onClick = {
                        // Auto-attach connected USB printer VID/PID & protocol so non-technical users don't have to type it.
                        if (feedbackPrinterModel.isBlank()) {
                            val usbInfo = FeedbackApi.readConnectedUsbPrinter(context)
                            if (usbInfo != null) {
                                feedbackPrinterModel = usbInfo.printerModelLabel
                                if (feedbackMessage.isBlank()) {
                                    feedbackMessage = "${usbInfo.diagnosticsSummary}\n"
                                }
                            }
                        }
                        showFeedbackDialog = true
                    },
                )
            }

            item {
                ExpandableSettingsCard(
                    icon = Icons.Rounded.Info,
                    title = "About & Licenses",
                    subtitle = "App info, welcome tour & privacy",
                    expanded = aboutExpanded,
                    onToggle = { aboutExpanded = !aboutExpanded },
                ) {
                    SettingsSubActionRow(
                        icon = Icons.Rounded.PlayCircleOutline,
                        title = "Revisit Welcome Tour (Siya)",
                        subtitle = "Replay the 5-slide onboarding tour",
                        onClick = onReplayWelcomeClick,
                    )
                    SettingsSubActionRow(
                        icon = Icons.Rounded.PrivacyTip,
                        title = "Privacy Policy",
                        subtitle = "pocketprint.intratools.in/privacy",
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://pocketprint.intratools.in/privacy")),
                                )
                            }.onFailure {
                                Toast.makeText(context, "Could not open browser.", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSubActionRow(
                        icon = Icons.Rounded.Description,
                        title = "App info",
                        subtitle = "licenses, print engines & library credits",
                        onClick = onOpenLicensesClick,
                    )
                }
            }
        }
    }



    if (showFeedbackDialog) {
        AlertDialog(
            onDismissRequest = { if (!isSubmittingFeedback) showFeedbackDialog = false },
            title = { Text("Request Printer / Feedback") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = feedbackPrinterModel,
                        onValueChange = { feedbackPrinterModel = it },
                        label = { Text("Printer Model (e.g. HP M1005)") },
                        singleLine = true,
                        enabled = !isSubmittingFeedback,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = feedbackMessage,
                        onValueChange = { feedbackMessage = it },
                        label = { Text("Message / Feedback") },
                        minLines = 3,
                        enabled = !isSubmittingFeedback,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isSubmittingFeedback && (feedbackPrinterModel.isNotBlank() || feedbackMessage.isNotBlank()),
                    onClick = {
                        isSubmittingFeedback = true
                        val modelText = feedbackPrinterModel.trim()
                        val msgText = feedbackMessage.trim()
                        scope.launch {
                            val ok = FeedbackApi.submit(modelText, msgText)
                            isSubmittingFeedback = false
                            if (ok) {
                                feedbackPrinterModel = ""
                                feedbackMessage = ""
                                showFeedbackDialog = false
                                Toast.makeText(context, "Thanks! Feedback sent.", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Could not send feedback. Check internet & try again.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) {
                    if (isSubmittingFeedback) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Sending…")
                    } else {
                        Text("Submit")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isSubmittingFeedback,
                    onClick = { showFeedbackDialog = false },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun ExpandableSettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    statusBadge: String? = null,
    statusActive: Boolean = false,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (statusBadge != null) {
                    Surface(
                        color = if (statusActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (statusActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = statusBadge,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingsSubActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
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
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PrinterSupportRow(
    name: String,
    models: String,
    badge: String,
    badgeContainer: Color,
    badgeContent: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Text(models, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            color = badgeContainer,
            contentColor = badgeContent,
            shape = RoundedCornerShape(999.dp),
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}
