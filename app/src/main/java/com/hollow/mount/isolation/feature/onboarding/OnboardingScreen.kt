package com.hollow.mount.isolation.feature.onboarding

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hollow.mount.isolation.feature.settings.SettingsViewModel
import com.hollow.mount.isolation.model.HollowIconTheme
import com.hollow.mount.isolation.ui.components.HollowDynamicEmblem
import com.hollow.mount.ui.m3e.M3EButton
import com.hollow.mount.ui.m3e.M3EGroupPosition
import com.hollow.mount.ui.m3e.M3EGroupedCard
import com.hollow.mount.ui.m3e.M3EMotion
import com.hollow.mount.ui.m3e.M3ETonalIconButton
import com.hollow.mount.ui.m3e.rememberReducedMotionEnabled
import com.hollow.mount.ui.theme.JakartaFontFamily
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private fun hasAllFilesAccess(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        val read = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val write = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        read && write
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

internal fun isRootVerifiedStatus(status: String): Boolean {
    val s = status.lowercase()
    return s.contains("uid 0") || s.contains("uid=0") || s.contains("verified")
}

/**
 * 3-step Material 3 Expressive Wavy Onboarding Flow:
 *  - Step 0: Expressive Intro Hero (animated scalloped cookie emblem + flowing waves + Get Started)
 *  - Step 1: Permissions (All Files Access + Notifications with live ON_RESUME refresh)
 *  - Step 2: Root & LSPosed Setup Guide (live Root/LSPosed verification + 3-step guide + Start App)
 */
@Composable
fun OnboardingScreen(
    viewModel: SettingsViewModel,
    initialPage: Int = 0,
    onDismiss: (() -> Unit)? = null,
    onContinue: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsState()
    val isLsposedActive by viewModel.isLsposedActive.collectAsState()
    val hookStatus by viewModel.hookStatus.collectAsState()
    val rootStatus by viewModel.rootStatus.collectAsState()

    var storageGranted by remember { mutableStateOf(hasAllFilesAccess(context)) }
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    val rootGranted = remember(rootStatus) { isRootVerifiedStatus(rootStatus) }

    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, 2),
        pageCount = { 3 }
    )

    BackHandler(enabled = pagerState.currentPage > 0 || onDismiss != null) {
        if (onDismiss != null && pagerState.currentPage == initialPage.coerceIn(0, 2)) {
            onDismiss()
        } else if (pagerState.currentPage > 0) {
            scope.launch {
                pagerState.animateScrollToPage(pagerState.currentPage - 1)
            }
        } else {
            onDismiss?.invoke()
        }
    }

    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        storageGranted = hasAllFilesAccess(context)
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        notificationsGranted = hasNotificationPermission(context)
    }

    val requestStoragePermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Throwable) {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Unable to open system storage settings.")
                    }
                }
            }
        } else {
            val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            } else {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            legacyStorageLauncher.launch(perms)
        }
    }

    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            notificationsGranted = true
        }
    }

    LaunchedEffect(Unit) {
        storageGranted = hasAllFilesAccess(context)
        notificationsGranted = hasNotificationPermission(context)
        viewModel.refreshDiagnostics()
        viewModel.checkRoot()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                storageGranted = hasAllFilesAccess(context)
                notificationsGranted = hasNotificationPermission(context)
                viewModel.refreshDiagnostics()
                viewModel.checkRoot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val wavePhase: Float
    val cookieRotation: Float
    if (reducedMotion) {
        wavePhase = 0f
        cookieRotation = 0f
    } else {
        val waveTransition = rememberInfiniteTransition(label = "onboarding_wave_motion")
        val animatedWave by waveTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "onboarding_wave_phase"
        )
        val animatedRotation by waveTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 26000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "onboarding_cookie_rotation"
        )
        wavePhase = animatedWave
        cookieRotation = animatedRotation
    }

    val stepProgress by animateFloatAsState(
        targetValue = (pagerState.currentPage + 1) / 3f,
        animationSpec = if (reducedMotion) androidx.compose.animation.core.snap() else spring(stiffness = Spring.StiffnessMediumLow),
        label = "step_wavy_progress"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background)
            .testTag("onboarding_screen")
    ) {
        // Subtle Theme-Aware Expressive Ambient Wave Backdrop
        ExpressiveAmbientWavesBackdrop(
            phase = wavePhase,
            primaryTint = scheme.primaryContainer.copy(alpha = if (settings.darkTheme) 0.28f else 0.48f),
            secondaryTint = scheme.tertiaryContainer.copy(alpha = if (settings.darkTheme) 0.18f else 0.34f),
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .align(Alignment.TopCenter)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Expressive Header: Wavy Step Track + Morphing Dots + Theme Switcher
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(3) { idx ->
                        val active = pagerState.currentPage == idx
                        val passed = idx < pagerState.currentPage
                        val dotWidth by animateDpAsState(
                            targetValue = if (active) 28.dp else 8.dp,
                            animationSpec = M3EMotion.spatialDpFast,
                            label = "dot_w_$idx"
                        )
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                active -> scheme.primary
                                passed -> scheme.primary.copy(alpha = 0.55f)
                                else -> scheme.outlineVariant.copy(alpha = 0.6f)
                            },
                            label = "dot_c_$idx"
                        )
                        Box(
                            modifier = Modifier
                                .height(8.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                }

                M3ETonalIconButton(
                    onClick = { viewModel.setDarkTheme(!settings.darkTheme) },
                    icon = if (settings.darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                    contentDescription = if (settings.darkTheme) "Switch to light theme" else "Switch to dark theme",
                    size = 48.dp,
                    iconSize = 19.dp,
                    modifier = Modifier.testTag("btn_onboarding_theme_toggle")
                )
            }

            // Expressive Wavy Step Progress Line
            ExpressiveWavyTrack(
                progress = stepProgress,
                phase = wavePhase,
                activeColor = scheme.primary,
                trackColor = scheme.outlineVariant.copy(alpha = 0.35f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(10.dp)
            )

            // 3-Page Expressive Pager
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { page ->
                when (page) {
                    0 -> IntroHeroPage(
                        cookieRotation = cookieRotation,
                        wavePhase = wavePhase
                    )
                    1 -> PermissionsStepPage(
                        storageGranted = storageGranted,
                        notificationsGranted = notificationsGranted,
                        onRequestStorage = requestStoragePermission,
                        onRequestNotifications = requestNotificationPermission,
                        cookieRotation = cookieRotation
                    )
                    else -> RootLsposedGuidePage(
                        rootGranted = rootGranted,
                        rootStatus = rootStatus,
                        isLsposedActive = isLsposedActive,
                        hookSummary = hookStatus.summary,
                        onVerifyRoot = { viewModel.checkRoot() },
                        onRecheckLsposed = { viewModel.refreshDiagnostics() },
                        cookieRotation = cookieRotation
                    )
                }
            }

            // Bottom Expressive Navigation Controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                if (pagerState.currentPage > 0) {
                    M3ETonalIconButton(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage - 1)
                            }
                        },
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Previous step",
                        size = 54.dp,
                        iconSize = 22.dp,
                        modifier = Modifier.testTag("btn_onboarding_back")
                    )
                }

                M3EButton(
                    onClick = {
                        when (pagerState.currentPage) {
                            0 -> scope.launch { pagerState.animateScrollToPage(1) }
                            1 -> scope.launch { pagerState.animateScrollToPage(2) }
                            else -> onContinue()
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .testTag("btn_onboarding_continue")
                ) {
                    Text(
                        text = when {
                            pagerState.currentPage == 0 -> "Get Started"
                            pagerState.currentPage == 1 -> "Continue"
                            onDismiss != null -> "Done"
                            else -> "Start Hollow Mount"
                        },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = JakartaFontFamily
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp)
        )
    }
}

