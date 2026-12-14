package com.real.pocketprint.ui.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    developerModeEnabled: Boolean = false,
    onDeveloperModeChanged: (Boolean) -> Unit = {},
    onReplayWelcomeClick: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    var showTutorialDialog by rememberSaveable { mutableStateOf(false) }
    var showFeedbackDialog by rememberSaveable { mutableStateOf(false) }
    var feedbackPrinterModel by rememberSaveable { mutableStateOf("") }
    var feedbackMessage by rememberSaveable { mutableStateOf("") }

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
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Print,
                    title = "Supported Printers",
                    subtitle = "USB OTG & Wi-Fi IPP models",
                ) {
                    PrinterSupportRow(
                        name = "Epson EcoTank & L-Series",
                        models = "L3210, L3215, L3250, L3110, L3150",
                        badge = "USB ESC/P2",
                        badgeContainer = if (isSystemInDarkTheme()) Color(0xFF0B4619) else Color(0xFFD6F5DC),
                        badgeContent = if (isSystemInDarkTheme()) Color(0xFFD6F5DC) else Color(0xFF0B4619),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "Wi-Fi IPP / Mopria Printers",
                        models = "Canon, Brother, HP, Epson Wi-Fi",
                        badge = "Wi-Fi IPP",
                        badgeContainer = if (isSystemInDarkTheme()) Color(0xFF35437B) else Color(0xFFDCE1FF),
                        badgeContent = if (isSystemInDarkTheme()) Color(0xFFDCE1FF) else Color(0xFF001551),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    PrinterSupportRow(
                        name = "HP LaserJet M1005 MFP",
                        models = "Black & White Laser USB",
                        badge = "Coming soon",
                        badgeContainer = MaterialTheme.colorScheme.surfaceVariant,
                        badgeContent = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                SettingsActionCard(
                    icon = Icons.Rounded.HelpOutline,
                    title = "How to Print (Tutorial)",
                    subtitle = "4-step USB OTG & Wi-Fi setup guide",
                    onClick = { showTutorialDialog = true },
                )
            }

            item {
                SettingsActionCard(
                    icon = Icons.Rounded.PlayCircleOutline,
                    title = "Welcome Tour (Siya)",
                    subtitle = "Replay the 5-slide onboarding tour",
                    onClick = onReplayWelcomeClick,
                )
            }

            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Code,
                    title = "Developer Mode",
                    subtitle = "USB OTG diagnostics & debug logs",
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
                                "Show raw VID/PID, endpoints, test captures & logs on Home",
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
                    icon = Icons.Rounded.Feedback,
                    title = "Request Printer / Feedback",
                    subtitle = "Suggest a printer model or report an issue",
                    onClick = { showFeedbackDialog = true },
                )
            }

            item {
                SettingsSectionCard(
                    icon = Icons.Rounded.Info,
                    title = "About",
                    subtitle = "Pocket Print · Version 1.0.0",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Raster Engine",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "PocketRaster ESC/P2",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Build",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "v1.0.0 · Native Offline",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    if (showTutorialDialog) {
        AlertDialog(
            onDismissRequest = { showTutorialDialog = false },
            title = { Text("How to Print") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Connect your Epson printer via USB OTG cable (or connect both devices to the same Wi-Fi).")
                    Text("2. Allow the Android USB permission prompt when it appears on Home.")
                    Text("3. Pick a PDF, Photo, Camera Scan, Passport Grid, or ID Card.")
                    Text("4. Choose Paper Size (A4 / A5 / A6), Quality (Photo Ultra for glossy), and tap Print Now.")
                }
            },
            confirmButton = {
                TextButton(onClick = { showTutorialDialog = false }) {
                    Text("Got it")
                }
            },
        )
    }

    if (showFeedbackDialog) {
        AlertDialog(
            onDismissRequest = { showFeedbackDialog = false },
            title = { Text("Request Printer / Feedback") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = feedbackPrinterModel,
                        onValueChange = { feedbackPrinterModel = it },
                        label = { Text("Printer Model (e.g. HP M1005)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = feedbackMessage,
                        onValueChange = { feedbackMessage = it },
                        label = { Text("Message / Feedback") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = feedbackPrinterModel.isNotBlank() || feedbackMessage.isNotBlank(),
                    onClick = {
                        feedbackPrinterModel = ""
                        feedbackMessage = ""
                        showFeedbackDialog = false
                        Toast.makeText(context, "Thanks! Feedback noted.", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("Submit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showFeedbackDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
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
