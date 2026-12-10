package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.crypto.CryptoManager
import com.example.data.local.CallDirection
import com.example.data.local.CallRecordEntity
import com.example.data.local.CallStatus
import com.example.data.local.CallType
import com.example.data.local.FriendEntity
import com.example.data.local.LocalProfileEntity
import com.example.data.local.UserSettings
import com.example.p2p.DiscoveredPeer
import com.example.p2p.IncomingFriendRequest
import com.example.ui.InviteSessionUiState
import com.example.ui.components.HairlineDivider
import com.example.ui.components.OurCallAvatar
import com.example.ui.components.springPressScale
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.OnlinePulseGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    profile: LocalProfileEntity?,
    friends: List<FriendEntity>,
    callHistory: List<CallRecordEntity>,
    discoveredPeers: Map<String, DiscoveredPeer>,
    incomingFriendRequests: List<IncomingFriendRequest>,
    isLocalDiscoveryActive: Boolean,
    settings: UserSettings,
    inviteState: InviteSessionUiState,
    snackbarHostState: SnackbarHostState,
    onOpenSettings: () -> Unit,
    onVoiceCall: (FriendEntity) -> Unit,
    onVideoCall: (FriendEntity) -> Unit,
    onSendFriendRequest: (DiscoveredPeer) -> Unit,
    onAcceptFriendRequest: (IncomingFriendRequest) -> Unit,
    onRejectFriendRequest: (IncomingFriendRequest) -> Unit,
    onRemoveFriend: (String) -> Unit,
    onGenerateInvite: (CallType) -> Unit,
    onSubmitInviteCode: (String) -> Unit,
    onAcceptScannedOffer: () -> Unit,
    onDismissScannedOffer: () -> Unit,
    onResetInvite: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Friends, 1=Calls, 2=QR & Pair
    var searchQuery by remember { mutableStateOf("") }
    var inspectedFriend by remember { mutableStateOf<FriendEntity?>(null) }

    // Real-time Incoming Friend Request Popup Dialog
    incomingFriendRequests.firstOrNull()?.let { request ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                OurCallAvatar(username = request.fromUsername, isOnline = true, size = 56.dp)
            },
            title = {
                Text(
                    text = request.fromUsername,
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.friend_request_body, request.fromUsername),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Key ${CryptoManager.computeShortFingerprint(request.fromPublicKeyBase64)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { onAcceptFriendRequest(request) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("accept_friend_button")
                ) {
                    Text(stringResource(R.string.action_accept))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { onRejectFriendRequest(request) },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("reject_friend_button")
                ) {
                    Text(stringResource(R.string.action_reject))
                }
            }
        )
    }

    // Friend Safety Number & Management Dialog
    inspectedFriend?.let { friend ->
        AlertDialog(
            onDismissRequest = { inspectedFriend = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            icon = {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("${friend.username} • Safety Number") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.safety_code_desc, friend.username),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = friend.safetyCode.ifBlank { "Verified on first call" },
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedFriend = null }) {
                    Text("Done")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onRemoveFriend(friend.friendDeviceId)
                        inspectedFriend = null
                    }
                ) {
                    Icon(
                        Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    title = {
                        val headerTitle = when (selectedTab) {
                            0 -> stringResource(R.string.tab_friends)
                            1 -> stringResource(R.string.tab_calls)
                            else -> stringResource(R.string.tab_connect)
                        }
                        AnimatedContent(
                            targetState = headerTitle,
                            transitionSpec = {
                                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            },
                            label = "home_header_title"
                        ) { titleText ->
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.4).sp
                                ),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { selectedTab = 2 },
                            modifier = Modifier.testTag("top_qr_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.QrCode2,
                                contentDescription = "QR & Invite Code",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("open_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = stringResource(R.string.tab_settings),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useNavRail) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.6.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 0.dp
                        ) {
                            val itemColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                colors = itemColors,
                                icon = {
                                    Icon(
                                        if (selectedTab == 0) Icons.Filled.People else Icons.Outlined.People,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(stringResource(R.string.tab_friends)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                colors = itemColors,
                                icon = {
                                    Icon(
                                        if (selectedTab == 1) Icons.Filled.History else Icons.Outlined.History,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(stringResource(R.string.tab_calls)) }
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                colors = itemColors,
                                icon = {
                                    Icon(
                                        if (selectedTab == 2) Icons.Filled.QrCode2 else Icons.Outlined.QrCode2,
                                        contentDescription = null
                                    )
                                },
                                label = { Text(stringResource(R.string.tab_connect)) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        NavigationRailItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = { Icon(Icons.Filled.People, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_friends)) }
                        )
                        NavigationRailItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = { Icon(Icons.Filled.History, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_calls)) }
                        )
                        NavigationRailItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = { Icon(Icons.Filled.QrCode2, contentDescription = null) },
                            label = { Text(stringResource(R.string.tab_connect)) }
                        )
                    }
                }

                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        val direction = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(animationSpec = tween(220)) { it / 6 * direction } +
                            fadeIn(animationSpec = tween(200))) togetherWith
                            (slideOutHorizontally(animationSpec = tween(180)) { -it / 6 * direction } +
                                fadeOut(animationSpec = tween(160)))
                    },
                    modifier = Modifier.weight(1f),
                    label = "home_tab_transition"
                ) { tab ->
                    when (tab) {
                        0 -> WhatsAppFriendsPane(
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            friends = friends,
                            discoveredPeers = discoveredPeers,
                            onVoiceCall = onVoiceCall,
                            onVideoCall = onVideoCall,
                            onInspectFriend = { inspectedFriend = it },
                            onSendFriendRequest = onSendFriendRequest,
                            onOpenQrPair = { selectedTab = 2 }
                        )
                        1 -> FlatCallHistoryPane(
                            records = callHistory,
                            friends = friends,
                            onRedial = { record ->
                                val friend = friends.firstOrNull { it.friendDeviceId == record.friendDeviceId }
                                if (friend != null) {
                                    if (record.callType == CallType.VIDEO.name) onVideoCall(friend) else onVoiceCall(friend)
                                } else {
                                    onShowMessage("Reconnect with ${record.friendUsername} first")
                                }
                            }
                        )
                        else -> ConnectPeerPane(
                            discoveredPeers = discoveredPeers.values.toList(),
                            friends = friends,
                            isLocalActive = isLocalDiscoveryActive,
                            inviteState = inviteState,
                            onSendFriendRequest = onSendFriendRequest,
                            onGenerateInvite = onGenerateInvite,
                            onSubmitInviteCode = onSubmitInviteCode,
                            onAcceptScannedOffer = onAcceptScannedOffer,
                            onDismissScannedOffer = onDismissScannedOffer,
                            onResetInvite = onResetInvite,
                            onCopyFeedback = onShowMessage
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhatsAppFriendsPane(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    friends: List<FriendEntity>,
    discoveredPeers: Map<String, DiscoveredPeer>,
    onVoiceCall: (FriendEntity) -> Unit,
    onVideoCall: (FriendEntity) -> Unit,
    onInspectFriend: (FriendEntity) -> Unit,
    onSendFriendRequest: (DiscoveredPeer) -> Unit,
    onOpenQrPair: () -> Unit
) {
    val friendIds = remember(friends) { friends.map { it.friendDeviceId }.toSet() }
    val trimmed = searchQuery.trim()

    val filteredFriends = remember(friends, trimmed) {
        if (trimmed.isEmpty()) friends
        else friends.filter { it.username.contains(trimmed, ignoreCase = true) }
    }

    val nearbyStrangers = remember(discoveredPeers, friendIds, trimmed) {
        discoveredPeers.values
            .filter { it.publicDiscoverable && it.deviceId !in friendIds }
            .filter { trimmed.isEmpty() || it.username.contains(trimmed, ignoreCase = true) }
            .sortedBy { it.username.lowercase() }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            // WhatsApp-style inline search pill right at top of stream
            item(key = "inline_search") {
                InlineSearchPill(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    placeholder = stringResource(R.string.search_peers_hint),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            // Live Nearby Wi-Fi users (surfaces right inline when online or searched!)
            if (nearbyStrangers.isNotEmpty()) {
                item(key = "nearby_header") {
                    Text(
                        text = "NEARBY ON WI-FI",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 6.dp)
                    )
                }

                itemsIndexed(nearbyStrangers, key = { _, p -> "nearby_${p.deviceId}" }) { idx, peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSendFriendRequest(peer) }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OurCallAvatar(username = peer.username, isOnline = true, size = 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.username,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Online nearby • Key ${CryptoManager.computeShortFingerprint(peer.publicKeyBase64)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { onSendFriendRequest(peer) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier.testTag("add_friend_button_${peer.username}")
                        ) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_add_friend), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (idx < nearbyStrangers.lastIndex) {
                        HairlineDivider(startIndent = 78.dp)
                    }
                }

                item(key = "nearby_divider") {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.6.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                }
            }

            // Accepted Friends Flat List
            if (filteredFriends.isEmpty() && nearbyStrangers.isEmpty()) {
                item(key = "empty_friends") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 72.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.People,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (trimmed.isEmpty()) stringResource(R.string.empty_friends_title) else "No match for \"$trimmed\"",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.empty_friends_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = onOpenQrPair,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("empty_connect_button")
                        ) {
                            Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Pair via QR or Invite Code")
                        }
                    }
                }
            } else if (filteredFriends.isNotEmpty()) {
                if (nearbyStrangers.isNotEmpty()) {
                    item(key = "friends_header") {
                        Text(
                            text = "FRIENDS",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp)
                        )
                    }
                }

                itemsIndexed(filteredFriends, key = { _, f -> f.friendDeviceId }) { idx, friend ->
                    val isOnline = friend.friendDeviceId in discoveredPeers
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onInspectFriend(friend) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("friend_card_${friend.username}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OurCallAvatar(username = friend.username, isOnline = isOnline, size = 50.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = friend.username,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Filled.VerifiedUser,
                                    contentDescription = "End-to-end verified",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (isOnline) "Online • Direct E2EE ready" else "Offline • Pair via QR to ring anywhere",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .springPressScale { onVoiceCall(friend) }
                                .testTag("voice_call_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Call,
                                contentDescription = stringResource(R.string.action_voice_call),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .springPressScale { onVideoCall(friend) }
                                .testTag("video_call_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Videocam,
                                contentDescription = stringResource(R.string.action_video_call),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                    if (idx < filteredFriends.lastIndex) {
                        HairlineDivider(startIndent = 80.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier.height(44.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_username_input")
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Clear search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable { onQueryChange("") }
                )
            }
        }
    }
}

@Composable
private fun FlatCallHistoryPane(
    records: List<CallRecordEntity>,
    friends: List<FriendEntity>,
    onRedial: (CallRecordEntity) -> Unit
) {
    val timeFormatter = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (records.isEmpty()) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(44.dp)
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.empty_calls_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.empty_calls_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                itemsIndexed(records, key = { _, r -> r.callId }) { idx, record ->
                    val isMissedOrDeclined = record.status != CallStatus.COMPLETED.name
                    val isIncoming = record.direction == CallDirection.INCOMING.name
                    val directionIcon = when {
                        isMissedOrDeclined -> Icons.AutoMirrored.Filled.CallMissed
                        isIncoming -> Icons.AutoMirrored.Filled.CallReceived
                        else -> Icons.AutoMirrored.Filled.CallMade
                    }
                    val iconTint = if (isMissedOrDeclined) MaterialTheme.colorScheme.error else OnlinePulseGreen

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onRedial(record) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OurCallAvatar(username = record.friendUsername, isOnline = false, size = 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = record.friendUsername,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isMissedOrDeclined) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = directionIcon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(15.dp)
                                )
                                val durationPart = if (record.durationSeconds > 0) {
                                    " • ${formatDuration(record.durationSeconds)}"
                                } else {
                                    " • ${record.status.lowercase().replaceFirstChar { it.uppercase() }}"
                                }
                                Text(
                                    text = "${timeFormatter.format(Date(record.startedAt))}$durationPart",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .springPressScale { onRedial(record) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (record.callType == CallType.VIDEO.name) Icons.Filled.Videocam else Icons.Filled.Call,
                                contentDescription = "Redial",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    if (idx < records.lastIndex) {
                        HairlineDivider(startIndent = 78.dp)
                    }
                }
            }
        }
    }
}

fun formatDuration(totalSeconds: Long): String {
    val mins = totalSeconds / 60
    val secs = totalSeconds % 60
    return "%02d:%02d".format(mins, secs)
}
