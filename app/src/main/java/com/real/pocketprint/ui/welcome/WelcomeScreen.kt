package com.real.pocketprint.ui.welcome

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private data class WelcomeSlide(
    val title: String,
    val description: String,
    val drawableName: String,
    val fallbackIcon: ImageVector,
)

private val welcomeSlides = listOf(
    WelcomeSlide(
        title = "Meet Siya",
        description = "Welcome to Pocket Print — your smart offline document & photo print studio.",
        drawableName = "siya_slide_1",
        fallbackIcon = Icons.Rounded.AutoAwesome,
    ),
    WelcomeSlide(
        title = "Smart Document Scan",
        description = "Crisp edge detection and clean PDF scanning with automatic shadow removal.",
        drawableName = "siya_slide_2",
        fallbackIcon = Icons.Rounded.DocumentScanner,
    ),
    WelcomeSlide(
        title = "Passport & ID Studio",
        description = "Print Aadhaar, ID cards, and passport photo grids at exact real-world sizes.",
        drawableName = "siya_slide_3",
        fallbackIcon = Icons.Rounded.Badge,
    ),
    WelcomeSlide(
        title = "USB OTG & Wi-Fi Engine",
        description = "Direct USB OTG & Wi-Fi printing for Epson & HP LaserJet M1005, plus Wi-Fi IPP printers.",
        drawableName = "siya_slide_4",
        fallbackIcon = Icons.Rounded.Print,
    ),
    WelcomeSlide(
        title = "Ready to Print?",
        description = "Plug in your printer and start printing documents or photos in seconds.",
        drawableName = "siya_slide_5",
        fallbackIcon = Icons.Rounded.RocketLaunch,
    ),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WelcomeScreen(
    onFinish: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { welcomeSlides.size })
    val scope = rememberCoroutineScope()
    val isLastSlide = pagerState.currentPage == welcomeSlides.lastIndex
    val royalBlue = Color(0xFF1D4ED8)
    var showTutorialDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { showTutorialDialog = true }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                        contentDescription = "How to Print",
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                TextButton(onClick = onFinish) {
                    Text("Skip", style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // deko ider Next / Get Started ko nav bar ke upar utha diya hai 🚀✨
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(welcomeSlides.size) { index ->
                        val active = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .height(8.dp)
                                .width(if (active) 24.dp else 8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) royalBlue else MaterialTheme.colorScheme.outlineVariant,
                                ),
                        )
                    }
                }

                Button(
                    onClick = {
                        if (isLastSlide) {
                            onFinish()
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = royalBlue,
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        text = if (isLastSlide) "Get Started" else "Next",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) { page ->
            val slide = welcomeSlides[page]
            WelcomeSlidePage(slide = slide)
        }
    }

    if (showTutorialDialog) {
        AlertDialog(
            onDismissRequest = { showTutorialDialog = false },
            title = { Text("How to Print") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Connect your Epson or HP LaserJet M1005 printer via USB OTG cable (or connect both devices to the same Wi-Fi).")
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
}

@Composable
private fun WelcomeSlidePage(slide: WelcomeSlide) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val drawableId = remember(slide.drawableName) {
        context.resources.getIdentifier(slide.drawableName, "drawable", context.packageName)
    }
    val glowBrush = remember(darkTheme) {
        if (darkTheme) {
            Brush.radialGradient(
                colors = listOf(
                    Color(0x668B5CF6), // soft lavender core
                    Color(0x473B82F6), // royal blue mid halo
                    Color(0x1AA78BFA), // outer lavender mist
                    Color.Transparent,
                ),
            )
        } else {
            Brush.radialGradient(
                colors = listOf(
                    Color(0x4D2563EB),
                    Color(0x1A3B82F6),
                    Color.Transparent,
                ),
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(if (darkTheme) 0.92f else 0.86f)
                .aspectRatio(1f)
                .background(brush = glowBrush, shape = CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (drawableId != 0) {
                Image(
                    painter = painterResource(id = drawableId),
                    contentDescription = slide.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = slide.fallbackIcon,
                    contentDescription = slide.title,
                    tint = Color(0xFF1D4ED8),
                    modifier = Modifier.size(88.dp),
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = slide.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = slide.description,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