@Composable
private fun IntroHeroPage(
    cookieRotation: Float,
    wavePhase: Float
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        // Expressive Rotating 10-Lobe Scalloped Cookie Emblem
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(144.dp)
        ) {
            ExpressiveScallopedCookie(
                color = scheme.primaryContainer,
                rotationDegrees = cookieRotation,
                lobes = 10,
                modifier = Modifier.fillMaxSize()
            )
            ExpressiveScallopedCookie(
                color = scheme.primary.copy(alpha = 0.16f),
                rotationDegrees = -cookieRotation * 0.6f,
                lobes = 8,
                modifier = Modifier.size(106.dp)
            )
            HollowDynamicEmblem(
                iconTheme = HollowIconTheme.OBSIDIAN_MINIMAL,
                size = 64.dp
            )
        }

        Spacer(modifier = Modifier.height(28.dp))

        Surface(
            shape = CircleShape,
            color = scheme.secondaryContainer
        ) {
            Text(
                text = "STORAGE ISOLATION",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = scheme.onSecondaryContainer,
                fontFamily = JakartaFontFamily,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Hollow Mount",
            fontSize = 34.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.8).sp,
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Keep selected apps in their own private storage space, with optional password lock.",
            fontSize = 15.sp,
            lineHeight = 22.sp,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.height(28.dp))

        // Expressive Feature Highlights Strip
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            IntroFeatureTile(
                position = M3EGroupPosition.TOP,
                icon = Icons.Default.Apps,
                title = "Private App Storage",
                subtitle = "Give each app its own clean, isolated folder"
            )
            IntroFeatureTile(
                position = M3EGroupPosition.MIDDLE,
                icon = Icons.Default.Lock,
                title = "Optional Drive Lock",
                subtitle = "Lock your entire private drive with a password"
            )
            IntroFeatureTile(
                position = M3EGroupPosition.BOTTOM,
                icon = Icons.Default.Folder,
                title = "Private Files & Safe",
                subtitle = "Built-in file browser, gallery & locked Safe Folder"
            )
        }
    }
}

