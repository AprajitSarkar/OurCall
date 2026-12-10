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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.example.ui.theme.CallCrimsonDark
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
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
 * Clean 3-section collapsible bottom sheet opened from the single top-right 3-dot menu:
 * 1. Video & Screen Quality (Resolution + FPS FlowRow chips)
 * 2. Camera, Privacy & PiP (Remote Flip, Remote Power, Privacy Shield, System PiP)
 * 3. Peer Details Telemetry (Ping RTT, Network, Battery %, PiP vs In-Call)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InCallMoreOptionsSheet(
    callState: ActiveCallUiState,
    onDismiss: () -> Unit,
    onUpdateQuality: (ResolutionOption, FpsOption) -> Unit,
    onRemoteFlipCamera: () -> Unit,
    onRemoteToggleCameraPower: () -> Unit,
    onTogglePrivacyShield: () -> Unit,
    onEnterPipMode: () -> Unit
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
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Call Controls & Telemetry",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Section 1: Video & Screen Quality
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (callState.isLocalScreenSharing) "Screen Share Quality" else "Live Video Quality",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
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

            HairlineDivider()

            // Section 2: Camera, Privacy & PiP
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Camera, Privacy & PiP",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onRemoteFlipCamera()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Cameraswitch, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Flip Peer Cam", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            onRemoteToggleCameraPower()
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Peer Cam On/Off", maxLines = 1)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                Button(
                    onClick = {
                        onDismiss()
                        onEnterPipMode()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Enter System Picture-in-Picture")
                }
            }

            HairlineDivider()

            // Section 3: Peer Details Telemetry
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${callState.peerUsername} Telemetry",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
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
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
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
 * In-Call 4-Option Share sheet: Image, Video, Audio, File + View-Once toggle for media.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InCallShareSheet(
    viewOnce: Boolean,
    onToggleViewOnce: (Boolean) -> Unit,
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
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Share in Call", style = MaterialTheme.typography.titleLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = OnlinePulseGreen)
                    Text("View Once (auto-delete after closing)", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = viewOnce, onCheckedChange = onToggleViewOnce)
            }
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
 * Full-screen in-call popup overlay for received Image (pinch-to-zoom), Video, or auto-playing Audio.
 * Enforces FLAG_SECURE and hides Save when View-Once is active.
 */
@Composable
fun InCallPopupOverlay(
    media: InCallPopupMedia,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity

    DisposableEffect(media.transferId, media.isViewOnce) {
        if (media.isViewOnce) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            // Privacy shield setting in MainActivity manages persistent FLAG_SECURE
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
            InCallMediaKind.FILE -> {}
        }

        // Top overlay header
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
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
                    text = if (media.isViewOnce) "View Once • Auto-deletes on close" else media.fileName,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (media.isViewOnce) Color(0xFFF59E0B) else Color.White.copy(alpha = 0.75f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!media.isViewOnce) {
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

@Composable
fun PendingFileOfferDialog(
    offer: PendingFileOffer,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = { Icon(Icons.Filled.AttachFile, contentDescription = null, tint = OnlinePulseGreen) },
        title = { Text("Incoming File") },
        text = {
            Text(
                "@${offer.senderUsername} wants to share ${offer.fileName} (${ChatMediaStorage.formatBytes(offer.totalBytes)}). Accept direct P2P transfer?"
            )
        },
        confirmButton = {
            Button(onClick = onAccept) { Text("Accept") }
        },
        dismissButton = {
            TextButton(onClick = onDecline) { Text("Decline") }
        }
    )
}
