package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SyncLock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.crypto.CryptoManager
import com.example.data.local.FpsOption
import com.example.data.local.LocalProfileEntity
import com.example.data.local.ResolutionOption
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.ui.components.CustomAppStatusRow
import com.example.ui.components.HairlineDivider
import com.example.ui.components.OurCallAvatar
import com.example.ui.theme.MonoFontFamily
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
    onTriggerRecoveryScan: () -> Unit
) {
    val context = LocalContext.current
    val deviceCaps = remember(context) { CameraCapabilityHelper.queryDeviceCapabilities(context) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = {
            Column {
                CustomAppStatusRow()
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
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
                .padding(innerPadding),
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

                // Section: Camera Quality Defaults
                item {
                    SectionLabel("CAMERA CALL DEFAULTS")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Resolution", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Text("Frame Rate", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    SectionLabel("SCREEN SHARE DEFAULTS")
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Resolution", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

                // Section: Appearance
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
