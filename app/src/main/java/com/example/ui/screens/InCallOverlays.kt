package com.example.ui.screens

import android.app.Activity
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.view.WindowManager
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LooksOne
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PresentToAll
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.call.ActiveCallUiState
import com.example.call.ActiveInCallTransfer
import com.example.call.InCallMediaKind
import com.example.call.InCallPopupMedia
import com.example.call.PendingFileOffer
import com.example.chat.ChatMediaStorage
import com.example.data.local.FpsOption
import com.example.data.local.ResolutionOption
import com.example.ui.components.HairlineDivider
import com.example.ui.components.SelfDestructTimerPicker
import com.example.ui.components.SelfDestructTimerUtil
import com.example.ui.components.springPressScale
import com.example.ui.theme.CallCrimsonDark
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
import kotlinx.coroutines.delay
import java.io.File

/**
 * Edge-to-edge emerald progress bar pinned in the top status area during active in-call
 * media/file transfers. Tapping expands smoothly via spring animation to show %, transferred/
 * remaining bytes, live transfer speed, and a Cancel button.
 */
@Composable
fun TopTransferProgressBar(
    transfer: ActiveInCallTransfer,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val animatedProgress by animateFloatAsState(
        targetValue = transfer.progress,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 300f),
        label = "transfer_progress"
    )
    val percent = (animatedProgress * 100f).toInt().coerceIn(0, 100)
    val remaining = (transfer.totalBytes - transfer.transferredBytes).coerceAtLeast(0L)

    Surface(
        color = Color(0xEE0B1117),
        shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 380f))
            .testTag("top_transfer_progress_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = { animatedProgress },
                color = OnlinePulseGreen,
                trackColor = Color.White.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${if (transfer.isOutgoing) "Sending" else "Receiving"} ${transfer.fileName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = OnlinePulseGreen
                )
            }
            if (expanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "${ChatMediaStorage.formatBytes(transfer.transferredBytes)} / ${ChatMediaStorage.formatBytes(transfer.totalBytes)} (${ChatMediaStorage.formatBytes(remaining)} left)",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = Color.White.copy(alpha = 0.82f)
                        )
                        Text(
                            text = "Speed: ${ChatMediaStorage.formatBytes(transfer.speedBytesPerSec)}/s",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = OnlinePulseGreen
                        )
                    }
                    TextButton(onClick = onCancel) {
                        Text("Cancel", color = CallCrimsonDark, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Redesigned In-Call Control Sheet opened by swiping up from the bottom OR tapping the top-right 3-dot icon:
 * - Top: Quick circular icons for switching peer camera, toggling peer camera, switching local camera, toggling local camera.
 * - Middle: Every settings section collapsed by default (Video & Screen Quality; Privacy, Screen Share & PiP).
 * - Bottom: Only Peer Device Details expanded by default (Live RTT Ping, Network, Battery, View State, App Version).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InCallMoreOptionsSheet(
    callState: ActiveCallUiState,
    onDismiss: () -> Unit,
    onUpdateQuality: (ResolutionOption, FpsOption) -> Unit,
    onSwitchLocalCamera: () -> Unit,
    onToggleLocalVideo: () -> Unit,
    onRemoteFlipCamera: () -> Unit,
    onRemoteToggleCameraPower: () -> Unit,
    onRequestScreenShare: () -> Unit,
    onStopScreenShare: () -> Unit,
    onTogglePrivacyShield: () -> Unit,
    onEnterPipMode: () -> Unit
) {
    // Every setting collapsed by default; ONLY Device Details at the bottom expanded by default
    var qualityExpanded by remember { mutableStateOf(false) }
    var privacyExpanded by remember { mutableStateOf(false) }
    var detailsExpanded by remember { mutableStateOf(true) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 360f))
                .testTag("in_call_more_options_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Quick Camera Action Icons Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top
            ) {
                QuickCameraActionTile(
                    icon = Icons.Filled.Cameraswitch,
                    label = "Flip Peer",
                    active = false,
                    testTag = "quick_flip_peer_cam",
                    onClick = onRemoteFlipCamera
                )
                QuickCameraActionTile(
                    icon = if (callState.peerTelemetry.isCameraEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    label = if (callState.peerTelemetry.isCameraEnabled) "Peer Off" else "Peer On",
                    active = !callState.peerTelemetry.isCameraEnabled,
                    testTag = "quick_toggle_peer_cam",
                    onClick = onRemoteToggleCameraPower
                )
                QuickCameraActionTile(
                    icon = Icons.Filled.FlipCameraAndroid,
                    label = "Flip Mine",
                    active = false,
                    testTag = "quick_flip_local_cam",
                    onClick = onSwitchLocalCamera
                )
                QuickCameraActionTile(
                    icon = if (callState.isVideoEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    label = if (callState.isVideoEnabled) "Cam Off" else "Cam On",
                    active = !callState.isVideoEnabled,
                    testTag = "quick_toggle_local_cam",
                    onClick = onToggleLocalVideo
                )
            }

            HairlineDivider()

            // Section 1 (Collapsed by default): Video & Screen Quality
            CollapsibleCallSection(
                title = if (callState.isLocalScreenSharing) "Screen Share Quality" else "Video & Stream Quality",
                subtitle = "${callState.activeResolution.label} • ${callState.activeFps.label}",
                icon = Icons.Filled.Tune,
                expanded = qualityExpanded,
                testTag = "section_video_quality",
                onToggle = { qualityExpanded = !qualityExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ResolutionOption.entries.forEach { res ->
                            FilterChip(
                                selected = callState.activeResolution == res,
                                onClick = { onUpdateQuality(res, callState.activeFps) },
                                label = { Text(res.label, maxLines = 1, softWrap = false) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FpsOption.entries.forEach { fps ->
                            FilterChip(
                                selected = callState.activeFps == fps,
                                onClick = { onUpdateQuality(callState.activeResolution, fps) },
                                label = { Text(fps.label, maxLines = 1, softWrap = false) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }
            }

            // Section 2 (Collapsed by default): Privacy, Screen Share & PiP
            CollapsibleCallSection(
                title = "Privacy, Screen Share & PiP",
                subtitle = buildString {
                    append(if (callState.isPrivacyShieldActive) "Shield On" else "Shield Off")
                    if (callState.isLocalScreenSharing) append(" • Sharing Screen")
                },
                icon = Icons.Filled.Shield,
                expanded = privacyExpanded,
                testTag = "section_privacy_screen_pip",
                onToggle = { privacyExpanded = !privacyExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Shield, contentDescription = null, tint = OnlinePulseGreen)
                            Column {
                                Text("Privacy Shield", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Blocks screenshots & screen recording",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = callState.isPrivacyShieldActive,
                            onCheckedChange = { onTogglePrivacyShield() }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onDismiss()
                                if (callState.isLocalScreenSharing) onStopScreenShare() else onRequestScreenShare()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sheet_screen_share_button")
                        ) {
                            Icon(
                                imageVector = if (callState.isLocalScreenSharing) Icons.Filled.StopScreenShare else Icons.Filled.PresentToAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (callState.isLocalScreenSharing) "Stop Share" else "Share Screen", maxLines = 1)
                        }
                        Button(
                            onClick = {
                                onDismiss()
                                onEnterPipMode()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("sheet_pip_button")
                        ) {
                            Icon(Icons.Filled.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("System PiP", maxLines = 1)
                        }
                    }
                }
            }

            // Section 3 (Bottom — ONLY section expanded by default): Peer Device Details
            CollapsibleCallSection(
                title = "${callState.peerUsername} Device Details",
                subtitle = if (callState.telemetry.pingRttMs > 0) "${callState.telemetry.pingRttMs} ms • ${callState.peerTelemetry.networkType}" else callState.peerTelemetry.networkType,
                icon = Icons.Filled.Info,
                expanded = detailsExpanded,
                testTag = "section_device_details",
                onToggle = { detailsExpanded = !detailsExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TelemetryRow(
                        icon = Icons.Filled.NetworkPing,
                        label = "Live RTT Ping",
                        value = if (callState.telemetry.pingRttMs > 0) "${callState.telemetry.pingRttMs} ms" else "Measuring…"
                    )
                    TelemetryRow(
                        icon = Icons.Filled.Wifi,
                        label = "Peer Network",
                        value = callState.peerTelemetry.networkType
                    )
                    TelemetryRow(
                        icon = if (callState.peerTelemetry.isCharging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
                        label = "Peer Battery",
                        value = if (callState.peerTelemetry.batteryPercent >= 0) {
                            "${callState.peerTelemetry.batteryPercent}%${if (callState.peerTelemetry.isCharging) " • Charging" else ""}"
                        } else "Syncing…"
                    )
                    TelemetryRow(
                        icon = Icons.Filled.PictureInPictureAlt,
                        label = "Peer View State",
                        value = when {
                            callState.peerTelemetry.isInPipMode -> "Picture-in-Picture"
                            callState.peerTelemetry.isScreenSharing -> "Sharing Screen"
                            else -> "Active In-Call"
                        }
                    )
                    TelemetryRow(
                        icon = Icons.Filled.Info,
                        label = "Peer App Version",
                        value = if (callState.peerTelemetry.appVersion.isNotBlank()) {
                            "v${callState.peerTelemetry.appVersion}"
                        } else "Syncing…"
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun QuickCameraActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.width(74.dp)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .springPressScale(pressedScale = 0.88f, onClick = onClick)
                .clip(CircleShape)
                .background(
                    if (active) CallCrimsonDark.copy(alpha = 0.22f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                )
                .border(
                    width = 1.dp,
                    color = if (active) CallCrimsonDark.copy(alpha = 0.65f)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    shape = CircleShape
                )
                .testTag(testTag),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) CallCrimsonDark else OnlinePulseGreen,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CollapsibleCallSection(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    testTag: String,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(icon, contentDescription = null, tint = OnlinePulseGreen, modifier = Modifier.size(20.dp))
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!expanded && subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun TelemetryRow(icon: ImageVector, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = OnlinePulseGreen, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = MonoFontFamily,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * In-Call 4-Option Share sheet: Image, Video, Audio, File + View-Once & customizable self-destruct timer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InCallShareSheet(
    viewOnce: Boolean,
    timerSeconds: Long,
    onToggleViewOnce: (Boolean) -> Unit,
    onTimerSecondsChanged: (Long) -> Unit,
    onDismiss: () -> Unit,
    onPickKind: (InCallMediaKind) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Share in Call", style = MaterialTheme.typography.titleLarge)

            SelfDestructTimerPicker(
                isViewOnce = viewOnce,
                onViewOnceChanged = onToggleViewOnce,
                timerSeconds = timerSeconds,
                onTimerSecondsChanged = onTimerSecondsChanged,
                isFileItem = false,
                darkOverlayStyle = false
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ShareOptionTile(Icons.Filled.Image, "Image", Modifier.weight(1f)) {
                    onDismiss(); onPickKind(InCallMediaKind.IMAGE)
                }
                Spacer(Modifier.width(8.dp))
                ShareOptionTile(Icons.Filled.VideoFile, "Video", Modifier.weight(1f)) {
                    onDismiss(); onPickKind(InCallMediaKind.VIDEO)
                }
                Spacer(Modifier.width(8.dp))
                ShareOptionTile(Icons.Filled.Audiotrack, "Audio", Modifier.weight(1f)) {
                    onDismiss(); onPickKind(InCallMediaKind.AUDIO)
                }
                Spacer(Modifier.width(8.dp))
                ShareOptionTile(Icons.Filled.AttachFile, "File", Modifier.weight(1f)) {
                    onDismiss(); onPickKind(InCallMediaKind.FILE)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ShareOptionTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = OnlinePulseGreen, modifier = Modifier.size(26.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * Full-screen in-call popup overlay for received Image (pinch-to-zoom), Video, auto-playing Audio,
 * and One-Click Expiring Files. Supports View-Once countdown auto-close and FLAG_SECURE.
 */
@Composable
fun InCallPopupOverlay(
    media: InCallPopupMedia,
    isPrivacyShieldActive: Boolean,
    onSave: () -> Unit,
    onOpenOneClickFile: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity

    DisposableEffect(media.transferId, media.isViewOnce, isPrivacyShieldActive) {
        if (media.isViewOnce) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (media.isViewOnce && !isPrivacyShieldActive) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    val hasAutoTimer = media.isViewOnce &&
        media.viewOnceDurationSeconds >= SelfDestructTimerUtil.MIN_TIMER_SECONDS &&
        media.kind != InCallMediaKind.FILE
    var remainingSeconds by remember(media.transferId) {
        mutableLongStateOf(media.viewOnceDurationSeconds)
    }

    LaunchedEffect(media.transferId, hasAutoTimer) {
        if (hasAutoTimer) {
            var left = media.viewOnceDurationSeconds
            remainingSeconds = left
            while (left > 0L) {
                delay(1000L)
                left--
                remainingSeconds = left
            }
            onDismiss()
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 5f)
        offset = if (scale > 1f) offset + panChange else Offset.Zero
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .displayCutoutPadding()
            .navigationBarsPadding()
            .testTag("in_call_popup_overlay")
    ) {
        when (media.kind) {
            InCallMediaKind.IMAGE -> {
                val bitmap = remember(media.filePath) {
                    BitmapFactory.decodeFile(media.filePath)?.asImageBitmap()
                }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = media.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .transformable(transformState)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            }
                    )
                }
            }
            InCallMediaKind.VIDEO -> {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoURI(Uri.fromFile(File(media.filePath)))
                            val controller = MediaController(ctx)
                            controller.setAnchorView(this)
                            setMediaController(controller)
                            start()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                )
            }
            InCallMediaKind.AUDIO -> {
                var isPlaying by remember { mutableStateOf(true) }
                val player = remember(media.filePath) {
                    MediaPlayer().apply {
                        try {
                            setDataSource(media.filePath)
                            prepare()
                            start()
                        } catch (_: Exception) {
                        }
                    }
                }
                DisposableEffect(player) {
                    onDispose {
                        try { player.stop(); player.release() } catch (_: Exception) {}
                    }
                }
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(OnlinePulseGreen.copy(alpha = 0.2f))
                            .border(1.5.dp, OnlinePulseGreen, CircleShape)
                            .clickable {
                                if (player.isPlaying) {
                                    player.pause(); isPlaying = false
                                } else {
                                    player.start(); isPlaying = true
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = "Play/Pause audio",
                            tint = OnlinePulseGreen,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Text(media.fileName, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Shared by ${media.senderUsername}",
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            InCallMediaKind.FILE -> {
                // One-Click Expiring File Popup
                Surface(
                    color = Color(0xFF161D24),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp)
                        .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF59E0B).copy(alpha = 0.16f))
                                .border(1.5.dp, Color(0xFFF59E0B), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LooksOne,
                                contentDescription = "One-Click File",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Text(
                            text = media.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "One-Click File from @${media.senderUsername}.\nTap OK to open it now. Once opened, it will be marked \"This file is expired\" and automatically deleted.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = onOpenOneClickFile,
                            colors = ButtonDefaults.buttonColors(containerColor = OnlinePulseGreen),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_one_click_incall_file_button")
                        ) {
                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("OK — Open & Expire")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Dismiss & Delete Now", color = Color.White.copy(alpha = 0.7f))
                        }
                    }
                }
            }
        }

        // Top overlay header + live countdown progress bar
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            if (hasAutoTimer && media.viewOnceDurationSeconds > 0L) {
                val frac = (remainingSeconds.toFloat() / media.viewOnceDurationSeconds.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { frac },
                    color = Color(0xFFF59E0B),
                    trackColor = Color.White.copy(alpha = 0.18f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = media.senderUsername,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White
                    )
                    Text(
                        text = when {
                            hasAutoTimer -> "Auto-closes in ${SelfDestructTimerUtil.formatCountdownClock(remainingSeconds)}"
                            media.isViewOnce && media.kind == InCallMediaKind.FILE -> "One-Click File • Auto-deletes after opening"
                            media.isViewOnce -> "View Once • Auto-deletes on close"
                            else -> media.fileName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (media.isViewOnce) Color(0xFFF59E0B) else Color.White.copy(alpha = 0.75f)
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasAutoTimer) {
                        Surface(
                            color = Color(0xFFF59E0B).copy(alpha = 0.22f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.65f), RoundedCornerShape(50))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Filled.Timer, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(14.dp))
                                Text(
                                    text = SelfDestructTimerUtil.formatCountdownClock(remainingSeconds),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = MonoFontFamily,
                                    color = Color(0xFFFDE68A)
                                )
                            }
                        }
                    }
                    if (!media.isViewOnce && media.kind != InCallMediaKind.FILE) {
                        IconButton(onClick = onSave) {
                            Icon(Icons.Filled.Download, contentDescription = "Save to gallery", tint = Color.White)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close viewer", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun PendingFileOfferDialog(
    offer: PendingFileOffer,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = if (offer.isViewOnce) Icons.Filled.LooksOne else Icons.Filled.AttachFile,
                contentDescription = null,
                tint = if (offer.isViewOnce) Color(0xFFF59E0B) else OnlinePulseGreen
            )
        },
        title = { Text(if (offer.isViewOnce) "Incoming One-Click File" else "Incoming File") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "@${offer.senderUsername} wants to share ${offer.fileName} (${ChatMediaStorage.formatBytes(offer.totalBytes)}). Accept direct P2P transfer?"
                )
                if (offer.isViewOnce) {
                    Text(
                        text = "One-Click View-Once: after downloading and tapping OK to open, this file will expire and auto-delete.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFF59E0B)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onAccept) { Text("Accept") }
        },
        dismissButton = {
            TextButton(onClick = onDecline) { Text("Decline") }
        }
    )
}
