package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.call.ActiveCallUiState
import com.example.call.CallNotificationManager
import com.example.call.CallPhase
import com.example.data.local.CallType
import com.example.ui.PulseCallViewModel
import com.example.ui.components.DynamicIslandCallOverlay
import com.example.ui.components.DynamicIslandMode
import com.example.ui.components.HighRefreshRateHelper
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.PulseCallTheme
import kotlinx.coroutines.launch

const val ROUTE_SPLASH = "splash"
const val ROUTE_ONBOARDING = "onboarding"
const val ROUTE_HOME = "home"
const val ROUTE_SETTINGS = "settings"

class MainActivity : ComponentActivity() {
    private var maxRefreshRateHz by mutableFloatStateOf(60f)
    private var expandCallIntentSignal by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureUniversalCutoutRendering()
        maxRefreshRateHz = HighRefreshRateHelper.enableMaxRefreshRate(this)
        if (intent?.getBooleanExtra(CallNotificationManager.EXTRA_OPEN_CALL, false) == true) {
            expandCallIntentSignal++
        }

        val app = application as PulseCallApp
        setContent {
            val vm: PulseCallViewModel = viewModel(factory = PulseCallViewModel.factory(app))
            val settings by vm.settings.collectAsStateWithLifecycle()
            val activeCall by vm.activeCall.collectAsStateWithLifecycle()

            // Dynamically enable FLAG_SECURE during calls to block screenshots / screen recording
            LaunchedEffect(settings.secureScreenEnabled, activeCall.phase) {
                val shouldBlockCapture = settings.secureScreenEnabled && activeCall.phase != CallPhase.IDLE
                if (shouldBlockCapture) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            PulseCallTheme(themeMode = settings.themeMode) {
                OurCallRoot(
                    viewModel = vm,
                    maxRefreshRateHz = maxRefreshRateHz,
                    expandCallIntentSignal = expandCallIntentSignal
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(CallNotificationManager.EXTRA_OPEN_CALL, false)) {
            expandCallIntentSignal++
        }
    }

    override fun onResume() {
        super.onResume()
        maxRefreshRateHz = HighRefreshRateHelper.enableMaxRefreshRate(this)
    }

    private fun configureUniversalCutoutRendering() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}

@Composable
private fun OurCallRoot(
    viewModel: PulseCallViewModel,
    maxRefreshRateHz: Float,
    expandCallIntentSignal: Int
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val friends by viewModel.friends.collectAsStateWithLifecycle()
    val callHistory by viewModel.callHistory.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val discoveredPeers by viewModel.discoveredPeers.collectAsStateWithLifecycle()
    val incomingRequests by viewModel.incomingFriendRequests.collectAsStateWithLifecycle()
    val isLocalActive by viewModel.isLocalDiscoveryActive.collectAsStateWithLifecycle()
    val activeCall by viewModel.activeCall.collectAsStateWithLifecycle()
    val inviteState by viewModel.inviteUiState.collectAsStateWithLifecycle()

    // Dynamic Island vs Full-Screen call presentation state
    var isCallInDynamicIsland by remember { mutableStateOf(false) }
    var isIslandExpandedControls by remember { mutableStateOf(false) }
    var previousPhase by remember { mutableStateOf(CallPhase.IDLE) }

    LaunchedEffect(activeCall.phase) {
        when (activeCall.phase) {
            CallPhase.IDLE,
            CallPhase.ENDED -> {
                isCallInDynamicIsland = false
                isIslandExpandedControls = false
            }
            CallPhase.INCOMING_RINGING -> {
                if (previousPhase == CallPhase.IDLE) {
                    // Morph smoothly from camera cutout into interactive Dynamic Island when app is open
                    isCallInDynamicIsland = true
                    isIslandExpandedControls = false
                }
            }
            CallPhase.OUTGOING_RINGING,
            CallPhase.CONNECTING -> {
                if (previousPhase == CallPhase.IDLE || previousPhase == CallPhase.INCOMING_RINGING) {
                    isCallInDynamicIsland = false
                    isIslandExpandedControls = false
                }
            }
            CallPhase.CONNECTED -> Unit
        }
        previousPhase = activeCall.phase
    }

    // Returning from OS Live Call Chip / notification expands directly into full screen
    LaunchedEffect(expandCallIntentSignal) {
        if (expandCallIntentSignal > 0 && activeCall.phase != CallPhase.IDLE) {
            isCallInDynamicIsland = false
            isIslandExpandedControls = false
        }
    }

    // Pending action that requires runtime permissions (Camera/Mic/Bluetooth/Notifications)
    var pendingCallAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val callPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            pendingCallAction?.invoke()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Microphone permission is needed to place encrypted calls.")
            }
        }
        pendingCallAction = null
    }

    fun runWithCallPermissions(needsCamera: Boolean, action: () -> Unit) {
        val required = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (needsCamera) required.add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            required.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            required.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = required.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            action()
        } else {
            pendingCallAction = action
            callPermissionsLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Preserve last visible call snapshot for smooth exit animation without empty flicker
    var lastVisibleCallState by remember { mutableStateOf<ActiveCallUiState?>(null) }
    val isCallPresentable = activeCall.phase != CallPhase.IDLE &&
        !(activeCall.isServerlessQrSession &&
            (activeCall.phase == CallPhase.OUTGOING_RINGING ||
                (activeCall.phase == CallPhase.CONNECTING && activeCall.generatedAnswerCode != null)))

    if (isCallPresentable) {
        lastVisibleCallState = activeCall
    }

    val shouldShowFullCallScreen = isCallPresentable && !isCallInDynamicIsland
    val shouldShowDynamicIsland = isCallPresentable && isCallInDynamicIsland

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = ROUTE_SPLASH,
            enterTransition = {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> fullWidth / 4 },
                    animationSpec = tween(280, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(240))
            },
            exitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> -fullWidth / 8 },
                    animationSpec = tween(260, easing = FastOutSlowInEasing)
                ) + fadeOut(animationSpec = tween(200))
            },
            popEnterTransition = {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> -fullWidth / 8 },
                    animationSpec = tween(260, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(220))
            },
            popExitTransition = {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth / 4 },
                    animationSpec = tween(280, easing = FastOutSlowInEasing)
                ) + fadeOut(animationSpec = tween(200))
            }
        ) {
            composable(
                route = ROUTE_SPLASH,
                enterTransition = { fadeIn(tween(150)) },
                exitTransition = { fadeOut(tween(240)) }
            ) {
                SplashScreen(
                    onSplashFinished = {
                        val dest = if (profile != null) ROUTE_HOME else ROUTE_ONBOARDING
                        navController.navigate(dest) {
                            popUpTo(ROUTE_SPLASH) { inclusive = true }
                        }
                    }
                )
            }

            composable(
                route = ROUTE_ONBOARDING,
                enterTransition = { fadeIn(tween(280)) },
                exitTransition = { fadeOut(tween(220)) }
            ) {
                OnboardingScreen(
                    isValidUsername = viewModel::isValidUsername,
                    onContinue = { username ->
                        viewModel.saveUsername(username) {
                            navController.navigate(ROUTE_HOME) {
                                popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                            }
                        }
                    }
                )
            }

            composable(ROUTE_HOME) {
                HomeScreen(
                    profile = profile,
                    friends = friends,
                    callHistory = callHistory,
                    discoveredPeers = discoveredPeers,
                    incomingFriendRequests = incomingRequests,
                    isLocalDiscoveryActive = isLocalActive,
                    settings = settings,
                    inviteState = inviteState,
                    snackbarHostState = snackbarHostState,
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onVoiceCall = { friend ->
                        runWithCallPermissions(needsCamera = false) {
                            viewModel.startDirectCall(friend, CallType.AUDIO)
                        }
                    },
                    onVideoCall = { friend ->
                        runWithCallPermissions(needsCamera = true) {
                            viewModel.startDirectCall(friend, CallType.VIDEO)
                        }
                    },
                    onSendFriendRequest = viewModel::sendFriendRequest,
                    onAcceptFriendRequest = viewModel::acceptFriendRequest,
                    onRejectFriendRequest = viewModel::rejectFriendRequest,
                    onRemoveFriend = viewModel::removeFriend,
                    onGenerateInvite = { callType ->
                        runWithCallPermissions(needsCamera = callType == CallType.VIDEO) {
                            viewModel.generateServerlessOffer(callType)
                        }
                    },
                    onSubmitInviteCode = viewModel::processScannedOrPastedCode,
                    onAcceptScannedOffer = {
                        val needsCam = inviteState.pendingScannedOffer?.callType == CallType.VIDEO
                        runWithCallPermissions(needsCamera = needsCam) {
                            viewModel.acceptPendingInviteOffer()
                        }
                    },
                    onDismissScannedOffer = viewModel::dismissPendingInviteOffer,
                    onResetInvite = viewModel::resetInviteSession,
                    onShowMessage = { msg ->
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    }
                )
            }

            composable(ROUTE_SETTINGS) {
                SettingsScreen(
                    profile = profile,
                    friendsCount = friends.size,
                    callsCount = callHistory.size,
                    maxRefreshRateHz = maxRefreshRateHz,
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onPublicDiscoverableChanged = viewModel::setPublicDiscoverable,
                    onSecureScreenChanged = viewModel::setSecureScreenEnabled,
                    onNoiseSuppressionChanged = viewModel::setNoiseSuppressionEnabled,
                    onVideoQualityChanged = viewModel::setVideoQualityPreset,
                    onThemeModeChanged = viewModel::setThemeMode,
                    onTriggerRecoveryScan = viewModel::triggerRecoveryScan
                )
            }
        }

        // Full-screen Active / Incoming Call Overlay with smooth GPU fade + scale transitions
        AnimatedVisibility(
            visible = shouldShowFullCallScreen,
            enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                scaleIn(initialScale = 0.94f, animationSpec = tween(260, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(200, easing = FastOutSlowInEasing)) +
                scaleOut(targetScale = 0.94f, animationSpec = tween(220, easing = FastOutSlowInEasing))
        ) {
            val renderedCall = if (isCallPresentable) activeCall else (lastVisibleCallState ?: activeCall)
            ActiveCallScreen(
                callState = renderedCall,
                eglBase = viewModel.callCoordinator.eglBase,
                onAttachLocalSink = viewModel.callCoordinator::attachLocalVideoSink,
                onAttachRemoteSink = viewModel.callCoordinator::attachRemoteVideoSink,
                onAcceptIncoming = {
                    runWithCallPermissions(needsCamera = renderedCall.callType == CallType.VIDEO) {
                        viewModel.callCoordinator.acceptIncomingLanCall()
                    }
                },
                onDeclineIncoming = viewModel.callCoordinator::declineIncomingCall,
                onToggleMute = viewModel.callCoordinator::toggleMute,
                onToggleVideo = viewModel.callCoordinator::toggleVideo,
                onSwitchCamera = viewModel.callCoordinator::switchCamera,
                onSelectAudioEndpoint = viewModel.callCoordinator::selectAudioEndpoint,
                onMinimize = {
                    isCallInDynamicIsland = true
                    isIslandExpandedControls = false
                },
                onEndCall = viewModel.callCoordinator::endActiveCall
            )
        }

        // Universal Cutout-Aware Dynamic Island Overlay (morphs out of camera punch-hole / notch)
        AnimatedVisibility(
            visible = shouldShowDynamicIsland,
            enter = fadeIn(tween(180)) + scaleIn(
                initialScale = 0.72f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f)
            ),
            exit = fadeOut(tween(150)) + scaleOut(
                targetScale = 0.72f,
                transformOrigin = TransformOrigin(0.5f, 0f),
                animationSpec = tween(160)
            ),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val renderedCall = if (isCallPresentable) activeCall else (lastVisibleCallState ?: activeCall)
            val islandMode = when {
                renderedCall.phase == CallPhase.INCOMING_RINGING -> DynamicIslandMode.INCOMING
                isIslandExpandedControls -> DynamicIslandMode.ONGOING_EXPANDED
                else -> DynamicIslandMode.ONGOING_COMPACT
            }
            DynamicIslandCallOverlay(
                callState = renderedCall,
                mode = islandMode,
                onToggleCompactExpanded = { isIslandExpandedControls = !isIslandExpandedControls },
                onExpandFullScreen = {
                    isCallInDynamicIsland = false
                    isIslandExpandedControls = false
                },
                onAcceptIncoming = {
                    runWithCallPermissions(needsCamera = renderedCall.callType == CallType.VIDEO) {
                        viewModel.callCoordinator.acceptIncomingLanCall()
                    }
                },
                onDeclineIncoming = viewModel.callCoordinator::declineIncomingCall,
                onToggleMute = viewModel.callCoordinator::toggleMute,
                onToggleSpeaker = viewModel.callCoordinator::toggleSpeaker,
                onEndCall = viewModel.callCoordinator::endActiveCall
            )
        }
    }
}
