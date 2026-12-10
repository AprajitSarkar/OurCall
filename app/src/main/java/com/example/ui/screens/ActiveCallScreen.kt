package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.call.ActiveCallUiState
import com.example.call.AudioEndpoint
import com.example.call.AudioEndpointType
import com.example.call.CallPhase
import com.example.data.local.CallType
import com.example.ui.components.HairlineDivider
import com.example.ui.components.OurCallAvatar
import com.example.ui.components.springPressScale
import com.example.ui.theme.CallAcceptGreen
import com.example.ui.theme.CallBackdropBottom
import com.example.ui.theme.CallBackdropMid
import com.example.ui.theme.CallBackdropTop
import com.example.ui.theme.CallCrimsonDark
import com.example.ui.theme.CallHudGlass
import com.example.ui.theme.CallHudGlassBorder
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink
import kotlin.math.roundToInt

/**
 * Cinema-grade, 120Hz+ animated Active & Incoming Call screen featuring:
 * - Full-bleed WebRTC video with tap-to-toggle auto-hiding frosted glass HUD
 * - Draggable local PiP camera preview with spring corner-snap physics
 * - Multi-ring concentric voice-wave aura for audio & ringing states
 * - Signal-style E2EE Safety Number sheet & multi-device Bluetooth/USB/Speaker picker
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveCallScreen(
    callState: ActiveCallUiState,
    eglBase: EglBase,
    onAttachLocalSink: (VideoSink?) -> Unit,
    onAttachRemoteSink: (VideoSink?) -> Unit,
    onAcceptIncoming: () -> Unit,
    onDeclineIncoming: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleVideo: () -> Unit,
    onSwitchCamera: () -> Unit,
    onSelectAudioEndpoint: (Int) -> Unit,
    onMinimize: () -> Unit,
    onEndCall: () -> Unit
) {
    // Pressing Back collapses the call smoothly into the Dynamic Island capsule
    BackHandler(enabled = true) { onMinimize() }

    var showAudioSheet by remember { mutableStateOf(false) }
    var showSafetyDialog by remember { mutableStateOf(false) }
    var hudVisible by remember { mutableStateOf(true) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }

    val isVideoActive = callState.callType == CallType.VIDEO && callState.phase != CallPhase.INCOMING_RINGING
    val canAutoHideHud = isVideoActive &&
        callState.hasRemoteVideo &&
        callState.phase == CallPhase.CONNECTED &&
        !showAudioSheet &&
        !showSafetyDialog

    // Auto-hide frosted HUD after 5.5s of uninterrupted connected video
    LaunchedEffect(canAutoHideHud, hudVisible, hudInteractionTick) {
        if (!canAutoHideHud) {
            hudVisible = true
        } else if (hudVisible) {
            delay(5500L)
            hudVisible = false
        }
    }

    if (showSafetyDialog) {
        AlertDialog(
            onDismissRequest = { showSafetyDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(stringResource(R.string.safety_code_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.safety_code_desc, callState.peerUsername),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = callState.safetyCode.ifBlank { "Negotiating DTLS-SRTP keys…" },
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                    Text(
                        text = "Direct P2P WebRTC DTLS-SRTP • Pinned Identity Key • Zero Server Relay",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSafetyDialog = false }) {
                    Text("Verified")
                }
            }
        )
    }

    if (showAudioSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Audio Devices",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Switch between speaker, earpiece, wired headsets, and connected Bluetooth mics/earphones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                callState.audioRoute.availableEndpoints.forEachIndexed { idx, endpoint ->
                    val isSelected = endpoint.id == callState.audioRoute.activeEndpoint?.id
                    AudioEndpointRow(
                        endpoint = endpoint,
                        isSelected = isSelected,
                        onClick = {
                            onSelectAudioEndpoint(endpoint.id)
                            showAudioSheet = false
                            hudInteractionTick++
                        }
                    )
                    if (idx < callState.audioRoute.availableEndpoints.lastIndex) {
                        HairlineDivider(startIndent = 60.dp)
                    }
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(CallBackdropTop, CallBackdropMid, CallBackdropBottom)
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = canAutoHideHud
            ) {
                hudVisible = !hudVisible
                if (hudVisible) hudInteractionTick++
            }
    ) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }

        // 1. Remote full-bleed WebRTC video OR Atmospheric concentric-ring peer center
        if (isVideoActive && callState.hasRemoteVideo) {
            WebRtcSurfaceView(
                eglBase = eglBase,
                mirror = false,
                onSinkReady = onAttachRemoteSink,
                modifier = Modifier.fillMaxSize()
            )
            // Subtle top & bottom gradient vignettes for crisp HUD readability over bright video
            AnimatedVisibility(
                visible = hudVisible,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(240)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(170.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent)
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(200.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                                )
                            )
                    )
                }
            }
        } else {
            AtmosphericPeerCenter(
                username = callState.peerUsername,
                subtitle = when (callState.phase) {
                    CallPhase.INCOMING_RINGING ->
                        if (callState.callType == CallType.VIDEO) {
                            stringResource(R.string.incoming_video_call)
                        } else {
                            stringResource(R.string.incoming_audio_call)
                        }
                    CallPhase.OUTGOING_RINGING -> "Ringing securely…"
                    CallPhase.CONNECTING -> "Verifying DTLS-SRTP keys…"
                    CallPhase.CONNECTED -> formatCallDuration(callState.elapsedSeconds)
                    else -> ""
                },
                isPulsing = callState.phase == CallPhase.INCOMING_RINGING ||
                    callState.phase == CallPhase.OUTGOING_RINGING ||
                    callState.phase == CallPhase.CONNECTED
            )
        }

        // 2. Draggable Picture-in-Picture local camera preview with spring corner-snap
        if (isVideoActive && callState.isVideoEnabled) {
            DraggablePipPreview(
                containerWidthPx = containerWidthPx,
                containerHeightPx = containerHeightPx,
                eglBase = eglBase,
                isFrontCamera = callState.isFrontCamera,
                onAttachLocalSink = onAttachLocalSink
            )
        }

        // 3. Top Frosted Glass HUD Bar (cutout-safe with Minimize to Dynamic Island)
        AnimatedVisibility(
            visible = hudVisible || !canAutoHideHud,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 2 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Top-start Minimize to Dynamic Island button
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(48.dp)
                        .springPressScale(pressedScale = 0.88f, onClick = onMinimize)
                        .clip(CircleShape)
                        .background(CallHudGlass)
                        .border(1.dp, CallHudGlassBorder, CircleShape)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Minimize to Dynamic Island"
                        }
                        .testTag("minimize_call_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                if (isVideoActive && callState.hasRemoteVideo) {
                    Surface(
                        color = CallHudGlass,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.border(1.dp, CallHudGlassBorder, RoundedCornerShape(50))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = callState.peerUsername,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            Text(
                                text = if (callState.phase == CallPhase.CONNECTED) {
                                    formatCallDuration(callState.elapsedSeconds)
                                } else {
                                    "Connecting…"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = MonoFontFamily,
                                color = OnlinePulseGreen
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = CallHudGlass,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .border(1.dp, CallHudGlassBorder, RoundedCornerShape(50))
                            .springPressScale(pressedScale = 0.95f) {
                                hudInteractionTick++
                                showSafetyDialog = true
                            }
                            .testTag("safety_code_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = "End-to-end encrypted",
                                tint = OnlinePulseGreen,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "E2EE • Safety Code",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }

                    if (isVideoActive) {
                        Surface(
                            color = CallHudGlass,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.border(1.dp, CallHudGlassBorder, RoundedCornerShape(50))
                        ) {
                            Text(
                                text = callState.telemetry.captureLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
                }
            }
        }

        // 4. Bottom Action Dock (Incoming Accept/Decline OR Frosted Active Call Dock)
        if (callState.phase == CallPhase.INCOMING_RINGING) {
            IncomingCallDock(
                isVideo = callState.callType == CallType.VIDEO,
                onDecline = onDeclineIncoming,
                onAccept = onAcceptIncoming,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 44.dp, vertical = 42.dp)
            )
        } else {
            AnimatedVisibility(
                visible = hudVisible || !canAutoHideHud,
                enter = fadeIn(tween(220)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 2 },
                exit = fadeOut(tween(200)) + slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 22.dp)
            ) {
                Surface(
                    color = CallHudGlass,
                    shape = RoundedCornerShape(34.dp),
                    modifier = Modifier.border(1.dp, CallHudGlassBorder, RoundedCornerShape(34.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (callState.callType == CallType.VIDEO) {
                            CallControlButton(
                                icon = Icons.Filled.Cameraswitch,
                                contentDescription = stringResource(R.string.action_switch_camera),
                                active = false,
                                testTag = "switch_camera_button",
                                onClick = {
                                    hudInteractionTick++
                                    onSwitchCamera()
                                }
                            )
                            CallControlButton(
                                icon = if (callState.isVideoEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                                contentDescription = "Toggle camera",
                                active = !callState.isVideoEnabled,
                                testTag = "toggle_video_button",
                                onClick = {
                                    hudInteractionTick++
                                    onToggleVideo()
                                }
                            )
                        }

                        CallControlButton(
                            icon = if (callState.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                            contentDescription = if (callState.isMuted) {
                                stringResource(R.string.action_unmute)
                            } else {
                                stringResource(R.string.action_mute)
                            },
                            active = callState.isMuted,
                            testTag = "mute_button",
                            onClick = {
                                hudInteractionTick++
                                onToggleMute()
                            }
                        )

                        val activeAudioIcon = when (callState.audioRoute.activeEndpoint?.type) {
                            AudioEndpointType.BLUETOOTH -> Icons.Filled.BluetoothAudio
                            AudioEndpointType.WIRED_HEADSET -> Icons.Filled.Headset
                            AudioEndpointType.USB_HEADSET -> Icons.Filled.Usb
                            AudioEndpointType.SPEAKER -> Icons.Filled.VolumeUp
                            else -> Icons.Filled.PhoneInTalk
                        }
                        CallControlButton(
                            icon = activeAudioIcon,
                            contentDescription = stringResource(R.string.action_audio_devices),
                            active = callState.audioRoute.isSpeakerOn ||
                                callState.audioRoute.activeEndpoint?.type == AudioEndpointType.BLUETOOTH,
                            testTag = "audio_route_button",
                            onClick = {
                                hudInteractionTick++
                                showAudioSheet = true
                            }
                        )

                        val endCallDesc = stringResource(R.string.action_end_call)
                        Box(
                            modifier = Modifier
                                .size(58.dp)
                                .springPressScale(pressedScale = 0.88f, onClick = onEndCall)
                                .clip(CircleShape)
                                .background(CallCrimsonDark)
                                .semantics {
                                    role = Role.Button
                                    contentDescription = endCallDesc
                                }
                                .testTag("end_call_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CallEnd,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DraggablePipPreview(
    containerWidthPx: Float,
    containerHeightPx: Float,
    eglBase: EglBase,
    isFrontCamera: Boolean,
    onAttachLocalSink: (VideoSink?) -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val pipWidthDp = 112.dp
    val pipHeightDp = 160.dp
    val pipWidthPx = with(density) { pipWidthDp.toPx() }
    val pipHeightPx = with(density) { pipHeightDp.toPx() }
    val horizontalMarginPx = with(density) { 16.dp.toPx() }
    val topMarginPx = with(density) { 112.dp.toPx() }
    val bottomMarginPx = with(density) { 132.dp.toPx() }

    val minX = horizontalMarginPx
    val maxX = (containerWidthPx - pipWidthPx - horizontalMarginPx).coerceAtLeast(minX)
    val minY = topMarginPx
    val maxY = (containerHeightPx - pipHeightPx - bottomMarginPx).coerceAtLeast(minY)

    val offsetX = remember { Animatable(maxX) }
    val offsetY = remember { Animatable(minY) }
    var initialized by remember { mutableStateOf(false) }

    // Ensure PiP starts cleanly in Top-End and stays within bounds on orientation/foldable resize
    LaunchedEffect(maxX, maxY) {
        if (!initialized) {
            offsetX.snapTo(maxX)
            offsetY.snapTo(minY)
            initialized = true
        } else {
            val clampedX = offsetX.value.coerceIn(minX, maxX)
            val clampedY = offsetY.value.coerceIn(minY, maxY)
            offsetX.snapTo(clampedX)
            offsetY.snapTo(clampedY)
        }
    }

    val snapSpec = remember {
        spring<Float>(dampingRatio = 0.78f, stiffness = 360f)
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 14.dp,
        modifier = Modifier
            .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
            .size(width = pipWidthDp, height = pipHeightDp)
            .border(1.2.dp, Color.White.copy(alpha = 0.30f), RoundedCornerShape(20.dp))
            .pointerInput(minX, maxX, minY, maxY) {
                detectDragGestures(
                    onDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            offsetX.snapTo((offsetX.value + dragAmount.x).coerceIn(minX, maxX))
                            offsetY.snapTo((offsetY.value + dragAmount.y).coerceIn(minY, maxY))
                        }
                    },
                    onDragEnd = {
                        val targetX = if (offsetX.value < (minX + maxX) / 2f) minX else maxX
                        val targetY = if (offsetY.value < (minY + maxY) / 2f) minY else maxY
                        scope.launch { offsetX.animateTo(targetX, snapSpec) }
                        scope.launch { offsetY.animateTo(targetY, snapSpec) }
                    },
                    onDragCancel = {
                        val targetX = if (offsetX.value < (minX + maxX) / 2f) minX else maxX
                        val targetY = if (offsetY.value < (minY + maxY) / 2f) minY else maxY
                        scope.launch { offsetX.animateTo(targetX, snapSpec) }
                        scope.launch { offsetY.animateTo(targetY, snapSpec) }
                    }
                )
            }
            .testTag("local_pip_preview")
    ) {
        WebRtcSurfaceView(
            eglBase = eglBase,
            mirror = isFrontCamera,
            isOverlay = true,
            onSinkReady = onAttachLocalSink,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun IncomingCallDock(
    isVideo: Boolean,
    onDecline: () -> Unit,
    onAccept: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "incoming_accept_pulse")
    val ringScale by infinite.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "accept_ring_scale"
    )
    val ringAlpha by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "accept_ring_alpha"
    )

    val declineLabel = stringResource(R.string.action_decline)
    val acceptLabel = stringResource(R.string.action_accept)

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(70.dp)
                    .springPressScale(pressedScale = 0.88f, onClick = onDecline)
                    .clip(CircleShape)
                    .background(CallCrimsonDark)
                    .semantics {
                        role = Role.Button
                        contentDescription = declineLabel
                    }
                    .testTag("decline_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.CallEnd,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = declineLabel,
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelLarge
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .graphicsLayer {
                            scaleX = ringScale
                            scaleY = ringScale
                            alpha = ringAlpha
                        }
                        .clip(CircleShape)
                        .background(CallAcceptGreen)
                )
                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .springPressScale(pressedScale = 0.88f, onClick = onAccept)
                        .clip(CircleShape)
                        .background(CallAcceptGreen)
                        .semantics {
                            role = Role.Button
                            contentDescription = acceptLabel
                        }
                        .testTag("accept_call_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isVideo) Icons.Filled.Videocam else Icons.Filled.Call,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = acceptLabel,
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun AtmosphericPeerCenter(
    username: String,
    subtitle: String,
    isPulsing: Boolean
) {
    val infinite = rememberInfiniteTransition(label = "call_aura")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "aura_phase"
    )

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier.size(210.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isPulsing) {
                    // 3 staggered GPU-accelerated concentric wave rings
                    listOf(0f, 0.33f, 0.66f).forEach { offset ->
                        val progress = (phase + offset) % 1f
                        val scale = 1.0f + progress * 0.82f
                        val alpha = (1f - progress) * 0.34f
                        Box(
                            modifier = Modifier
                                .size(118.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    this.alpha = alpha
                                }
                                .clip(CircleShape)
                                .border(1.5.dp, OnlinePulseGreen, CircleShape)
                                .background(OnlinePulseGreen.copy(alpha = 0.14f))
                        )
                    }
                }
                OurCallAvatar(
                    username = username,
                    isOnline = false,
                    size = 114.dp,
                    modifier = Modifier.border(2.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                )
            }

            Text(
                text = username,
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = MonoFontFamily,
                color = OnlinePulseGreen
            )
        }
    }
}

@Composable
private fun CallControlButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val bg = if (active) Color.White else Color.White.copy(alpha = 0.14f)
    val tint = if (active) Color(0xFF0A0E12) else Color.White
    Box(
        modifier = Modifier
            .size(54.dp)
            .springPressScale(pressedScale = 0.88f, onClick = onClick)
            .clip(CircleShape)
            .background(bg)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun AudioEndpointRow(
    endpoint: AudioEndpoint,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val icon = when (endpoint.type) {
        AudioEndpointType.BLUETOOTH -> Icons.Filled.BluetoothAudio
        AudioEndpointType.WIRED_HEADSET -> Icons.Filled.Headset
        AudioEndpointType.USB_HEADSET -> Icons.Filled.Usb
        AudioEndpointType.SPEAKER -> Icons.Filled.VolumeUp
        AudioEndpointType.EARPIECE -> Icons.Filled.PhoneInTalk
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                else Color.Transparent
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = endpoint.label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (endpoint.isInputCapable) "Output & Microphone" else "Audio Output",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = "Active device",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun WebRtcSurfaceView(
    eglBase: EglBase,
    mirror: Boolean,
    isOverlay: Boolean = false,
    onSinkReady: (VideoSink?) -> Unit,
    modifier: Modifier = Modifier
) {
    var rendererRef by remember { mutableStateOf<SurfaceViewRenderer?>(null) }

    DisposableEffect(eglBase) {
        onDispose {
            onSinkReady(null)
            try {
                rendererRef?.release()
            } catch (_: Exception) {
            }
            rendererRef = null
        }
    }

    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglBase.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setEnableHardwareScaler(true)
                setMirror(mirror)
                if (isOverlay) {
                    setZOrderMediaOverlay(true)
                }
                rendererRef = this
                onSinkReady(this)
            }
        },
        update = { view ->
            view.setMirror(mirror)
        },
        modifier = modifier
    )
}

private fun formatCallDuration(totalSeconds: Long): String {
    val hrs = totalSeconds / 3600
    val mins = (totalSeconds % 3600) / 60
    val secs = totalSeconds % 60
    return if (hrs > 0) {
        String.format("%02d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%02d:%02d", mins, secs)
    }
}
