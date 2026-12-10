package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.LooksOne
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.chat.ChatMediaStorage
import com.example.data.local.CallType
import com.example.data.local.ChatDeliveryStatus
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatMessageType
import com.example.data.local.FriendEntity
import com.example.ui.components.CustomAppStatusRow
import com.example.ui.components.OurCallAvatar
import com.example.ui.theme.CallCrimsonDark
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class PendingMediaDraft(
    val file: File,
    val type: ChatMessageType,
    val mime: String,
    val displayName: String,
    val sizeBytes: Long
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    friend: FriendEntity,
    isOnline: Boolean,
    isPeerTyping: Boolean,
    messages: List<ChatMessageEntity>,
    sharedMedia: List<ChatMessageEntity>,
    transferProgress: Map<String, Float>,
    onBack: () -> Unit,
    onVoiceCall: () -> Unit,
    onVideoCall: () -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onSendText: (String) -> Unit,
    onSendMedia: (File, ChatMessageType, String, String, Boolean, Long) -> Unit,
    onCancelTransfer: (String) -> Unit,
    onConsumeViewOnce: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val timeFmt = remember { SimpleDateFormat("h:mm a", Locale.getDefault()) }

    var draftText by remember { mutableStateOf("") }
    var showAttachSheet by remember { mutableStateOf(false) }
    var pendingDraft by remember { mutableStateOf<PendingMediaDraft?>(null) }
    var draftCaption by remember { mutableStateOf("") }
    var draftViewOnce by remember { mutableStateOf(false) }
    var viewingMessage by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var showSharedProfileSheet by remember { mutableStateOf(false) }

    // Voice note recording state
    var isRecordingVoice by remember { mutableStateOf(false) }
    var recordingSeconds by remember { mutableLongStateOf(0L) }
    var mediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var activeVoiceFile by remember { mutableStateOf<File?>(null) }

    // Inline audio playback state
    var playingMessageId by remember { mutableStateOf<String?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    fun stopAudioPlayback() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        playingMessageId = null
    }

    fun toggleAudioPlayback(msg: ChatMessageEntity) {
        val path = msg.mediaPath ?: return
        if (playingMessageId == msg.messageId) {
            stopAudioPlayback()
            return
        }
        stopAudioPlayback()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(path)
                prepare()
                start()
                setOnCompletionListener {
                    stopAudioPlayback()
                }
            }
            mediaPlayer = mp
            playingMessageId = msg.messageId
        } catch (_: Exception) {
            onShowMessage("Unable to play audio clip")
        }
    }

    fun startVoiceRecording() {
        try {
            val file = ChatMediaStorage.createVoiceNoteFile(context)
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(96_000)
                setAudioSamplingRate(44_100)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            mediaRecorder = recorder
            activeVoiceFile = file
            recordingSeconds = 0L
            isRecordingVoice = true
        } catch (_: Exception) {
            onShowMessage("Unable to start voice recorder")
        }
    }

    fun finishVoiceRecording(send: Boolean) {
        val file = activeVoiceFile
        val secs = recordingSeconds.coerceAtLeast(1L)
        try {
            mediaRecorder?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaRecorder?.release()
        } catch (_: Exception) {
        }
        mediaRecorder = null
        isRecordingVoice = false
        activeVoiceFile = null
        if (send && file != null && file.exists() && file.length() > 0) {
            onSendMedia(file, ChatMessageType.VOICE_NOTE, "audio/mp4", "", false, secs)
        } else if (file != null) {
            file.delete()
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceRecording() else onShowMessage("Microphone permission needed for voice notes")
    }

    // Zero-permission Android Photo Picker (Images & Videos -> opens Pre-Send Confirmation Sheet!)
    val visualPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val isVideo = mime.startsWith("video/")
            val copied = ChatMediaStorage.copyUriToPrivateFile(context, uri, if (isVideo) "mp4" else "jpg")
            if (copied != null) {
                draftCaption = ""
                draftViewOnce = false
                pendingDraft = PendingMediaDraft(
                    file = copied.first,
                    type = if (isVideo) ChatMessageType.VIDEO else ChatMessageType.IMAGE,
                    mime = mime,
                    displayName = copied.second,
                    sizeBytes = copied.third
                )
            }
        }
    }

    // Zero-permission SAF picker for Audio or generic Files
    val audioDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: "audio/mpeg"
            val copied = ChatMediaStorage.copyUriToPrivateFile(context, uri, "mp3")
            if (copied != null) {
                onSendMedia(copied.first, ChatMessageType.AUDIO, mime, "", false, 0L)
            }
        }
    }

    val fileDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            val copied = ChatMediaStorage.copyUriToPrivateFile(context, uri, "bin")
            if (copied != null) {
                onSendMedia(copied.first, ChatMessageType.FILE, mime, "", false, 0L)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            onTypingChanged(false)
            stopAudioPlayback()
            if (isRecordingVoice) finishVoiceRecording(send = false)
        }
    }

    LaunchedEffect(isRecordingVoice) {
        while (isRecordingVoice) {
            delay(1000L)
            recordingSeconds++
        }
    }

    LaunchedEffect(messages.size, isPeerTyping) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    BackHandler {
        when {
            viewingMessage != null -> {
                val m = viewingMessage!!
                viewingMessage = null
                if (m.isViewOnce && !m.isOutgoing) onConsumeViewOnce(m.messageId)
            }
            pendingDraft != null -> {
                pendingDraft?.file?.delete()
                pendingDraft = null
            }
            else -> onBack()
        }
    }

    // Peer Profile & Shared Media 3-Column Grid Bottom Sheet
    if (showSharedProfileSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSharedProfileSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    OurCallAvatar(username = friend.username, isOnline = isOnline, size = 56.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(friend.username, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = if (isOnline) "Online • Direct E2EE" else "Offline • Private Local Chat",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "SHARED MEDIA (${sharedMedia.size})",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (sharedMedia.isEmpty()) {
                    Text(
                        text = "No shared media saved yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                    ) {
                        items(sharedMedia, key = { it.messageId }) { item ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clickable {
                                        showSharedProfileSheet = false
                                        viewingMessage = item
                                    }
                            ) {
                                if (item.messageType == ChatMessageType.IMAGE.name && !item.mediaPath.isNullOrBlank()) {
                                    val bmp = remember(item.mediaPath) {
                                        runCatching {
                                            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                            BitmapFactory.decodeFile(item.mediaPath, opts)?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                    if (bmp != null) {
                                        Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = when (item.messageType) {
                                                    ChatMessageType.VIDEO.name -> Icons.Filled.Videocam
                                                    ChatMessageType.VOICE_NOTE.name, ChatMessageType.AUDIO.name -> Icons.Filled.AudioFile
                                                    else -> Icons.Filled.InsertDriveFile
                                                },
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = item.fileName?.take(10) ?: item.messageType,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Attachment Picker Bottom Sheet
    if (showAttachSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                AttachOption(Icons.Filled.Image, "Photo") {
                    showAttachSheet = false
                    visualPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                AttachOption(Icons.Filled.Videocam, "Video") {
                    showAttachSheet = false
                    visualPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                }
                AttachOption(Icons.Filled.AudioFile, "Audio") {
                    showAttachSheet = false
                    audioDocLauncher.launch(arrayOf("audio/*"))
                }
                AttachOption(Icons.Filled.InsertDriveFile, "File") {
                    showAttachSheet = false
                    fileDocLauncher.launch(arrayOf("*/*"))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color(0xFF090E11),
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                Column(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
                    CustomAppStatusRow()
                    TopAppBar(
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        navigationIcon = {
                            IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back_button")) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
                        title = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showSharedProfileSheet = true },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OurCallAvatar(username = friend.username, isOnline = isOnline, size = 38.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = friend.username,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            isPeerTyping -> "typing…"
                                            isOnline -> "Online"
                                            else -> "Last seen ${timeFmt.format(Date(friend.lastSeenAt))}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isPeerTyping || isOnline) OnlinePulseGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        },
                        actions = {
                            IconButton(onClick = onVideoCall) {
                                Icon(Icons.Filled.Videocam, contentDescription = "Video call", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = onVoiceCall) {
                                Icon(Icons.Filled.Call, contentDescription = "Voice call", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    )
                }
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .imePadding()
                ) {
                    if (isRecordingVoice) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            IconButton(onClick = { finishVoiceRecording(send = false) }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Cancel recording", tint = CallCrimsonDark)
                            }
                            Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = OnlinePulseGreen)
                            Text(
                                text = "Recording ${formatDuration(recordingSeconds)}",
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily),
                                color = Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = { finishVoiceRecording(send = true) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send voice note")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = { showAttachSheet = true },
                                modifier = Modifier.testTag("chat_attach_button")
                            ) {
                                Icon(Icons.Filled.AttachFile, contentDescription = "Attach media or file", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                ) {
                                    if (draftText.isEmpty()) {
                                        Text("Message", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    BasicTextField(
                                        value = draftText,
                                        onValueChange = { next ->
                                            draftText = next
                                            onTypingChanged(next.isNotBlank())
                                        },
                                        maxLines = 4,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("chat_message_input")
                                    )
                                }
                            }

                            if (draftText.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .clickable {
                                            val toSend = draftText
                                            draftText = ""
                                            onTypingChanged(false)
                                            onSendText(toSend)
                                        }
                                        .testTag("chat_send_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = MaterialTheme.colorScheme.onPrimary)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .clickable {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) startVoiceRecording()
                                            else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                        .testTag("chat_voice_record_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Filled.Mic, contentDescription = "Record voice note", tint = MaterialTheme.colorScheme.onPrimary)
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Subtle WhatsApp-inspired dark geometric doodle wallpaper
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = 44.dp.toPx()
                    var y = 0f
                    while (y < size.height) {
                        var x = 0f
                        while (x < size.width) {
                            drawCircle(
                                color = Color(0xFF14222B).copy(alpha = 0.42f),
                                radius = 2.dp.toPx(),
                                center = Offset(x, y)
                            )
                            x += step
                        }
                        y += step
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(messages, key = { it.messageId }) { msg ->
                        if (msg.messageType == ChatMessageType.CALL_LOG.name) {
                            InlineCallLogPill(msg = msg, timeFmt = timeFmt)
                        } else {
                            ChatBubbleItem(
                                msg = msg,
                                progress = transferProgress[msg.messageId],
                                isPlayingAudio = playingMessageId == msg.messageId,
                                timeFmt = timeFmt,
                                onOpenMedia = {
                                    if (msg.isViewOnce && msg.isViewed) {
                                        onShowMessage("View-Once media already opened")
                                    } else {
                                        viewingMessage = msg
                                    }
                                },
                                onToggleAudio = { toggleAudioPlayback(msg) },
                                onCancelTransfer = { onCancelTransfer(msg.messageId) }
                            )
                        }
                    }

                    if (isPeerTyping) {
                        item(key = "typing_dots") {
                            BouncingTypingBubble()
                        }
                    }
                }
            }
        }

        // Pre-Send Media Confirmation Sheet (NEVER auto-sends on selection!)
        pendingDraft?.let { draft ->
            PreSendMediaOverlay(
                draft = draft,
                caption = draftCaption,
                isViewOnce = draftViewOnce,
                onCaptionChange = { draftCaption = it },
                onViewOnceChange = { draftViewOnce = it },
                onCancel = {
                    draft.file.delete()
                    pendingDraft = null
                },
                onConfirmSend = {
                    onSendMedia(draft.file, draft.type, draft.mime, draftCaption.trim(), draftViewOnce, 0L)
                    pendingDraft = null
                }
            )
        }

        // Full-Screen In-App Media Viewer (Pinch-Zoom Image / Video / Audio + Save-to-Gallery or FLAG_SECURE View-Once)
        viewingMessage?.let { msg ->
            InAppMediaViewerOverlay(
                message = msg,
                onSaveToGallery = {
                    val file = msg.mediaPath?.let { File(it) }
                    if (file != null && file.exists()) {
                        val saved = ChatMediaStorage.saveFileToPublicGallery(
                            context = context,
                            file = file,
                            mimeType = msg.mediaMime ?: "application/octet-stream"
                        )
                        onShowMessage(if (saved) "Saved to Gallery" else "Could not save file")
                    }
                },
                onClose = {
                    viewingMessage = null
                    if (msg.isViewOnce && !msg.isOutgoing) {
                        onConsumeViewOnce(msg.messageId)
                    }
                }
            )
        }
    }
}

@Composable
private fun AttachOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary)
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun InlineCallLogPill(
    msg: ChatMessageEntity,
    timeFmt: SimpleDateFormat
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xFF141E26),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.border(0.8.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (msg.callType == CallType.VIDEO.name) Icons.Filled.Videocam else Icons.Filled.Call,
                    contentDescription = null,
                    tint = OnlinePulseGreen,
                    modifier = Modifier.size(16.dp)
                )
                Column {
                    Text(
                        text = "${msg.textContent}${if (msg.durationSeconds > 0) " • ${formatDuration(msg.durationSeconds)}" else ""}",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                    val endStr = if (msg.callEndAt > msg.createdAt) " – ${timeFmt.format(Date(msg.callEndAt))}" else ""
                    Text(
                        text = "${timeFmt.format(Date(msg.createdAt))}$endStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubbleItem(
    msg: ChatMessageEntity,
    progress: Float?,
    isPlayingAudio: Boolean,
    timeFmt: SimpleDateFormat,
    onOpenMedia: () -> Unit,
    onToggleAudio: () -> Unit,
    onCancelTransfer: () -> Unit
) {
    val bubbleColor = if (msg.isOutgoing) Color(0xFF005C4B) else Color(0xFF1A242D)
    val align = if (msg.isOutgoing) Alignment.CenterEnd else Alignment.CenterStart

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = align) {
        Surface(
            color = bubbleColor,
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (msg.isOutgoing) 16.dp else 4.dp,
                bottomEnd = if (msg.isOutgoing) 4.dp else 16.dp
            ),
            modifier = Modifier.widthIn(min = 96.dp, max = 300.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (msg.messageType) {
                    ChatMessageType.IMAGE.name, ChatMessageType.VIDEO.name -> {
                        if (msg.isViewOnce) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.28f))
                                    .clickable(onClick = onOpenMedia)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Filled.LooksOne, contentDescription = null, tint = OnlinePulseGreen)
                                Text(
                                    text = if (msg.isViewed) "Opened" else if (msg.messageType == ChatMessageType.VIDEO.name) "View-Once Video" else "View-Once Photo",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(176.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.35f))
                                    .clickable(onClick = onOpenMedia),
                                contentAlignment = Alignment.Center
                            ) {
                                if (msg.messageType == ChatMessageType.IMAGE.name && !msg.mediaPath.isNullOrBlank()) {
                                    val bmp = remember(msg.mediaPath) {
                                        runCatching {
                                            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                            BitmapFactory.decodeFile(msg.mediaPath, opts)?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                    if (bmp != null) {
                                        Image(bitmap = bmp, contentDescription = "Shared photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                } else {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Play video", tint = Color.White, modifier = Modifier.size(44.dp))
                                }

                                if (progress != null) {
                                    TransferSpinnerBadge(progress = progress, onCancel = onCancelTransfer)
                                }
                            }
                        }
                        if (msg.textContent.isNotBlank()) {
                            Text(msg.textContent, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        }
                    }

                    ChatMessageType.VOICE_NOTE.name, ChatMessageType.AUDIO.name -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .clickable(onClick = onToggleAudio),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isPlayingAudio) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = if (isPlayingAudio) "Pause" else "Play",
                                    tint = Color.White
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                // Visual waveform bar strip
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.height(20.dp)
                                ) {
                                    val heights = listOf(8, 14, 18, 10, 16, 20, 12, 15, 9, 17, 13, 10)
                                    heights.forEach { h ->
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height(h.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(if (isPlayingAudio) OnlinePulseGreen else Color.White.copy(alpha = 0.7f))
                                        )
                                    }
                                }
                                Text(
                                    text = if (msg.durationSeconds > 0) formatDuration(msg.durationSeconds) else (msg.fileName ?: "Audio"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = Color.White.copy(alpha = 0.78f)
                                )
                            }
                            if (progress != null) {
                                TransferSpinnerBadge(progress = progress, onCancel = onCancelTransfer)
                            }
                        }
                    }

                    ChatMessageType.FILE.name -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black.copy(alpha = 0.25f))
                                .clickable(onClick = onOpenMedia)
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Filled.InsertDriveFile, contentDescription = null, tint = OnlinePulseGreen)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(msg.fileName ?: "Attachment", style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ChatMediaStorage.formatBytes(msg.fileSizeBytes), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.72f))
                            }
                            if (progress != null) {
                                TransferSpinnerBadge(progress = progress, onCancel = onCancelTransfer)
                            }
                        }
                    }

                    else -> {
                        Text(msg.textContent, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = timeFmt.format(Date(msg.createdAt)),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color.White.copy(alpha = 0.68f)
                    )
                    if (msg.isOutgoing) {
                        val delivered = msg.deliveryStatus == ChatDeliveryStatus.DELIVERED.name
                        Icon(
                            imageVector = if (delivered) Icons.Filled.DoneAll else Icons.Filled.Done,
                            contentDescription = msg.deliveryStatus,
                            tint = if (delivered) OnlinePulseGreen else Color.White.copy(alpha = 0.68f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransferSpinnerBadge(progress: Float, onCancel: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            color = OnlinePulseGreen,
            strokeWidth = 3.dp,
            modifier = Modifier.size(38.dp)
        )
        Icon(Icons.Filled.Close, contentDescription = "Cancel transfer", tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun BouncingTypingBubble() {
    val infinite = rememberInfiniteTransition(label = "typing_bounce")
    val d1 by infinite.animateFloat(0f, -6f, infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "d1")
    val d2 by infinite.animateFloat(0f, -6f, infiniteRepeatable(tween(420, delayMillis = 120, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "d2")
    val d3 by infinite.animateFloat(0f, -6f, infiniteRepeatable(tween(420, delayMillis = 240, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "d3")

    Surface(
        color = Color(0xFF1A242D),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(d1, d2, d3).forEach { offsetY ->
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { translationY = offsetY }
                        .clip(CircleShape)
                        .background(OnlinePulseGreen)
                )
            }
        }
    }
}

@Composable
private fun PreSendMediaOverlay(
    draft: PendingMediaDraft,
    caption: String,
    isViewOnce: Boolean,
    onCaptionChange: (String) -> Unit,
    onViewOnceChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirmSend: () -> Unit
) {
    Surface(
        color = Color.Black,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            CustomAppStatusRow(contentColor = Color.White)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onCancel) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White)
                }
                Text("Preview before sending", style = MaterialTheme.typography.titleMedium, color = Color.White)
                FilterChip(
                    selected = isViewOnce,
                    onClick = { onViewOnceChange(!isViewOnce) },
                    label = { Text("View Once") },
                    leadingIcon = { Icon(Icons.Filled.LooksOne, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                if (draft.type == ChatMessageType.IMAGE) {
                    val bmp = remember(draft.file.absolutePath) {
                        runCatching { BitmapFactory.decodeFile(draft.file.absolutePath)?.asImageBitmap() }.getOrNull()
                    }
                    if (bmp != null) {
                        Image(bitmap = bmp, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Videocam, contentDescription = null, tint = OnlinePulseGreen, modifier = Modifier.size(54.dp))
                        Text(draft.displayName, color = Color.White, style = MaterialTheme.typography.titleSmall)
                        Text(ChatMediaStorage.formatBytes(draft.sizeBytes), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = caption,
                    onValueChange = onCaptionChange,
                    placeholder = { Text("Add a caption…") },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = onConfirmSend,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("confirm_send_media_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send media")
                }
            }
        }
    }
}

@Composable
private fun InAppMediaViewerOverlay(
    message: ChatMessageEntity,
    onSaveToGallery: () -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    // Enforce FLAG_SECURE whenever viewing View-Once media
    DisposableEffect(message.isViewOnce) {
        val activity = context as? Activity
        if (message.isViewOnce) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            if (message.isViewOnce) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            CustomAppStatusRow(contentColor = Color.White)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close viewer", tint = Color.White)
                }
                Text(
                    text = if (message.isViewOnce) "View Once (Protected)" else (message.fileName ?: "Media"),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!message.isViewOnce) {
                    IconButton(onClick = onSaveToGallery) {
                        Icon(Icons.Filled.Download, contentDescription = "Save to Gallery", tint = OnlinePulseGreen)
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val path = message.mediaPath
                when {
                    path.isNullOrBlank() || !File(path).exists() -> {
                        Text("Media unavailable", color = Color.White.copy(alpha = 0.7f))
                    }
                    message.messageType == ChatMessageType.IMAGE.name -> {
                        val bmp = remember(path) {
                            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = "Zoomable image",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            scale = (scale * zoom).coerceIn(1f, 4.5f)
                                            if (scale > 1f) {
                                                offsetX += pan.x
                                                offsetY += pan.y
                                            } else {
                                                offsetX = 0f
                                                offsetY = 0f
                                            }
                                        }
                                    }
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offsetX
                                        translationY = offsetY
                                    }
                            )
                        }
                    }
                    message.messageType == ChatMessageType.VIDEO.name -> {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setVideoPath(path)
                                    val controller = MediaController(ctx)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    start()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.InsertDriveFile, contentDescription = null, tint = OnlinePulseGreen, modifier = Modifier.size(56.dp))
                            Text(message.fileName ?: "File", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text(ChatMediaStorage.formatBytes(message.fileSizeBytes), color = Color.White.copy(alpha = 0.7f))
                        }
                    }
                }
            }
        }
    }
}
