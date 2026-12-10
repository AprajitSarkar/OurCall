package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.CallType
import com.example.data.local.FriendEntity
import com.example.p2p.DiscoveredPeer
import com.example.p2p.InviteCodeCodec
import com.example.ui.InviteSessionUiState
import com.example.ui.components.HairlineDivider
import com.example.ui.theme.MonoFontFamily

/**
 * Pair & Room tab:
 * - Collapsible "Pair Device" card (collapsed by default, resists IME squeeze) featuring a
 *   swipeable HorizontalPager toggling between your 5-digit pairing code (Copy/New/Share)
 *   and your signed QR code, plus 5-digit / QR friend entry.
 * - Collapsible "Join or Create Room" card (collapsed by default) for multi-participant lobbies.
 * - Cross-network serverless WebRTC Offer/Reply Invite Code handshake.
 */
@Composable
fun ConnectPeerPane(
    discoveredPeers: List<DiscoveredPeer>,
    friends: List<FriendEntity>,
    isLocalActive: Boolean,
    myPairCode: String,
    myPairQrUri: String,
    inviteState: InviteSessionUiState,
    onRegeneratePairCode: () -> Unit,
    onPairWithCode: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onCreateRoom: () -> Unit,
    onJoinRoom: (String) -> Unit,
    onSendFriendRequest: (DiscoveredPeer) -> Unit,
    onGenerateInvite: (CallType) -> Unit,
    onSubmitInviteCode: (String) -> Unit,
    onAcceptScannedOffer: () -> Unit,
    onDismissScannedOffer: () -> Unit,
    onResetInvite: () -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var pairDeviceExpanded by remember { mutableStateOf(false) }
    var roomExpanded by remember { mutableStateOf(false) }
    var friendCodeInput by remember { mutableStateOf("") }
    var roomCodeInput by remember { mutableStateOf("") }
    var pastedInviteCode by remember { mutableStateOf("") }

    // Accept/Reject confirmation for scanned WebRTC call offer
    inviteState.pendingScannedOffer?.let { offer ->
        AlertDialog(
            onDismissRequest = onDismissScannedOffer,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Accept Encrypted Call?") },
            text = {
                Text(
                    text = "${offer.username} invited you to a direct ${
                        if (offer.callType == CallType.VIDEO) "Video" else "Voice"
                    } call. Accepting adds ${offer.username} to your Friends list and generates a signed Reply Code.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = onAcceptScannedOffer,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("accept_invite_offer_button")
                ) {
                    Text(stringResource(R.string.action_accept))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = onDismissScannedOffer,
                    shape = RoundedCornerShape(50)
                ) {
                    Text(stringResource(R.string.action_reject))
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Collapsible Pair Device Card (Collapsed by default, swipeable 5-Digit <-> QR)
            item(key = "pair_device_card") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { pairDeviceExpanded = !pairDeviceExpanded }
                                .padding(horizontal = 18.dp, vertical = 16.dp)
                                .testTag("pair_device_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.QrCode2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pair Device",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = "5-digit code • Swipeable QR • Mutual E2EE pairing",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (pairDeviceExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (pairDeviceExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = pairDeviceExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                HairlineDivider(startIndent = 0.dp)

                                // Swipeable 2-page card: Page 0 = 5-Digit Code, Page 1 = Signed QR Code
                                val pairPagerState = rememberPagerState(pageCount = { 2 })
                                HorizontalPager(
                                    state = pairPagerState,
                                    modifier = Modifier.fillMaxWidth()
                                ) { page ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(18.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (page == 0) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(18.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Text(
                                                    text = "YOUR 5-DIGIT PAIR CODE",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = myPairCode,
                                                    style = MaterialTheme.typography.displaySmall.copy(
                                                        fontFamily = MonoFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 6.sp
                                                    ),
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    FilledTonalButton(
                                                        onClick = {
                                                            clipboard.setText(AnnotatedString(myPairCode))
                                                            onCopyFeedback("Pair code $myPairCode copied")
                                                        },
                                                        shape = RoundedCornerShape(50)
                                                    ) {
                                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(5.dp))
                                                        Text("Copy")
                                                    }
                                                    FilledTonalButton(
                                                        onClick = onRegeneratePairCode,
                                                        shape = RoundedCornerShape(50)
                                                    ) {
                                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(5.dp))
                                                        Text("New")
                                                    }
                                                    FilledTonalButton(
                                                        onClick = {
                                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                                type = "text/plain"
                                                                putExtra(Intent.EXTRA_TEXT, "Pair with me on OurCall: $myPairCode\n$myPairQrUri")
                                                            }
                                                            context.startActivity(Intent.createChooser(shareIntent, "Share OurCall Pair Code"))
                                                        },
                                                        shape = RoundedCornerShape(50)
                                                    ) {
                                                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                        Spacer(Modifier.width(5.dp))
                                                        Text("Share")
                                                    }
                                                }
                                                Text(
                                                    text = "Swipe left for QR code →",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        } else {
                                            val qrBitmap = remember(myPairQrUri) {
                                                if (myPairQrUri.isNotBlank()) InviteCodeCodec.generateQrBitmap(myPairQrUri, 440) else null
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(18.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Text(
                                                    text = "YOUR SIGNED PAIRING QR",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (qrBitmap != null) {
                                                    Surface(color = Color.White, shape = RoundedCornerShape(14.dp)) {
                                                        Image(
                                                            bitmap = qrBitmap.asImageBitmap(),
                                                            contentDescription = "Signed OurCall pairing QR",
                                                            modifier = Modifier
                                                                .size(196.dp)
                                                                .padding(8.dp)
                                                        )
                                                    }
                                                }
                                                FilledTonalButton(
                                                    onClick = {
                                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "text/plain"
                                                            putExtra(Intent.EXTRA_TEXT, myPairQrUri)
                                                        }
                                                        context.startActivity(Intent.createChooser(shareIntent, "Share Pairing QR URI"))
                                                    },
                                                    shape = RoundedCornerShape(50)
                                                ) {
                                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Share QR Link")
                                                }
                                                Text(
                                                    text = "← Swipe right for 5-digit code",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }

                                // Page dots
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    repeat(2) { i ->
                                        Box(
                                            modifier = Modifier
                                                .padding(horizontal = 4.dp)
                                                .size(if (pairPagerState.currentPage == i) 8.dp else 6.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (pairPagerState.currentPage == i) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                                )
                                        )
                                    }
                                }

                                // Enter friend's 5-digit code or scan QR
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = friendCodeInput,
                                        onValueChange = { friendCodeInput = it.filter { ch -> ch.isDigit() }.take(5) },
                                        placeholder = { Text("Enter 5-digit code") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("pair_five_digit_input")
                                    )
                                    Button(
                                        onClick = {
                                            if (friendCodeInput.length == 5) {
                                                onPairWithCode(friendCodeInput)
                                                friendCodeInput = ""
                                            }
                                        },
                                        enabled = friendCodeInput.length == 5,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.height(54.dp)
                                    ) {
                                        Text("Pair")
                                    }
                                    IconButton(
                                        onClick = onOpenQrScanner,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.QrCodeScanner,
                                            contentDescription = "Scan QR",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Collapsible Join or Create Room Card (Collapsed by default)
            item(key = "room_card") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { roomExpanded = !roomExpanded }
                                .padding(horizontal = 18.dp, vertical = 16.dp)
                                .testTag("room_lobby_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MeetingRoom,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Join or Create Room",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = "Multi-participant local lobby for 1-click Voice or Video",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (roomExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = if (roomExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = roomExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HairlineDivider(startIndent = 0.dp)
                                Button(
                                    onClick = onCreateRoom,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("create_room_button")
                                ) {
                                    Icon(Icons.Filled.MeetingRoom, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Create New Room Lobby")
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = roomCodeInput,
                                        onValueChange = { roomCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
                                        placeholder = { Text("Enter Room Code") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            onJoinRoom(roomCodeInput)
                                            roomCodeInput = ""
                                        },
                                        enabled = roomCodeInput.length >= 4,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.height(54.dp)
                                    ) {
                                        Text("Join")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Direct Cross-Network Serverless WebRTC Call Invite
            item(key = "direct_call_invite_section") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "DIRECT CROSS-NETWORK CALL",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            ),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Start a zero-server WebRTC call across different networks with signed QR / Invite codes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onGenerateInvite(CallType.VIDEO) },
                                enabled = !inviteState.isGenerating,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("create_video_invite_button")
                            ) {
                                Icon(Icons.Filled.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Video Invite")
                            }
                            FilledTonalButton(
                                onClick = { onGenerateInvite(CallType.AUDIO) },
                                enabled = !inviteState.isGenerating,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("create_audio_invite_button")
                            ) {
                                Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Voice Invite")
                            }
                        }

                        if (inviteState.isGenerating) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = "Gathering P2P routes & signing keys…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val activeCode = inviteState.generatedAnswerCode ?: inviteState.generatedOfferCode
                        if (!activeCode.isNullOrBlank()) {
                            val isReply = inviteState.generatedAnswerCode != null
                            val qrBitmap = remember(activeCode) { InviteCodeCodec.generateQrBitmap(activeCode, 460) }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = if (isReply) "Show or send this Reply Code back" else "Share Invite QR, then scan their Reply",
                                    style = MaterialTheme.typography.titleSmall,
                                    textAlign = TextAlign.Center
                                )
                                if (qrBitmap != null) {
                                    Surface(color = Color.White, shape = RoundedCornerShape(14.dp)) {
                                        Image(
                                            bitmap = qrBitmap.asImageBitmap(),
                                            contentDescription = "Encrypted invite QR",
                                            modifier = Modifier
                                                .size(200.dp)
                                                .padding(8.dp)
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(activeCode))
                                            onCopyFeedback("Signed code copied")
                                        },
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Copy Code")
                                    }
                                    TextButton(onClick = onResetInvite) {
                                        Text("Reset")
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = pastedInviteCode,
                            onValueChange = { pastedInviteCode = it },
                            placeholder = { Text("Paste PC1:… or ourcall://pair?d=…") },
                            minLines = 2,
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("paste_invite_code_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenQrScanner,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("scan_qr_button")
                            ) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Scan QR")
                            }
                            Button(
                                onClick = {
                                    if (pastedInviteCode.isNotBlank()) {
                                        onSubmitInviteCode(pastedInviteCode)
                                        pastedInviteCode = ""
                                    }
                                },
                                enabled = pastedInviteCode.isNotBlank(),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("connect_invite_code_button")
                            ) {
                                Text("Connect")
                            }
                        }

                        inviteState.statusNote?.let {
                            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        inviteState.errorNote?.let {
                            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