@Composable
private fun PermissionsStepPage(
    storageGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestStorage: () -> Unit,
    onRequestNotifications: () -> Unit,
    cookieRotation: Float
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(84.dp)
        ) {
            ExpressiveScallopedCookie(
                color = scheme.primaryContainer,
                rotationDegrees = cookieRotation,
                lobes = 10,
                modifier = Modifier.fillMaxSize()
            )
            Icon(
                imageVector = Icons.Default.Storage,
                contentDescription = "Permissions",
                tint = scheme.onPrimaryContainer,
                modifier = Modifier.size(34.dp)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Grant Permissions",
            fontSize = 27.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp,
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Allow storage and notification access so the file manager, gallery, and background jobs work smoothly.",
            fontSize = 14.5.sp,
            lineHeight = 21.sp,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )

        Spacer(modifier = Modifier.height(28.dp))

        ExpressivePermissionCard(
            position = M3EGroupPosition.TOP,
            icon = Icons.Default.Storage,
            title = "All Files Access",
            subtitle = if (storageGranted) {
                "Granted — full access to browse and organize vault files"
            } else {
                "Required to manage isolated app folders and media"
            },
            isReady = storageGranted,
            actionLabel = "Grant",
            onAction = onRequestStorage,
            testTag = "onboarding_perm_storage"
        )

        Spacer(modifier = Modifier.height(4.dp))

        ExpressivePermissionCard(
            position = M3EGroupPosition.BOTTOM,
            icon = Icons.Default.Notifications,
            title = "Notifications",
            subtitle = if (notificationsGranted) {
                "Allowed — live progress alerts for file operations"
            } else {
                "Used for background copy, move, and archive progress"
            },
            isReady = notificationsGranted,
            actionLabel = "Allow",
            onAction = onRequestNotifications,
            testTag = "onboarding_perm_notifications"
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Statuses refresh automatically when you return from system settings.",
            fontSize = 12.5.sp,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )
    }
}

