package com.wizscreensync.app.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wizscreensync.app.MainViewModel
import com.wizscreensync.app.color.SyncColor
import com.wizscreensync.app.color.SyncMode
import com.wizscreensync.app.network.WizBulb
import com.wizscreensync.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private data class BulbColorPreset(
    val name: String,
    val r: Int,
    val g: Int,
    val b: Int
)

private val BULB_COLOR_PRESETS = listOf(
    BulbColorPreset("Warm", 255, 196, 120),
    BulbColorPreset("Daylight", 255, 244, 232),
    BulbColorPreset("Red", 255, 32, 32),
    BulbColorPreset("Coral", 255, 92, 56),
    BulbColorPreset("Amber", 255, 170, 0),
    BulbColorPreset("Emerald", 32, 220, 110),
    BulbColorPreset("Cyan", 0, 215, 235),
    BulbColorPreset("Cobalt", 48, 110, 255),
    BulbColorPreset("Violet", 145, 70, 255),
    BulbColorPreset("Magenta", 245, 50, 190)
)

@Composable
private fun liquidSpringScale(
    isFocused: Boolean,
    isPressed: Boolean,
    focusScale: Float = 1.06f
): Float {
    val target = when {
        isPressed -> 0.94f
        isFocused -> focusScale
        else -> 1f
    }
    val anim by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "liquid_spring_scale"
    )
    return anim
}

/**
 * Visible diagonal Liquid Glass sheen sweep on focus.
 */
private fun Modifier.liquidSpecularSweep(trigger: Boolean): Modifier = composed {
    val progress = remember { Animatable(-0.7f) }
    LaunchedEffect(trigger) {
        if (trigger) {
            progress.snapTo(-0.7f)
            progress.animateTo(
                targetValue = 1.7f,
                animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing)
            )
        }
    }
    drawWithContent {
        drawContent()
        if (progress.value in -0.65f..1.65f) {
            val w = size.width
            val h = size.height
            val cx = w * progress.value
            val band = w * 0.45f
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.36f),
                        Color.White.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    start = Offset(cx - band, 0f),
                    end = Offset(cx + band, h)
                )
            )
        }
    }
}

/**
 * Living GPU-only ambient light backdrop behind the frosted Liquid Glass cards.
 * Uses pure Canvas radial gradients (zero blur) for locked 60fps on Android TV 9.
 */
@Composable
private fun LiquidAmbientBackdrop(
    primaryColor: Color,
    secondaryColor: Color,
    rippleTrigger: Int
) {
    val animPrimary by animateColorAsState(
        targetValue = primaryColor,
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "bg_p"
    )
    val animSecondary by animateColorAsState(
        targetValue = secondaryColor,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "bg_s"
    )

    val infinite = rememberInfiniteTransition(label = "liquid_bg")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bg_phase"
    )

    val rippleProgress = remember { Animatable(1f) }
    LaunchedEffect(rippleTrigger) {
        if (rippleTrigger > 0) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing)
            )
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(WizDarkBackground)

        val w = size.width
        val h = size.height

        // Orb 1: Drifting primary light
        val c1 = Offset(
            x = w * (0.20f + 0.08f * cos(phase)),
            y = h * (0.30f + 0.10f * sin(phase))
        )
        val r1 = size.maxDimension * 0.56f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(animPrimary.copy(alpha = 0.24f), Color.Transparent),
                center = c1,
                radius = r1
            ),
            center = c1,
            radius = r1
        )

        // Orb 2: Counter-drifting secondary light
        val c2 = Offset(
            x = w * (0.82f + 0.07f * sin(phase * 0.8f)),
            y = h * (0.76f + 0.09f * cos(phase * 0.8f))
        )
        val r2 = size.maxDimension * 0.50f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(animSecondary.copy(alpha = 0.18f), Color.Transparent),
                center = c2,
                radius = r2
            ),
            center = c2,
            radius = r2
        )

        // Orb 3: Soft top-right rim light
        val c3 = Offset(
            x = w * (0.68f - 0.06f * cos(phase * 1.1f)),
            y = h * (0.16f + 0.06f * sin(phase * 1.1f))
        )
        val r3 = size.maxDimension * 0.38f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                center = c3,
                radius = r3
            ),
            center = c3,
            radius = r3
        )

        // Expanding liquid color wave on manual color change
        val rp = rippleProgress.value
        if (rp < 0.99f) {
            val waveCenter = Offset(w * 0.18f, h * 0.44f)
            val waveRadius = size.maxDimension * (0.15f + rp * 0.95f)
            drawCircle(
                color = animPrimary.copy(alpha = (1f - rp) * 0.26f),
                radius = waveRadius,
                center = waveCenter,
                style = Stroke(width = 48.dp.toPx() * (1f - rp * 0.6f))
            )
        }
    }
}

