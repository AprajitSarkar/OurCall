package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SyncLock
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.crypto.CryptoManager
import com.example.data.local.AppBackgroundStyle
import com.example.data.local.AppThemePreset
import com.example.data.local.FpsOption
import com.example.data.local.LocalProfileEntity
import com.example.data.local.ResolutionOption
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.diagnostics.AppDiagnosticsLogger
import com.example.ui.components.CustomAppStatusRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.OurCallAvatar
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
import com.example.ui.theme.OurCallWallpaperCanvas
import com.example.update.GitHubUpdateManager
import com.example.update.UpdateUiState
import com.example.webrtc.CameraCapabilityHelper
import kotlin.math.roundToInt

/**
 * Clean native Signal/WhatsApp Settings with CustomAppStatusRow, non-wrapping FlowRow
 * Resolution & FPS chips for Camera and Screen Share defaults, Adaptive Bitrate,
 * Private Chat Media storage default, Privacy Shield, Discovery, and display Hz readout.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    profile: LocalProfileEntity?,
    friendsCount: Int,
    callsCount: Int,
    maxRefreshRateHz: Float,
    settings: UserSettings,
    onBack: () -> Unit,
    onPublicDiscoverableChanged: (Boolean) -> Unit,
    onSecureScreenChanged: (Boolean) -> Unit,
    onSaveChatMediaToGalleryChanged: (Boolean) -> Unit,
    onNoiseSuppressionChanged: (Boolean) -> Unit,
    onCameraResolutionChanged: (ResolutionOption) -> Unit,
    onCameraFpsChanged: (FpsOption) -> Unit,
    onScreenShareResolutionChanged: (ResolutionOption) -> Unit,
    onScreenShareFpsChanged: (FpsOption) -> Unit,
    onAdaptiveBitrateChanged: (Boolean) -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onThemePresetChanged: (AppThemePreset) -> Unit = {},
    onBackgroundStyleChanged: (AppBackgroundStyle) -> Unit = {},
    onSurfaceTransparencyChanged: (Float) -> Unit = {},
    updateState: UpdateUiState = UpdateUiState(),
    onGithubRepoSlugChanged: (String) -> Unit = {},
    onAutoCheckUpdatesChanged: (Boolean) -> Unit = {},
    onCheckUpdatesNow: () -> Unit = {},
    onOpenUpdateScreen: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onTriggerRecoveryScan: () -> Unit
) {
    val context = LocalContext.current
    val deviceCaps = remember(context) { CameraCapabilityHelper.queryDeviceCapabilities(context) }
    val diagnosticsCount = remember(context) { AppDiagnosticsLogger.loadEntries(context).size }
    var showGitHubRepoDialog by remember { mutableStateOf(false) }
    var repoInput by remember(settings.githubRepoSlug) { mutableStateOf(settings.githubRepoSlug) }

    if (showGitHubRepoDialog) {
        val normalized = GitHubUpdateManager.normalizeRepoSlug(repoInput)
        val isValid = repoInput.isBlank() || GitHubUpdateManager.isValidRepoSlug(repoInput)
        AlertDialog(
            onDismissRequest = { showGitHubRepoDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Link GitHub Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Enter your GitHub repository (e.g. username/OurCall or full GitHub URL). OurCall checks its latest Release automatically in the background.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        singleLine = true,
                        label = { Text("owner/repo") },
                        placeholder = { Text("username/OurCall") },
                        isError = !isValid,
                        supportingText = if (!isValid) {
                            { Text("Use format owner/repo (e.g. aprajit/OurCall)") }
                        } else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_repo_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isValid,
                    onClick = {
                        onGithubRepoSlugChanged(normalized)
                        showGitHubRepoDialog = false
                    },
                    modifier = Modifier.testTag("save_github_repo_button")
                ) {
                    Text("Save & Check")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGitHubRepoDialog = false }) { Text("Cancel") }
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight
        val horizontalSafeInsets = WindowInsets.displayCutout
            .only(WindowInsetsSides.Horizontal)
            .union(WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal))

        OurCallWallpaperCanvas(modifier = Modifier.fillMaxSize())

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.navigationBars.union(WindowInsets.navigationBarsIgnoringVisibility),
            topBar = {
                Column(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f))
                        .windowInsetsPadding(horizontalSafeInsets)
                ) {
                    if (!isLandscape) {
                        CustomAppStatusRow()
                    }
                    TopAppBar(
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        ),
                        title = {
                            Text(
                                text = stringResource(R.string.settings_title),
                                style = MaterialTheme.typography.titleLarge
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = onBack,
                                modifier = Modifier.testTag("settings_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Navigate back"
                                )
                            }
                        }
                    )
                }
            }
        ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(horizontalSafeInsets),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(bottom = 36.dp)
            ) {
                // Identity & Hardware Capabilities Header
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            OurCallAvatar(
                                username = profile?.username ?: "O",
                                isOnline = true,
                                size = 60.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "@${profile?.username ?: "local"}",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "$friendsCount friends • $callsCount calls stored locally",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Key ${
                                        profile?.publicKeyBase64?.let { CryptoManager.computeShortFingerprint(it) } ?: "—"
                                    }  •  ID ${profile?.deviceId?.take(8) ?: "—"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalButton(
                                onClick = onTriggerRecoveryScan,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("trigger_recovery_button")
                            ) {
                                Icon(Icons.Filled.SyncLock, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.settings_recovery_button), maxLines = 1)
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(50)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Speed,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${maxRefreshRateHz.roundToInt()}Hz • ${deviceCaps.summaryLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = MonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                    FullHairline()
                }

                // Section: Camera Video Quality Defaults
                item {
                    SectionLabel("CAMERA VIDEO QUALITY")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Auto adapts to network speed. Selecting a resolution & FPS locks that exact camera quality.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Camera Resolution", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResolutionOption.entries.forEach { option ->
                                QualityFilterChip(
                                    label = option.label,
                                    selected = settings.cameraResolution == option,
                                    onClick = { onCameraResolutionChanged(option) }
                                )
                            }
                        }
                        Text("Camera Frame Rate", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FpsOption.entries.forEach { option ->
                                QualityFilterChip(
                                    label = option.label,
                                    selected = settings.cameraFps == option,
                                    onClick = { onCameraFpsChanged(option) }
                                )
                            }
                        }
                    }
                    FullHairline()
                }

                // Section: Screen Share Quality Defaults
                item {
                    SectionLabel("SCREEN SHARE QUALITY")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Auto adapts to network speed. Selecting 1080p • 60 FPS (or any target) forces that exact resolution & FPS with system audio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Screen Share Resolution", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResolutionOption.entries.forEach { option ->
                                QualityFilterChip(
                                    label = option.label,
                                    selected = settings.screenShareResolution == option,
                                    onClick = { onScreenShareResolutionChanged(option) }
                                )
                            }
                        }
                        Text("Frame Rate", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FpsOption.entries.forEach { option ->
                                QualityFilterChip(
                                    label = option.label,
                                    selected = settings.screenShareFps == option,
                                    onClick = { onScreenShareFpsChanged(option) }
                                )
                            }
                        }
                    }
                    HairlineDivider(startIndent = 58.dp)
                    FlatSwitchRow(
                        icon = Icons.Filled.HighQuality,
                        title = "Adaptive High Bitrate",
                        subtitle = "Dynamically protects crisp resolution over Wi-Fi and cellular.",
                        checked = settings.adaptiveBitrateEnabled,
                        testTag = "adaptive_bitrate_switch",
                        onCheckedChange = onAdaptiveBitrateChanged
                    )
                    HairlineDivider(startIndent = 58.dp)
                    FlatSwitchRow(
                        icon = Icons.Filled.Mic,
                        title = stringResource(R.string.settings_noise_title),
                        subtitle = stringResource(R.string.settings_noise_desc),
                        checked = settings.noiseSuppressionEnabled,
                        testTag = "noise_suppression_switch",
                        onCheckedChange = onNoiseSuppressionChanged
                    )
                    FullHairline()
                }

                // Section: Privacy, Discovery & Chat Media Storage
                item {
                    SectionLabel(stringResource(R.string.settings_privacy_section))
                    FlatSwitchRow(
                        icon = Icons.Filled.Public,
                        title = stringResource(R.string.settings_public_title),
                        subtitle = stringResource(R.string.settings_public_desc),
                        checked = settings.publicDiscoverable,
                        testTag = "public_discoverable_switch",
                        onCheckedChange = onPublicDiscoverableChanged
                    )
                    HairlineDivider(startIndent = 58.dp)
                    FlatSwitchRow(
                        icon = Icons.Filled.ScreenshotMonitor,
                        title = stringResource(R.string.settings_secure_screen_title),
                        subtitle = stringResource(R.string.settings_secure_screen_desc),
                        checked = settings.secureScreenEnabled,
                        testTag = "secure_screen_switch",
                        onCheckedChange = onSecureScreenChanged
                    )
                    HairlineDivider(startIndent = 58.dp)
                    FlatSwitchRow(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "Save Chat Media to Gallery",
                        subtitle = "Off by default: received photos & videos stay strictly private inside OurCall.",
                        checked = settings.saveChatMediaToGallery,
                        testTag = "save_chat_media_switch",
                        onCheckedChange = onSaveChatMediaToGalleryChanged
                    )
                    FullHairline()
                }

                // Section: Live Themes, Wallpapers & Surface Transparency
                item {
                    SectionLabel(stringResource(R.string.settings_appearance_section))
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChanged(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size)
                            ) {
                                Text(mode.label)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Live Color Theme", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppThemePreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = settings.themePreset == preset,
                                    onClick = { onThemePresetChanged(preset) },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(Color(preset.accentHex))
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = preset.label,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                        selectedLabelColor = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                        }

                        Text("Wallpaper Style", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppBackgroundStyle.entries.forEach { style ->
                                QualityFilterChip(
                                    label = style.label,
                                    selected = settings.backgroundStyle == style,
                                    onClick = { onBackgroundStyleChanged(style) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Surface Transparency",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "${(settings.surfaceTransparency * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.surfaceTransparency.coerceIn(0.70f, 1.0f),
                            onValueChange = { onSurfaceTransparencyChanged(it) },
                            valueRange = 0.70f..1.0f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("surface_transparency_slider")
                        )
                    }
                    FullHairline()
                }

                // Section: App Updates (GitHub Releases)
                item {
                    SectionLabel("APP UPDATES (GITHUB)")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                repoInput = settings.githubRepoSlug
                                showGitHubRepoDialog = true
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                            .testTag("link_github_repo_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Link,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Linked GitHub Repository", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = settings.githubRepoSlug.ifBlank { "Tap to link owner/repo (auto-linked on GitHub builds)" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (settings.githubRepoSlug.isNotBlank()) MonoFontFamily else null,
                                color = if (settings.githubRepoSlug.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = "Edit GitHub repository",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HairlineDivider(startIndent = 58.dp)
                    FlatSwitchRow(
                        icon = Icons.Filled.CloudDownload,
                        title = "Auto-Check Updates in Background",
                        subtitle = "Detect new GitHub Releases automatically and show the Update Screen.",
                        checked = settings.autoCheckUpdates,
                        testTag = "auto_check_updates_switch",
                        onCheckedChange = onAutoCheckUpdatesChanged
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Installed Version: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.OURCALL_VERSION_CODE} • ${BuildConfig.OURCALL_BUILD_SHA})" +
                                if (updateState.statusMessage.isNotBlank()) "\n${updateState.statusMessage}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = if (updateState.availableUpdate != null) OnlinePulseGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onCheckUpdatesNow,
                                enabled = !updateState.isChecking,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("check_updates_now_button")
                            ) {
                                if (updateState.isChecking) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Checking…")
                                } else {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Check Now")
                                }
                            }
                            if (updateState.availableUpdate != null) {
                                Button(
                                    onClick = onOpenUpdateScreen,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("view_available_update_button")
                                ) {
                                    Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Update")
                                }
                            }
                        }
                    }
                    FullHairline()
                }

                // Section: Diagnostics & Crash Logs
                item {
                    SectionLabel("DIAGNOSTICS & CRASH LOGS")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenDiagnostics)
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                            .testTag("open_diagnostics_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BugReport,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Diagnostics & Crash Logs", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "$diagnosticsCount logged event(s) saved in OurCallLogs • Copy or clear anytime",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Filled.ChevronRight,
                            contentDescription = "Open Diagnostics Logs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FullHairline()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "OurCall v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Version Code ${BuildConfig.OURCALL_VERSION_CODE} • Commit ${BuildConfig.OURCALL_BUILD_SHA}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun QualityFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
            selectedLabelColor = MaterialTheme.colorScheme.primary
        )
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
        ),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)
    )
}

@Composable
private fun FullHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.6.dp)
            .background(MaterialTheme.colorScheme.outlineVariant)
    )
}

@Composable
private fun FlatSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