@Composable
private fun RootLsposedGuidePage(
    rootGranted: Boolean,
    rootStatus: String,
    isLsposedActive: Boolean,
    hookSummary: String,
    onVerifyRoot: () -> Unit,
    onRecheckLsposed: () -> Unit,
    cookieRotation: Float
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(84.dp)
        ) {
            ExpressiveScallopedCookie(
                color = if (rootGranted && isLsposedActive) scheme.primaryContainer else scheme.tertiaryContainer,
                rotationDegrees = cookieRotation,
                lobes = 10,
                modifier = Modifier.fillMaxSize()
            )
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Root and LSPosed",
                tint = if (rootGranted && isLsposedActive) scheme.onPrimaryContainer else scheme.onTertiaryContainer,
                modifier = Modifier.size(34.dp)
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "Setup Guide",
            fontSize = 27.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp,
            color = scheme.onBackground,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Hollow Mount uses Root and LSPosed to keep selected apps in private storage.",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            fontFamily = JakartaFontFamily
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Live Environment Checks
        ExpressivePermissionCard(
            position = M3EGroupPosition.TOP,
            icon = Icons.Default.Terminal,
            title = "Root Access",
            subtitle = rootStatus,
            isReady = rootGranted,
            actionLabel = "Check",
            onAction = onVerifyRoot,
            testTag = "onboarding_perm_root"
        )

        Spacer(modifier = Modifier.height(3.dp))

        ExpressivePermissionCard(
            position = M3EGroupPosition.BOTTOM,
            icon = Icons.Default.Shield,
            title = "LSPosed Module",
            subtitle = hookSummary,
            isReady = isLsposedActive,
            actionLabel = "Recheck",
            onAction = onRecheckLsposed,
            actionClickable = true,
            testTag = "onboarding_perm_lsposed"
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 3-Step Visual Guide Card
        M3EGroupedCard(
            position = M3EGroupPosition.SINGLE,
            outerRadius = 26.dp,
            containerColor = scheme.surfaceContainer,
            borderColor = scheme.outlineVariant.copy(alpha = 0.35f)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Text(
                    text = "HOW TO GET STARTED",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.0.sp,
                    color = scheme.primary,
                    fontFamily = JakartaFontFamily
                )
                GuideStepItem(
                    step = "1",
                    title = "Enable in LSPosed",
                    desc = "Open LSPosed Manager, turn on Hollow Mount, and select the apps you want to isolate."
                )
                GuideStepItem(
                    step = "2",
                    title = "Add Apps on Home",
                    desc = "Tap '+ Add App' on Home and switch on protection for any app."
                )
                GuideStepItem(
                    step = "3",
                    title = "Optional Drive Lock",
                    desc = "Turn on Drive Encryption anytime in Settings → Drive Encryption."
                )
            }
        }
    }
}

@Composable
private fun IntroFeatureTile(
    position: M3EGroupPosition,
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    val scheme = MaterialTheme.colorScheme
    M3EGroupedCard(
        position = position,
        outerRadius = 24.dp,
        innerRadius = 6.dp,
        containerColor = scheme.surfaceContainer
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    fontFamily = JakartaFontFamily
                )
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }
        }
    }
}