@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onStartSyncRequested: () -> Unit,
    onStopSyncRequested: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val uiState by viewModel.uiState.collectAsState()
    val currentColor by viewModel.currentColor.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val discoveredBulbs by viewModel.discoveredBulbs.collectAsState()

    val isTv = remember(context, configuration) {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTelevision = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        isTelevision || configuration.screenWidthDp >= 720
    }

    val startButtonFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) {
            delay(80)
            runCatching { startButtonFocusRequester.requestFocus() }
        }
    }

    var showIpDialog by remember { mutableStateOf(false) }
    var rippleTrigger by remember { mutableIntStateOf(0) }

    if (showIpDialog) {
        EditIpDialog(
            currentIp = uiState.bulbIp,
            onDismiss = { showIpDialog = false },
            onSave = { newIp ->
                viewModel.updateBulbIp(newIp, context)
                showIpDialog = false
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LiquidAmbientBackdrop(
            primaryColor = MaterialTheme.colorScheme.primary,
            secondaryColor = MaterialTheme.colorScheme.secondary,
            rippleTrigger = rippleTrigger
        )

        if (isTv) {
            // ── Apple TV–style 2-Column Perfected Liquid Glass Dashboard ───
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 36.dp, vertical = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                // Left Pane
                Column(
                    modifier = Modifier
                        .weight(0.35f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Lightbulb,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "WiZ Screen Sync",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(Modifier.height(22.dp))

                    PlainColorIndicator(
                        color = currentColor,
                        isSyncing = isSyncing,
                        isBulbOn = uiState.isBulbOn,
                        isTv = true
                    )

                    Spacer(Modifier.height(24.dp))

                    StartStopButton(
                        isSyncing = isSyncing,
                        hasBulbIp = uiState.bulbIp.isNotBlank(),
                        onStart = onStartSyncRequested,
                        onStop = onStopSyncRequested,
                        modifier = Modifier.focusRequester(startButtonFocusRequester)
                    )

                    Spacer(Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        BulbPowerButton(
                            isBulbOn = uiState.isBulbOn,
                            hasBulbIp = uiState.bulbIp.isNotBlank(),
                            onToggle = { viewModel.setBulbPower(context, !uiState.isBulbOn) },
                            modifier = Modifier.weight(1f)
                        )
                        TvIpPillButton(
                            bulbIp = uiState.bulbIp,
                            onClick = { showIpDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Right Pane
                Column(
                    modifier = Modifier
                        .weight(0.65f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    BulbColorPickerCard(
                        currentColor = currentColor,
                        manualBrightness = uiState.manualBrightness,
                        isSyncing = isSyncing,
                        onSelectPreset = { preset ->
                            rippleTrigger++
                            viewModel.setManualColor(context, preset.r, preset.g, preset.b)
                        },
                        onBrightnessChange = { viewModel.setManualBrightness(context, it) }
                    )

                    SyncModeCard(
                        selectedMode = uiState.syncMode,
                        onSelectMode = {
                            rippleTrigger++
                            viewModel.setSyncMode(it, context)
                        }
                    )

                    BulbConnectionCard(
                        bulbIp = uiState.bulbIp,
                        isScanning = uiState.isScanning,
                        isTesting = uiState.isTesting,
                        scanError = uiState.scanError,
                        discoveredBulbs = discoveredBulbs,
                        isTv = true,
                        onIpChanged = { viewModel.updateBulbIp(it, context) },
                        onScan = { viewModel.scanNetwork(context) },
                        onSelectBulb = { viewModel.selectBulb(it, context) },
                        onTest = { viewModel.testBulb(context) }
                    )

                    SliderControlsCard(
                        brightnessCap = uiState.brightnessCap,
                        saturationBoost = uiState.saturationBoost,
                        lerpAlpha = uiState.lerpAlpha,
                        onBrightnessCapChange = { viewModel.setBrightnessCap(it, context) },
                        onSaturationBoostChange = { viewModel.setSaturationBoost(it, context) },
                        onLerpAlphaChange = { viewModel.setLerpAlpha(it, context) }
                    )

                    Spacer(Modifier.height(8.dp))
                }
            }
        } else {
            // ── Phone Portrait Liquid Glass Layout ─────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lightbulb,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "WiZ Screen Sync",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                PlainColorIndicator(
                    color = currentColor,
                    isSyncing = isSyncing,
                    isBulbOn = uiState.isBulbOn,
                    isTv = false
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StartStopButton(
                        isSyncing = isSyncing,
                        hasBulbIp = uiState.bulbIp.isNotBlank(),
                        onStart = onStartSyncRequested,
                        onStop = onStopSyncRequested,
                        modifier = Modifier.weight(1f)
                    )
                    BulbPowerButton(
                        isBulbOn = uiState.isBulbOn,
                        hasBulbIp = uiState.bulbIp.isNotBlank(),
                        onToggle = { viewModel.setBulbPower(context, !uiState.isBulbOn) },
                        compact = true
                    )
                }

                BulbColorPickerCard(
                    currentColor = currentColor,
                    manualBrightness = uiState.manualBrightness,
                    isSyncing = isSyncing,
                    onSelectPreset = { preset ->
                        rippleTrigger++
                        viewModel.setManualColor(context, preset.r, preset.g, preset.b)
                    },
                    onBrightnessChange = { viewModel.setManualBrightness(context, it) }
                )

                BulbConnectionCard(
                    bulbIp = uiState.bulbIp,
                    isScanning = uiState.isScanning,
                    isTesting = uiState.isTesting,
                    scanError = uiState.scanError,
                    discoveredBulbs = discoveredBulbs,
                    isTv = false,
                    onIpChanged = { viewModel.updateBulbIp(it, context) },
                    onScan = { viewModel.scanNetwork(context) },
                    onSelectBulb = { viewModel.selectBulb(it, context) },
                    onTest = { viewModel.testBulb(context) }
                )

                SyncModeCard(
                    selectedMode = uiState.syncMode,
                    onSelectMode = {
                        rippleTrigger++
                        viewModel.setSyncMode(it, context)
                    }
                )

                SliderControlsCard(
                    brightnessCap = uiState.brightnessCap,
                    saturationBoost = uiState.saturationBoost,
                    lerpAlpha = uiState.lerpAlpha,
                    onBrightnessCapChange = { viewModel.setBrightnessCap(it, context) },
                    onSaturationBoostChange = { viewModel.setSaturationBoost(it, context) },
                    onLerpAlphaChange = { viewModel.setLerpAlpha(it, context) }
                )

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// =============================================================================
// Plain Color Indicator (Crisp solid color + double-ring Liquid Glass bezel)
// =============================================================================
@Composable
private fun PlainColorIndicator(
    color: SyncColor,
    isSyncing: Boolean,
    isBulbOn: Boolean,
    isTv: Boolean
) {
    val targetColor = if (isBulbOn) Color(color.toAndroidColor()) else Color(0xFF1A1A22)
    val animColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "plain_color"
    )
    val animBrightness by animateIntAsState(
        targetValue = if (isBulbOn) color.brightness else 0,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "plain_brightness"
    )
    val textColor = if (animColor.luminance() > 0.52f) Color(0xFF101016) else Color.White
    val circleSize = if (isTv) 146.dp else 132.dp

    val outerBezelBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.52f),
                Color.White.copy(alpha = 0.08f),
                Color.White.copy(alpha = 0.30f)
            )
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(circleSize + 12.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.07f))
                .border(1.5.dp, outerBezelBrush, CircleShape)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(circleSize)
                    .clip(CircleShape)
                    .background(animColor)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isBulbOn) "${animBrightness}%" else "OFF",
                        style = MaterialTheme.typography.displaySmall,
                        color = textColor,
                        fontWeight = FontWeight.Bold
                    )
                    if (isBulbOn) {
                        Text(
                            text = "#%02X%02X%02X".format(color.r, color.g, color.b),
                            style = MaterialTheme.typography.labelMedium,
                            color = textColor.copy(alpha = 0.82f)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        AnimatedContent(
            targetState = isSyncing,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically { -it / 3 }) togetherWith
                    (fadeOut(tween(180)) + slideOutVertically { it / 3 })
            },
            label = "status_pill"
        ) { syncing ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (syncing) WizGreen.copy(alpha = 0.18f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                    .border(
                        1.dp,
                        if (syncing) WizGreen.copy(alpha = 0.55f)
                        else Color.White.copy(alpha = 0.22f),
                        RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (syncing) WizGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (syncing) "Syncing Live" else "Standby",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (syncing) WizGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// =============================================================================
// Liquid Glass Buttons
// =============================================================================
@Composable
private fun StartStopButton(
    isSyncing: Boolean,
    hasBulbIp: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = liquidSpringScale(isFocused, isPressed, focusScale = 1.06f)

    val bg by animateColorAsState(
        targetValue = if (isSyncing) WizRed else MaterialTheme.colorScheme.primary,
        animationSpec = tween(240, easing = FastOutSlowInEasing),
        label = "start_bg"
    )
    val contentColor = if (isSyncing) Color.White else MaterialTheme.colorScheme.onPrimary

    val glassRim = if (isFocused) {
        Brush.linearGradient(listOf(Color.White, Color.White.copy(alpha = 0.72f)))
    } else {
        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.10f)))
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(16.dp))
            .background(if (isSyncing || hasBulbIp) bg else bg.copy(alpha = 0.4f))
            .background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.30f), Color.Transparent)
                )
            )
            .liquidSpecularSweep(isFocused)
            .border(if (isFocused) 2.dp else 1.dp, glassRim, RoundedCornerShape(16.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                enabled = isSyncing || hasBulbIp,
                interactionSource = interactionSource,
                indication = null,
                onClick = { if (isSyncing) onStop() else onStart() }
            )
    ) {
        AnimatedContent(
            targetState = isSyncing,
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.92f))
            },
            label = "start_stop_label"
        ) { syncing ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (syncing) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (syncing) "Stop Sync" else "Start Screen Sync",
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun BulbPowerButton(
    isBulbOn: Boolean,
    hasBulbIp: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = liquidSpringScale(isFocused, isPressed, focusScale = 1.06f)

    val bg by animateColorAsState(
        targetValue = if (isBulbOn) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
        else Color.White.copy(alpha = 0.08f),
        animationSpec = tween(200),
        label = "power_bg"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(if (compact) Modifier.width(58.dp).height(54.dp) else Modifier.height(46.dp))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))
            )
            .liquidSpecularSweep(isFocused)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(14.dp)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                enabled = hasBulbIp,
                interactionSource = interactionSource,
                indication = null,
                onClick = onToggle
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.PowerSettingsNew,
                contentDescription = "Power",
                tint = if (isBulbOn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            if (!compact) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isBulbOn) "On" else "Off",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isBulbOn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TvIpPillButton(
    bulbIp: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = liquidSpringScale(isFocused, isPressed, focusScale = 1.06f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .background(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))
            )
            .liquidSpecularSweep(isFocused)
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) Color.White else Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(14.dp)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "Edit IP",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = bulbIp.ifBlank { "Set IP" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

// =============================================================================
// Bulb Color Picker Card
// =============================================================================
@Composable
private fun BulbColorPickerCard(
    currentColor: SyncColor,
    manualBrightness: Int,
    isSyncing: Boolean,
    onSelectPreset: (BulbColorPreset) -> Unit,
    onBrightnessChange: (Int) -> Unit
) {
    LiquidGlassCard(
        title = if (isSyncing) "Bulb Color (Pause sync to override)" else "Bulb Color",
        icon = Icons.Outlined.ColorLens
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BULB_COLOR_PRESETS.chunked(5).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowPresets.forEach { preset ->
                        val isSelected = currentColor.r == preset.r &&
                            currentColor.g == preset.g &&
                            currentColor.b == preset.b
                        ColorSwatchItem(
                            preset = preset,
                            isSelected = isSelected,
                            onClick = { onSelectPreset(preset) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        LiquidGlassSlider(
            label = "Bulb Brightness",
            valueLabel = "${manualBrightness}%",
            value = manualBrightness.toFloat(),
            onValueChange = { onBrightnessChange(it.roundToInt()) },
            valueRange = 10f..100f,
            dpadStep = 10f,
            icon = Icons.Outlined.BrightnessHigh
        )
    }
}

@Composable
private fun ColorSwatchItem(
    preset: BulbColorPreset,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = liquidSpringScale(isFocused, isPressed, focusScale = 1.12f)
    val checkScale by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "swatch_check"
    )

    val swatchColor = Color(preset.r, preset.g, preset.b)
    val borderColor by animateColorAsState(
        targetValue = when {
            isFocused -> Color.White
            isSelected -> MaterialTheme.colorScheme.primary
            else -> Color.White.copy(alpha = 0.25f)
        },
        animationSpec = tween(150),
        label = "swatch_border"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(12.dp))
            .background(if (isFocused) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 5.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(swatchColor)
                .border(if (isFocused || isSelected) 2.5.dp else 1.dp, borderColor, CircleShape)
        ) {
            if (checkScale > 0.05f) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = if (swatchColor.luminance() > 0.55f) Color.Black else Color.White,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                        }
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = preset.name,
            style = MaterialTheme.typography.labelSmall,
            color = if (isFocused) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

// =============================================================================
// Bulb Connection Card
// =============================================================================
@Composable
private fun BulbConnectionCard(
    bulbIp: String,
    isScanning: Boolean,
    isTesting: Boolean,
    scanError: String?,
    discoveredBulbs: List<WizBulb>,
    isTv: Boolean,
    onIpChanged: (String) -> Unit,
    onScan: () -> Unit,
    onSelectBulb: (WizBulb) -> Unit,
    onTest: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var scanFocused by remember { mutableStateOf(false) }
    var testFocused by remember { mutableStateOf(false) }

    LiquidGlassCard(title = "Network & Test", icon = Icons.Outlined.Router) {
        if (!isTv) {
            OutlinedTextField(
                value = bulbIp,
                onValueChange = onIpChanged,
                label = { Text("Bulb IP Address") },
                placeholder = { Text("e.g. 192.168.0.110") },
                leadingIcon = {
                    Icon(Icons.Outlined.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )
            Spacer(Modifier.height(10.dp))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val scanScale = liquidSpringScale(scanFocused, false, focusScale = 1.05f)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .graphicsLayer {
                        scaleX = scanScale
                        scaleY = scanScale
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .background(
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent))
                    )
                    .liquidSpecularSweep(scanFocused)
                    .border(
                        width = if (scanFocused) 2.dp else 1.dp,
                        color = if (scanFocused) Color.White else MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .onFocusChanged { scanFocused = it.isFocused }
                    .clickable(enabled = !isScanning, onClick = onScan)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isScanning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isScanning) "Scanning…" else "Scan Network",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            val testScale = liquidSpringScale(testFocused, false, focusScale = 1.05f)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .graphicsLayer {
                        scaleX = testScale
                        scaleY = testScale
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .background(
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.15f), Color.Transparent))
                    )
                    .liquidSpecularSweep(testFocused)
                    .border(
                        width = if (testFocused) 2.dp else 1.dp,
                        color = if (testFocused) Color.White else Color.White.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    .onFocusChanged { testFocused = it.isFocused }
                    .clickable(enabled = bulbIp.isNotBlank() && !isTesting, onClick = onTest)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isTesting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Outlined.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isTesting) "Testing…" else "Test Bulb",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        AnimatedVisibility(visible = scanError != null) {
            Text(
                text = scanError ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = WizAmber,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        AnimatedVisibility(visible = discoveredBulbs.isNotEmpty()) {
            Column(modifier = Modifier.padding(top = 10.dp)) {
                Text(
                    "Discovered Bulbs",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                discoveredBulbs.forEach { bulb ->
                    BulbListItem(
                        bulb = bulb,
                        isSelected = bulb.ip == bulbIp,
                        onClick = { onSelectBulb(bulb) }
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun EditIpDialog(
    currentIp: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var text by remember { mutableStateOf(currentIp) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bulb IP Address") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text("192.168.0.110") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onSave(text.trim()) })
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun BulbListItem(bulb: WizBulb, isSelected: Boolean, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val scale = liquidSpringScale(isFocused, false, focusScale = 1.03f)

    val bg by animateColorAsState(
        targetValue = when {
            isFocused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
            isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            else -> Color.White.copy(alpha = 0.05f)
        },
        animationSpec = tween(160),
        label = "bulb_bg"
    )
    val border = when {
        isFocused -> Color.White
        isSelected -> MaterialTheme.colorScheme.primary
        else -> Color.White.copy(alpha = 0.15f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .liquidSpecularSweep(isFocused)
            .border(if (isFocused) 2.dp else 1.dp, border, RoundedCornerShape(10.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Lightbulb,
            contentDescription = null,
            tint = if (isSelected || isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(bulb.displayName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text("MAC: ${bulb.mac}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isSelected) {
            Icon(Icons.Filled.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

// =============================================================================
// Sync Mode Presets with Sliding Liquid Glass Pill
// =============================================================================
@Composable
private fun SyncModeCard(selectedMode: SyncMode, onSelectMode: (SyncMode) -> Unit) {
    val modes = SyncMode.entries
    val selectedIndex = modes.indexOf(selectedMode).coerceAtLeast(0)

    LiquidGlassCard(title = "Sync Mode", icon = Icons.Outlined.Tune) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                .padding(4.dp)
        ) {
            val itemWidth = maxWidth / modes.size
            val indicatorOffset by animateDpAsState(
                targetValue = itemWidth * selectedIndex,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "mode_pill_x"
            )

            // Sliding Liquid Glass Pill
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(itemWidth)
                    .height(60.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.34f), Color.Transparent)
                        )
                    )
                    .border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.12f))
                        ),
                        RoundedCornerShape(13.dp)
                    )
            )

            Row(modifier = Modifier.fillMaxWidth()) {
                modes.forEach { mode ->
                    ModeChip(
                        mode = mode,
                        isSelected = mode == selectedMode,
                        onClick = { onSelectMode(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        AnimatedContent(
            targetState = selectedMode.description,
            transitionSpec = {
                (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith
                    (fadeOut(tween(150)) + slideOutVertically { -it / 3 })
            },
            label = "mode_desc"
        ) { desc ->
            Text(
                text = desc,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ModeChip(mode: SyncMode, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val (icon, label) = when (mode) {
        SyncMode.CINEMATIC -> Icons.Outlined.Movie to "Cinematic"
        SyncMode.VIBRANT -> Icons.Outlined.Gamepad to "Vibrant"
        SyncMode.HYPER -> Icons.Outlined.Bolt to "Hyper"
        SyncMode.RELAX -> Icons.Outlined.SelfImprovement to "Relax"
    }

    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale = liquidSpringScale(isFocused, isPressed, focusScale = 1.06f)
    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) 1.18f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "chip_icon_scale"
    )

    val textColor by animateColorAsState(
        targetValue = when {
            isSelected -> MaterialTheme.colorScheme.onPrimary
            isFocused -> Color.White
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "chip_txt"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .height(60.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(13.dp))
            .then(
                if (isFocused && !isSelected) Modifier.background(Color.White.copy(alpha = 0.08f))
                else Modifier
            )
            .border(
                width = if (isFocused) 2.dp else 0.dp,
                color = if (isFocused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(13.dp)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 4.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = textColor,
            modifier = Modifier
                .size(21.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

// =============================================================================
// Custom Liquid Glass Sliders (Touch + TV D-pad Left/Right with spring fill)
// =============================================================================
@Composable
private fun SliderControlsCard(
    brightnessCap: Int,
    saturationBoost: Float,
    lerpAlpha: Float,
    onBrightnessCapChange: (Int) -> Unit,
    onSaturationBoostChange: (Float) -> Unit,
    onLerpAlphaChange: (Float) -> Unit
) {
    LiquidGlassCard(title = "Fine Tune", icon = Icons.Outlined.Settings) {
        LiquidGlassSlider(
            label = "Brightness Cap",
            valueLabel = "${brightnessCap}%",
            value = brightnessCap.toFloat(),
            onValueChange = { onBrightnessCapChange(it.roundToInt()) },
            valueRange = 10f..100f,
            dpadStep = 5f,
            icon = Icons.Outlined.Brightness6
        )

        Spacer(Modifier.height(10.dp))

        LiquidGlassSlider(
            label = "Saturation Boost",
            valueLabel = "%.1fx".format(saturationBoost),
            value = saturationBoost,
            onValueChange = onSaturationBoostChange,
            valueRange = 1.0f..3.0f,
            dpadStep = 0.2f,
            icon = Icons.Outlined.Palette
        )

        Spacer(Modifier.height(10.dp))

        LiquidGlassSlider(
            label = "Smoothing Speed",
            valueLabel = when {
                lerpAlpha < 0.2f -> "Slow"
                lerpAlpha < 0.5f -> "Medium"
                lerpAlpha < 0.85f -> "Fast"
                else -> "Instant"
            },
            value = lerpAlpha,
            onValueChange = onLerpAlphaChange,
            valueRange = 0.05f..1.0f,
            dpadStep = 0.1f,
            icon = Icons.Outlined.Speed
        )
    }
}

@Composable
private fun LiquidGlassSlider(
    label: String,
    valueLabel: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    dpadStep: Float,
    icon: ImageVector
) {
    var isFocused by remember { mutableStateOf(false) }
    var trackWidthPx by remember { mutableFloatStateOf(1f) }

    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start))
        .coerceIn(0f, 1f)
    val animFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "slider_frac"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isFocused) 1.25f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "thumb_scale"
    )

    val primaryColor = MaterialTheme.colorScheme.primary

    fun updateFromX(x: Float) {
        val f = (x / trackWidthPx).coerceIn(0f, 1f)
        onValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isFocused) Color.White.copy(alpha = 0.09f) else Color.Transparent)
            .border(
                width = if (isFocused) 1.5.dp else 0.dp,
                color = if (isFocused) Color.White else Color.Transparent,
                shape = RoundedCornerShape(14.dp)
            )
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            onValueChange((value - dpadStep).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        Key.DirectionRight -> {
                            onValueChange((value + dpadStep).coerceIn(valueRange.start, valueRange.endInclusive))
                            true
                        }
                        else -> false
                    }
                } else false
            }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = primaryColor, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Text(
                valueLabel,
                style = MaterialTheme.typography.labelLarge,
                color = if (isFocused) Color.White else primaryColor,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.height(10.dp))

        // Custom Liquid Glass capsule slider
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(valueRange) {
                    detectTapGestures { offset -> updateFromX(offset.x) }
                }
                .pointerInput(valueRange) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                }
        ) {
            val trackH = 12.dp.toPx()
            val trackTop = (size.height - trackH) / 2f
            val corner = CornerRadius(trackH / 2f, trackH / 2f)

            // Frosted glass track background
            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackH),
                cornerRadius = corner
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f),
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackH),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )

            // Liquid active fill with top specular gloss
            val fillW = (size.width * animFraction).coerceAtLeast(trackH)
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.78f), primaryColor)
                ),
                topLeft = Offset(0f, trackTop),
                size = Size(fillW, trackH),
                cornerRadius = corner
            )
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.42f), Color.Transparent)
                ),
                topLeft = Offset(0f, trackTop),
                size = Size(fillW, trackH * 0.55f),
                cornerRadius = corner
            )

            // Glossy glass thumb
            val thumbRadius = 9.dp.toPx() * thumbScale
            val thumbX = (size.width * animFraction).coerceIn(thumbRadius, size.width - thumbRadius)
            val thumbCenter = Offset(thumbX, size.height / 2f)
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = thumbCenter
            )
            drawCircle(
                color = primaryColor.copy(alpha = 0.35f),
                radius = thumbRadius,
                center = thumbCenter,
                style = Stroke(width = 2.dp.toPx())
            )
        }
    }
}

// =============================================================================
// Perfected Liquid Glass Card Shell
// =============================================================================
@Composable
private fun LiquidGlassCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val rimBrush = remember(primaryColor) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.40f),
                Color.White.copy(alpha = 0.08f),
                primaryColor.copy(alpha = 0.32f)
            )
        )
    }
    val sheenBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.13f),
                Color.White.copy(alpha = 0.025f),
                Color.Transparent
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.68f))
            .background(sheenBrush)
            .border(1.dp, rimBrush, RoundedCornerShape(22.dp))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}