@Composable
private fun ExpressivePermissionCard(
    position: M3EGroupPosition,
    icon: ImageVector,
    title: String,
    subtitle: String,
    isReady: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    actionClickable: Boolean = true,
    testTag: String
) {
    val scheme = MaterialTheme.colorScheme
    val iconBg by animateColorAsState(
        targetValue = if (isReady) scheme.primaryContainer else scheme.surfaceContainerHighest,
        label = "exp_perm_bg"
    )
    val iconFg by animateColorAsState(
        targetValue = if (isReady) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
        label = "exp_perm_fg"
    )

    M3EGroupedCard(
        position = position,
        onClick = if (!isReady && actionClickable) onAction else null,
        outerRadius = 26.dp,
        innerRadius = 6.dp,
        containerColor = scheme.surfaceContainer,
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(iconBg)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconFg,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    fontFamily = JakartaFontFamily
                )
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    color = if (isReady) scheme.primary else scheme.onSurfaceVariant,
                    fontFamily = JakartaFontFamily
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (isReady) {
                Surface(
                    shape = CircleShape,
                    color = scheme.primaryContainer
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Ready",
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Ready",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onPrimaryContainer,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = if (actionClickable) scheme.primary else scheme.surfaceContainerHighest,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .then(if (actionClickable) Modifier.clickable(onClick = onAction) else Modifier)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = actionLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (actionClickable) scheme.onPrimary else scheme.onSurfaceVariant,
                            fontFamily = JakartaFontFamily
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideStepItem(step: String, title: String, desc: String) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(scheme.primaryContainer)
        ) {
            Text(
                text = step,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = scheme.onPrimaryContainer,
                fontFamily = JakartaFontFamily
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                fontFamily = JakartaFontFamily
            )
            Text(
                text = desc,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = scheme.onSurfaceVariant,
                fontFamily = JakartaFontFamily
            )
        }
    }
}

/** Material 3 Expressive multi-lobe scalloped "Cookie" shape. */
@Composable
private fun ExpressiveScallopedCookie(
    color: Color,
    rotationDegrees: Float,
    lobes: Int = 10,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val baseR = minOf(cx, cy) * 0.90f
        val amp = minOf(cx, cy) * 0.09f
        val steps = 160
        val path = Path()
        for (i in 0..steps) {
            val theta = (2.0 * PI * i) / steps
            val r = baseR + amp * cos(lobes * theta).toFloat()
            val x = cx + r * cos(theta).toFloat()
            val y = cy + r * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        rotate(degrees = rotationDegrees, pivot = Offset(cx, cy)) {
            drawPath(path = path, color = color)
        }
    }
}

/** Expressive flowing sine-wave progress indicator for onboarding steps. */
@Composable
private fun ExpressiveWavyTrack(
    progress: Float,
    phase: Float,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val cy = size.height / 2f
        val strokePx = 3.2.dp.toPx()
        val amp = 2.6.dp.toPx()
        val splitX = (w * progress.coerceIn(0f, 1f)).coerceAtLeast(strokePx)

        // Inactive smooth tail
        if (splitX < w) {
            drawLine(
                color = trackColor,
                start = Offset(splitX + 4.dp.toPx(), cy),
                end = Offset(w, cy),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Active flowing expressive sine wave
        val path = Path()
        val wavelength = 24.dp.toPx()
        val samples = 72
        for (i in 0..samples) {
            val x = (splitX * i) / samples
            val y = cy + amp * sin((2.0 * PI * x / wavelength) - phase).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = activeColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
    }
}

/** Soft organic double-wave ambient backdrop matching current Material 3 color scheme. */
@Composable
private fun ExpressiveAmbientWavesBackdrop(
    phase: Float,
    primaryTint: Color,
    secondaryTint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        fun drawWave(baseY: Float, amp: Float, freq: Float, phaseShift: Float, topColor: Color) {
            val path = Path()
            path.moveTo(0f, 0f)
            path.lineTo(0f, baseY)
            val steps = 60
            for (i in 0..steps) {
                val x = (w * i) / steps
                val y = baseY + amp * sin((2.0 * PI * freq * i / steps) + phase + phaseShift).toFloat()
                path.lineTo(x, y)
            }
            path.lineTo(w, 0f)
            path.close()
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(topColor, Color.Transparent),
                    startY = 0f,
                    endY = h
                )
            )
        }

        drawWave(baseY = h * 0.62f, amp = 18.dp.toPx(), freq = 1.3f, phaseShift = 0f, topColor = primaryTint)
        drawWave(baseY = h * 0.46f, amp = 14.dp.toPx(), freq = 1.7f, phaseShift = 1.8f, topColor = secondaryTint)
    }
}
