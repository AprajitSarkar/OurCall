package com.example.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.call.CallNotificationManager
import com.example.chat.ChatMediaStorage
import com.example.crypto.CryptoManager
import com.example.data.PulseCallRepository
import com.example.data.local.CallType
import com.example.data.local.ChatDeliveryStatus
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatMessageType
import com.example.data.local.LocalProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 100% Serverless Local Wi-Fi / Hotspot Peer Discovery & Direct Signed TCP Signaling:
 * - mDNS (_ourcall._tcp. / _pulsecall._tcp.) discovery & presence
 * - Mutual 5-digit pairing code & signed QR pairing handshake
 * - Multi-participant LAN Call Room lobbies
 * - Cryptographically signed P2P Chat, live typing status, chunked media/voice/file transfers
 * - Encrypted same-device reinstall recovery & WebRTC LAN call signaling
 */
class LocalNetworkSignaling(
    private val context: Context,
    private val repository: PulseCallRepository
) {
    companion object {
        private const val TAG = "LocalNetSignaling"
        private const val SERVICE_TYPE = "_pulsecall._tcp."
        private const val SOCKET_TIMEOUT_MS = 6000
        private const val MEDIA_CHUNK_BYTES = 48 * 1024 // 48 KB raw bytes per signed chunk
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var multicastLock: WifiManager.MulticastLock? = null
    private var serverSocket: ServerSocket? = null
    var localPort: Int = 0
        private set
    private var isRunning = false
    private var registeredServiceName: String? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveExecutor = Executors.newSingleThreadExecutor()

    private val _isLocalActive = MutableStateFlow(false)
    val isLocalActive: StateFlow<Boolean> = _isLocalActive.asStateFlow()

    private val _discoveredPeers = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
    val discoveredPeers: StateFlow<Map<String, DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    private val _incomingFriendRequests = MutableStateFlow<List<IncomingFriendRequest>>(emptyList())
    val incomingFriendRequests: StateFlow<List<IncomingFriendRequest>> = _incomingFriendRequests.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val _incomingCallOffers = MutableSharedFlow<IncomingLanCallOffer>(extraBufferCapacity = 8)
    val incomingCallOffers: SharedFlow<IncomingLanCallOffer> = _incomingCallOffers.asSharedFlow()

    private val _remoteCallAnswers = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    val remoteCallAnswers: SharedFlow<Pair<String, String>> = _remoteCallAnswers.asSharedFlow()

    private val _remoteIceCandidates = MutableSharedFlow<Triple<String, String, Int>>(extraBufferCapacity = 64)
    val remoteIceCandidates: SharedFlow<Triple<String, String, Int>> = _remoteIceCandidates.asSharedFlow()

    private val _remoteCallEnded = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    val remoteCallEnded: SharedFlow<Pair<String, String>> = _remoteCallEnded.asSharedFlow()

    // --- 5-Digit Pairing & Multi-User Call Rooms ---
    private val _myPairCode = MutableStateFlow(PairingCodec.generateFiveDigitCode())
    val myPairCode: StateFlow<String> = _myPairCode.asStateFlow()

    private val _activeRoom = MutableStateFlow<ActiveRoomLobby?>(null)
    val activeRoom: StateFlow<ActiveRoomLobby?> = _activeRoom.asStateFlow()

    // --- P2P Chat Typing & Chunked Transfer State ---
    private val _typingPeers = MutableStateFlow<Set<String>>(emptySet())
    val typingPeers: StateFlow<Set<String>> = _typingPeers.asStateFlow()

    private val _transferProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val transferProgress: StateFlow<Map<String, Float>> = _transferProgress.asStateFlow()

    private val cancelledTransfers = ConcurrentHashMap.newKeySet<String>()

    private data class IncomingMediaBuffer(
        val messageId: String,
        val peerDeviceId: String,
        val senderUsername: String,
        val messageType: ChatMessageType,
        val caption: String,
        val fileName: String,
        val mime: String,
        val totalChunks: Int,
        val durationSeconds: Long,
        val isViewOnce: Boolean,
        val chunks: MutableMap<Int, ByteArray> = mutableMapOf()
    )

    private val incomingMediaBuffers = ConcurrentHashMap<String, IncomingMediaBuffer>()

    @Volatile
    var activeOpenChatPeerId: String? = null

    fun regeneratePairCode() {
        _myPairCode.value = PairingCodec.generateFiveDigitCode("${System.nanoTime()}-${UUID.randomUUID()}")
        refreshAdvertising()
    }

    suspend fun buildMySignedPairQrUri(): String? {
        val profile = repository.getProfileOnce() ?: return null
        val host = PairingCodec.getLocalIpv4Address()
        val port = localPort.takeIf { it > 0 } ?: 41414
        return PairingCodec.encodeSignedPairUri(
            pairCode = _myPairCode.value,
            deviceId = profile.deviceId,
            username = profile.username,
            publicKeyBase64 = profile.publicKeyBase64,
            privateKeyBase64 = profile.privateKeyBase64,
            hostAddress = host,
            port = port
        )
    }

    @Synchronized
    fun startIfReady() {
        if (isRunning) return
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val settings = repository.settingsFlow.first()
            startServerAndNsd(profile, settings.publicDiscoverable)
        }
    }

    fun refreshAdvertising() {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val settings = repository.settingsFlow.first()
            if (!isRunning) {
                startServerAndNsd(profile, settings.publicDiscoverable)
            } else {
                unregisterNsd()
                registerNsdService(profile, settings.publicDiscoverable)
            }
        }
    }

    @Synchronized
    fun stop() {
        isRunning = false
        _isLocalActive.value = false
        unregisterNsd()
        stopNsdDiscovery()
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun startServerAndNsd(profile: LocalProfileEntity, publicDiscoverable: Boolean) {
        try {
            multicastLock = wifiManager?.createMulticastLock("ourcall_mdns")?.apply {
                setReferenceCounted(true)
                acquire()
            }
            val socket = ServerSocket(0)
            serverSocket = socket
            localPort = socket.localPort
            isRunning = true
            _isLocalActive.value = true

            scope.launch {
                while (isRunning && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        scope.launch { handleIncomingClient(client) }
                    } catch (e: Exception) {
                        if (isRunning) Log.w(TAG, "Socket accept error: ${e.message}")
                    }
                }
            }

            registerNsdService(profile, publicDiscoverable)
            startNsdDiscovery(profile)
            pingKnownFriends(profile)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start local signaling", e)
            _isLocalActive.value = false
        }
    }

    private fun registerNsdService(profile: LocalProfileEntity, publicDiscoverable: Boolean) {
        val manager = nsdManager ?: return
        val deviceHash = CryptoManager.hashDeviceId(profile.deviceId)
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "OurCall_${deviceHash.take(10)}"
            serviceType = SERVICE_TYPE
            port = localPort
            setAttribute("h", deviceHash)
            setAttribute("p", if (publicDiscoverable) "1" else "0")
            setAttribute("c", _myPairCode.value)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    private fun unregisterNsd() {
        val manager = nsdManager ?: return
        registrationListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Exception) {
            }
        }
        registrationListener = null
    }

    private fun startNsdDiscovery(myProfile: LocalProfileEntity) {
        val manager = nsdManager ?: return
        val myHash = CryptoManager.hashDeviceId(myProfile.deviceId)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceName == registeredServiceName) return
                if (service.serviceName.endsWith(myHash.take(10))) return
                resolveServiceCompat(manager, service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val lostPrefix = service.serviceName
                    .removePrefix("OurCall_")
                    .removePrefix("PulseCall_")
                _discoveredPeers.update { current ->
                    current.filterValues { !CryptoManager.hashDeviceId(it.deviceId).startsWith(lostPrefix) }
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(manager: NsdManager, service: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                manager.registerServiceInfoCallback(
                    service,
                    resolveExecutor,
                    object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                        override fun onServiceUpdated(info: NsdServiceInfo) {
                            val host = info.hostAddresses.firstOrNull()?.hostAddress ?: return
                            if (info.port > 0) onResolvedHost(host, info.port)
                            try {
                                manager.unregisterServiceInfoCallback(this)
                            } catch (_: Exception) {
                            }
                        }
                        override fun onServiceLost() {}
                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                )
            } catch (_: Exception) {
            }
        } else {
            try {
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress ?: return
                        if (info.port > 0) onResolvedHost(host, info.port)
                    }
                })
            } catch (_: Exception) {
            }
        }
    }

    private fun stopNsdDiscovery() {
        val manager = nsdManager ?: return
        discoveryListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
    }

    private fun onResolvedHost(host: String, port: Int) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val settings = repository.settingsFlow.first()
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.HELLO,
                profile = profile,
                extra = JSONObject().apply {
                    put("listenPort", localPort)
                    put("publicDiscoverable", settings.publicDiscoverable)
                    put("pairCode", _myPairCode.value)
                }
            )
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.RECOVERY_PROBE,
                profile = profile,
                extra = JSONObject().apply { put("listenPort", localPort) }
            )
        }
    }

    private fun pingKnownFriends(profile: LocalProfileEntity) {
        scope.launch {
            val friends = repository.getFriendsOnce()
            val settings = repository.settingsFlow.first()
            friends.forEach { friend ->
                val host = friend.lastHostAddress
                if (!host.isNullOrBlank() && friend.lastPort > 0) {
                    sendSignedEnvelope(
                        host = host,
                        port = friend.lastPort,
                        type = SignalType.HELLO,
                        profile = profile,
                        extra = JSONObject().apply {
                            put("listenPort", localPort)
                            put("publicDiscoverable", settings.publicDiscoverable)
                            put("pairCode", _myPairCode.value)
                        }
                    )
                }
            }
        }
    }

    // =========================================================================
    // MUTUAL 5-DIGIT CODE & QR PAIRING
    // =========================================================================

    fun pairByFiveDigitCode(code: String) {
        val clean = code.trim()
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val match = _discoveredPeers.value.values.firstOrNull { it.pairCode == clean }
            if (match == null) {
                _toastEvents.tryEmit("No nearby device found with code $clean. Ensure both phones are open on the same Wi-Fi or scan QR.")
                return@launch
            }
            val sent = sendSignedEnvelope(
                host = match.hostAddress,
                port = match.port,
                type = SignalType.PAIR_HANDSHAKE,
                profile = profile,
                extra = JSONObject().apply {
                    put("listenPort", localPort)
                    put("targetCode", clean)
                }
            )
            if (sent) {
                repository.upsertFriend(
                    friendDeviceId = match.deviceId,
                    username = match.username,
                    peerPublicKeyBase64 = match.publicKeyBase64,
                    hostAddress = match.hostAddress,
                    port = match.port
                )
                _toastEvents.tryEmit("Paired mutually with ${match.username}!")
            } else {
                _toastEvents.tryEmit("Could not reach ${match.username}. Check Wi-Fi connection.")
            }
        }
    }

    fun pairBySignedPayload(payload: PairingPayload) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            if (payload.deviceId == profile.deviceId) {
                _toastEvents.tryEmit("That is your own device QR code.")
                return@launch
            }
            repository.upsertFriend(
                friendDeviceId = payload.deviceId,
                username = payload.username,
                peerPublicKeyBase64 = payload.publicKeyBase64,
                hostAddress = payload.hostAddress,
                port = payload.port
            )
            if (payload.hostAddress.isNotBlank() && payload.port > 0) {
                sendSignedEnvelope(
                    host = payload.hostAddress,
                    port = payload.port,
                    type = SignalType.PAIR_HANDSHAKE,
                    profile = profile,
                    extra = JSONObject().apply {
                        put("listenPort", localPort)
                        put("targetCode", payload.pairCode)
                    }
                )
            }
            _toastEvents.tryEmit("Paired with ${payload.username} (E2EE Verified)!")
        }
    }

    // =========================================================================
    // MULTI-USER CALL ROOMS (LAN LOBBY)
    // =========================================================================

    fun createRoom() {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val code = PairingCodec.generateFiveDigitCode("room-${System.nanoTime()}")
            val me = RoomParticipant(
                deviceId = profile.deviceId,
                username = profile.username,
                publicKeyBase64 = profile.publicKeyBase64,
                hostAddress = PairingCodec.getLocalIpv4Address(),
                port = localPort
            )
            _activeRoom.value = ActiveRoomLobby(
                roomCode = code,
                hostDeviceId = profile.deviceId,
                hostUsername = profile.username,
                participants = listOf(me)
            )
            _toastEvents.tryEmit("Room $code created — share this code with friends to join")
        }
    }

    fun joinRoom(roomCode: String) {
        val clean = roomCode.trim()
        if (clean.length < 4) {
            _toastEvents.tryEmit("Enter a valid Room Code")
            return
        }
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val me = RoomParticipant(
                deviceId = profile.deviceId,
                username = profile.username,
                publicKeyBase64 = profile.publicKeyBase64,
                hostAddress = PairingCodec.getLocalIpv4Address(),
                port = localPort
            )
            _activeRoom.value = ActiveRoomLobby(
                roomCode = clean,
                hostDeviceId = "",
                hostUsername = "Room $clean",
                participants = listOf(me)
            )
            val targets = collectReachableEndpoints()
            targets.forEach { (host, port) ->
                sendSignedEnvelope(
                    host = host,
                    port = port,
                    type = SignalType.ROOM_JOIN,
                    profile = profile,
                    extra = JSONObject().apply {
                        put("roomCode", clean)
                        put("listenPort", localPort)
                    }
                )
            }
            _toastEvents.tryEmit("Joined Room $clean — discovering live participants…")
        }
    }

    fun leaveRoom() {
        val current = _activeRoom.value ?: return
        _activeRoom.value = null
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            current.participants
                .filter { it.deviceId != profile.deviceId && it.hostAddress.isNotBlank() && it.port > 0 }
                .forEach { p ->
                    sendSignedEnvelope(
                        host = p.hostAddress,
                        port = p.port,
                        type = SignalType.ROOM_LEAVE,
                        profile = profile,
                        extra = JSONObject().apply { put("roomCode", current.roomCode) }
                    )
                }
        }
    }

    private suspend fun collectReachableEndpoints(): List<Pair<String, Int>> {
        val map = linkedMapOf<String, Pair<String, Int>>()
        _discoveredPeers.value.values.forEach { map[it.deviceId] = it.hostAddress to it.port }
        repository.getFriendsOnce().forEach { f ->
            if (!f.lastHostAddress.isNullOrBlank() && f.lastPort > 0 && f.friendDeviceId !in map) {
                map[f.friendDeviceId] = f.lastHostAddress to f.lastPort
            }
        }
        return map.values.toList()
    }

    // =========================================================================
    // P2P CHAT: TYPING, TEXT, VOICE NOTES, MEDIA & CHUNKED FILE TRANSFERS
    // =========================================================================

    private suspend fun resolveEndpointForPeer(peerDeviceId: String): Pair<String, Int>? {
        val live = _discoveredPeers.value[peerDeviceId]
        if (live != null && live.port > 0) return live.hostAddress to live.port
        val friend = repository.getFriendByDeviceId(peerDeviceId)
        if (friend != null && !friend.lastHostAddress.isNullOrBlank() && friend.lastPort > 0) {
            return friend.lastHostAddress to friend.lastPort
        }
        return null
    }

    fun sendTypingStatus(peerDeviceId: String, isTyping: Boolean) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val (host, port) = resolveEndpointForPeer(peerDeviceId) ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.TYPING_STATUS,
                profile = profile,
                extra = JSONObject().apply { put("typing", isTyping) }
            )
        }
    }

    fun sendChatText(peerDeviceId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val msgId = UUID.randomUUID().toString()
            val entity = ChatMessageEntity(
                messageId = msgId,
                peerDeviceId = peerDeviceId,
                senderDeviceId = profile.deviceId,
                isOutgoing = true,
                messageType = ChatMessageType.TEXT.name,
                textContent = trimmed,
                deliveryStatus = ChatDeliveryStatus.SENDING.name,
                isUnread = false,
                createdAt = System.currentTimeMillis()
            )
            repository.saveChatMessage(entity)

            val endpoint = resolveEndpointForPeer(peerDeviceId)
            if (endpoint == null) {
                repository.updateChatDeliveryStatus(msgId, ChatDeliveryStatus.SENT)
                return@launch
            }

            val sent = sendSignedEnvelope(
                host = endpoint.first,
                port = endpoint.second,
                type = SignalType.CHAT_TEXT,
                profile = profile,
                extra = JSONObject().apply {
                    put("messageId", msgId)
                    put("text", trimmed)
                    put("listenPort", localPort)
                }
            )
            repository.updateChatDeliveryStatus(
                msgId,
                if (sent) ChatDeliveryStatus.SENT else ChatDeliveryStatus.FAILED
            )
        }
    }

    fun sendChatMedia(
        peerDeviceId: String,
        file: File,
        messageType: ChatMessageType,
        mimeType: String,
        caption: String = "",
        isViewOnce: Boolean = false,
        durationSeconds: Long = 0L
    ) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val msgId = UUID.randomUUID().toString()
            val totalBytes = file.length().coerceAtLeast(1L)
            val entity = ChatMessageEntity(
                messageId = msgId,
                peerDeviceId = peerDeviceId,
                senderDeviceId = profile.deviceId,
                isOutgoing = true,
                messageType = messageType.name,
                textContent = caption,
                mediaPath = file.absolutePath,
                mediaMime = mimeType,
                fileName = file.name,
                fileSizeBytes = totalBytes,
                durationSeconds = durationSeconds,
                isViewOnce = isViewOnce,
                deliveryStatus = ChatDeliveryStatus.SENDING.name,
                isUnread = false,
                createdAt = System.currentTimeMillis()
            )
            repository.saveChatMessage(entity)

            val endpoint = resolveEndpointForPeer(peerDeviceId)
            if (endpoint == null) {
                repository.updateChatDeliveryStatus(msgId, ChatDeliveryStatus.SENT)
                return@launch
            }

            cancelledTransfers.remove(msgId)
            val totalChunks = ((totalBytes + MEDIA_CHUNK_BYTES - 1) / MEDIA_CHUNK_BYTES).toInt().coerceAtLeast(1)
            _transferProgress.update { it + (msgId to 0.02f) }

            val startOk = sendSignedEnvelope(
                host = endpoint.first,
                port = endpoint.second,
                type = SignalType.CHAT_MEDIA_START,
                profile = profile,
                extra = JSONObject().apply {
                    put("messageId", msgId)
                    put("messageType", messageType.name)
                    put("caption", caption)
                    put("fileName", file.name)
                    put("mime", mimeType)
                    put("totalChunks", totalChunks)
                    put("fileSize", totalBytes)
                    put("durationSeconds", durationSeconds)
                    put("isViewOnce", isViewOnce)
                    put("listenPort", localPort)
                }
            )
            if (!startOk) {
                _transferProgress.update { it - msgId }
                repository.updateChatDeliveryStatus(msgId, ChatDeliveryStatus.FAILED)
                return@launch
            }

            var aborted = false
            FileInputStream(file).use { input ->
                val buf = ByteArray(MEDIA_CHUNK_BYTES)
                var chunkIndex = 0
                while (true) {
                    if (cancelledTransfers.contains(msgId)) {
                        aborted = true
                        sendSignedEnvelope(
                            host = endpoint.first,
                            port = endpoint.second,
                            type = SignalType.CHAT_MEDIA_CANCEL,
                            profile = profile,
                            extra = JSONObject().apply { put("messageId", msgId) }
                        )
                        break
                    }
                    val read = input.read(buf)
                    if (read <= 0) break
                    val slice = if (read == buf.size) buf else buf.copyOf(read)
                    val encoded = Base64.encodeToString(slice, Base64.NO_WRAP)
                    val chunkOk = sendSignedEnvelope(
                        host = endpoint.first,
                        port = endpoint.second,
                        type = SignalType.CHAT_MEDIA_CHUNK,
                        profile = profile,
                        extra = JSONObject().apply {
                            put("messageId", msgId)
                            put("index", chunkIndex)
                            put("data", encoded)
                        }
                    )
                    if (!chunkOk) {
                        aborted = true
                        break
                    }
                    chunkIndex++
                    val progress = (chunkIndex.toFloat() / totalChunks.toFloat()).coerceIn(0.05f, 0.98f)
                    _transferProgress.update { it + (msgId to progress) }
                }
            }

            if (aborted) {
                _transferProgress.update { it - msgId }
                repository.updateChatDeliveryStatus(msgId, ChatDeliveryStatus.FAILED)
                return@launch
            }

            val endOk = sendSignedEnvelope(
                host = endpoint.first,
                port = endpoint.second,
                type = SignalType.CHAT_MEDIA_END,
                profile = profile,
                extra = JSONObject().apply {
                    put("messageId", msgId)
                    put("listenPort", localPort)
                }
            )
            _transferProgress.update { it - msgId }
            repository.updateChatDeliveryStatus(
                msgId,
                if (endOk) ChatDeliveryStatus.SENT else ChatDeliveryStatus.FAILED
            )
        }
    }

    fun cancelMediaTransfer(messageId: String) {
        cancelledTransfers.add(messageId)
        _transferProgress.update { it - messageId }
    }

    // =========================================================================
    // FRIEND REQUESTS, RECOVERY & CALL SIGNALING
    // =========================================================================

    fun triggerRecoveryScan() {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val peers = _discoveredPeers.value.values.toList()
            if (peers.isEmpty()) {
                _toastEvents.tryEmit("No online peers detected on local Wi-Fi yet. Ensure both phones are open on the same Wi-Fi or connect via QR.")
                return@launch
            }
            peers.forEach { peer ->
                sendSignedEnvelope(
                    host = peer.hostAddress,
                    port = peer.port,
                    type = SignalType.RECOVERY_PROBE,
                    profile = profile,
                    extra = JSONObject().apply { put("listenPort", localPort) }
                )
            }
            _toastEvents.tryEmit("Sent encrypted device recovery probe to ${peers.size} online peer(s).")
        }
    }

    fun sendFriendRequest(peer: DiscoveredPeer) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val sent = sendSignedEnvelope(
                host = peer.hostAddress,
                port = peer.port,
                type = SignalType.FRIEND_REQUEST,
                profile = profile,
                extra = JSONObject().apply { put("listenPort", localPort) }
            )
            if (sent) {
                _toastEvents.tryEmit("Friend request sent to ${peer.username}")
            } else {
                _toastEvents.tryEmit("${peer.username} appears offline right now")
            }
        }
    }

    fun acceptFriendRequest(request: IncomingFriendRequest) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            repository.upsertFriend(
                friendDeviceId = request.fromDeviceId,
                username = request.fromUsername,
                peerPublicKeyBase64 = request.fromPublicKeyBase64,
                hostAddress = request.hostAddress,
                port = request.port
            )
            _incomingFriendRequests.update { list ->
                list.filterNot { it.fromDeviceId == request.fromDeviceId }
            }
            sendSignedEnvelope(
                host = request.hostAddress,
                port = request.port,
                type = SignalType.FRIEND_ACCEPT,
                profile = profile,
                extra = JSONObject().apply { put("listenPort", localPort) }
            )
            _toastEvents.tryEmit("Connected with ${request.fromUsername} (E2EE Verified)")
        }
    }

    fun rejectFriendRequest(request: IncomingFriendRequest) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            _incomingFriendRequests.update { list ->
                list.filterNot { it.fromDeviceId == request.fromDeviceId }
            }
            sendSignedEnvelope(
                host = request.hostAddress,
                port = request.port,
                type = SignalType.FRIEND_REJECT,
                profile = profile,
                extra = JSONObject()
            )
        }
    }

    fun sendCallOffer(
        host: String,
        port: Int,
        callId: String,
        callType: CallType,
        offerSdp: String
    ) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.CALL_OFFER,
                profile = profile,
                extra = JSONObject().apply {
                    put("callId", callId)
                    put("callType", callType.name)
                    put("sdp", offerSdp)
                    put("dtlsFp", CryptoManager.extractDtlsFingerprint(offerSdp))
                    put("listenPort", localPort)
                }
            )
        }
    }

    fun sendCallAnswer(host: String, port: Int, callId: String, answerSdp: String) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.CALL_ANSWER,
                profile = profile,
                extra = JSONObject().apply {
                    put("callId", callId)
                    put("sdp", answerSdp)
                    put("dtlsFp", CryptoManager.extractDtlsFingerprint(answerSdp))
                }
            )
        }
    }

    fun sendIceCandidate(host: String, port: Int, callId: String, sdpMid: String, sdpMLineIndex: Int, candidateSdp: String) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.CALL_ICE,
                profile = profile,
                extra = JSONObject().apply {
                    put("callId", callId)
                    put("sdpMid", sdpMid)
                    put("sdpMLineIndex", sdpMLineIndex)
                    put("candidate", candidateSdp)
                }
            )
        }
    }

    fun sendCallEnd(host: String, port: Int, callId: String, rejected: Boolean = false, busy: Boolean = false) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = if (rejected || busy) SignalType.CALL_REJECT else SignalType.CALL_END,
                profile = profile,
                extra = JSONObject().apply {
                    put("callId", callId)
                    put("reason", if (busy) "BUSY" else if (rejected) "REJECTED" else "ENDED")
                }
            )
        }
    }

    private fun sendSignedEnvelope(
        host: String,
        port: Int,
        type: SignalType,
        profile: LocalProfileEntity,
        extra: JSONObject
    ): Boolean {
        return try {
            val payloadStr = extra.toString()
            val canonical = "${type.name}|${profile.deviceId}|${profile.username}|$payloadStr"
            val signature = CryptoManager.signPayload(profile.privateKeyBase64, canonical)
            val envelope = JSONObject().apply {
                put("type", type.name)
                put("deviceId", profile.deviceId)
                put("username", profile.username)
                put("publicKey", profile.publicKeyBase64)
                put("payload", payloadStr)
                put("signature", signature)
            }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), SOCKET_TIMEOUT_MS)
                socket.soTimeout = SOCKET_TIMEOUT_MS
                OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8).use { writer ->
                    writer.write(envelope.toString())
                    writer.write("\n")
                    writer.flush()
                }
            }
            true
        } catch (e: Exception) {
            Log.d(TAG, "Send ${type.name} to $host:$port failed: ${e.message}")
            false
        }
    }

    private suspend fun handleIncomingClient(client: Socket) {
        try {
            client.soTimeout = SOCKET_TIMEOUT_MS
            val remoteHost = client.inetAddress?.hostAddress ?: return
            val line = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8)).readLine()
                ?: return
            client.close()

            val obj = JSONObject(line)
            val typeName = obj.getString("type")
            val type = SignalType.entries.firstOrNull { it.name == typeName } ?: return
            val senderDeviceId = obj.getString("deviceId")
            val senderUsername = obj.getString("username")
            val senderPublicKey = obj.getString("publicKey")
            val payloadStr = obj.getString("payload")
            val signature = obj.getString("signature")

            val canonical = "$typeName|$senderDeviceId|$senderUsername|$payloadStr"
            if (!CryptoManager.verifySignature(senderPublicKey, canonical, signature)) {
                Log.w(TAG, "Dropped forged/unverified signaling packet from $remoteHost")
                return
            }

            val myProfile = repository.getProfileOnce() ?: return
            if (senderDeviceId == myProfile.deviceId) return

            val payload = JSONObject(payloadStr)
            val senderPort = payload.optInt("listenPort", 0)
            val existingFriend = repository.getFriendByDeviceId(senderDeviceId)

            if (existingFriend != null && senderPort > 0) {
                repository.updateFriendEndpoint(senderDeviceId, remoteHost, senderPort)
            }

            when (type) {
                SignalType.HELLO -> {
                    val peerPublic = payload.optBoolean("publicDiscoverable", true)
                    val peerCode = payload.optString("pairCode", "")
                    if (peerPublic || existingFriend != null) {
                        recordDiscoveredPeer(senderDeviceId, senderUsername, senderPublicKey, remoteHost, senderPort, peerPublic, peerCode)
                    }
                    val mySettings = repository.settingsFlow.first()
                    if ((mySettings.publicDiscoverable || existingFriend != null) && senderPort > 0) {
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.HELLO_ACK,
                            profile = myProfile,
                            extra = JSONObject().apply {
                                put("listenPort", localPort)
                                put("publicDiscoverable", mySettings.publicDiscoverable)
                                put("pairCode", _myPairCode.value)
                            }
                        )
                    }
                }

                SignalType.HELLO_ACK -> {
                    val peerPublic = payload.optBoolean("publicDiscoverable", true)
                    val peerCode = payload.optString("pairCode", "")
                    if (peerPublic || existingFriend != null) {
                        recordDiscoveredPeer(senderDeviceId, senderUsername, senderPublicKey, remoteHost, senderPort, peerPublic, peerCode)
                    }
                }

                SignalType.PAIR_HANDSHAKE -> {
                    repository.upsertFriend(
                        friendDeviceId = senderDeviceId,
                        username = senderUsername,
                        peerPublicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )
                    if (senderPort > 0) {
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.PAIR_HANDSHAKE_ACK,
                            profile = myProfile,
                            extra = JSONObject().apply { put("listenPort", localPort) }
                        )
                    }
                    _toastEvents.tryEmit("$senderUsername paired with your device!")
                }

                SignalType.PAIR_HANDSHAKE_ACK -> {
                    repository.upsertFriend(
                        friendDeviceId = senderDeviceId,
                        username = senderUsername,
                        peerPublicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )
                }

                SignalType.FRIEND_REQUEST -> {
                    val mySettings = repository.settingsFlow.first()
                    if (!mySettings.publicDiscoverable && existingFriend == null) {
                        if (senderPort > 0) {
                            sendSignedEnvelope(remoteHost, senderPort, SignalType.FRIEND_REJECT, myProfile, JSONObject())
                        }
                        return
                    }
                    if (existingFriend != null) {
                        if (senderPort > 0) {
                            sendSignedEnvelope(
                                remoteHost,
                                senderPort,
                                SignalType.FRIEND_ACCEPT,
                                myProfile,
                                JSONObject().apply { put("listenPort", localPort) }
                            )
                        }
                        return
                    }
                    val req = IncomingFriendRequest(
                        fromDeviceId = senderDeviceId,
                        fromUsername = senderUsername,
                        fromPublicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )
                    _incomingFriendRequests.update { list ->
                        list.filterNot { it.fromDeviceId == senderDeviceId } + req
                    }
                }

                SignalType.FRIEND_ACCEPT -> {
                    repository.upsertFriend(
                        friendDeviceId = senderDeviceId,
                        username = senderUsername,
                        peerPublicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )
                    _toastEvents.tryEmit("$senderUsername accepted your friend request!")
                }

                SignalType.FRIEND_REJECT -> {
                    _toastEvents.tryEmit("$senderUsername declined your friend request")
                }

                SignalType.ROOM_JOIN -> {
                    val roomCode = payload.optString("roomCode", "")
                    val current = _activeRoom.value ?: return
                    if (current.roomCode != roomCode) return
                    val joiner = RoomParticipant(
                        deviceId = senderDeviceId,
                        username = senderUsername,
                        publicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )
                    val updatedList = (current.participants.filterNot { it.deviceId == senderDeviceId } + joiner)
                    val updatedRoom = current.copy(participants = updatedList)
                    _activeRoom.value = updatedRoom

                    // Also ensure room peer is paired for 1-click Voice/Video call
                    repository.upsertFriend(
                        friendDeviceId = senderDeviceId,
                        username = senderUsername,
                        peerPublicKeyBase64 = senderPublicKey,
                        hostAddress = remoteHost,
                        port = senderPort
                    )

                    if (senderPort > 0) {
                        val rosterArr = JSONArray()
                        updatedList.forEach { p ->
                            rosterArr.put(
                                JSONObject().apply {
                                    put("deviceId", p.deviceId)
                                    put("username", p.username)
                                    put("publicKey", p.publicKeyBase64)
                                    put("host", p.hostAddress)
                                    put("port", p.port)
                                }
                            )
                        }
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.ROOM_ROSTER,
                            profile = myProfile,
                            extra = JSONObject().apply {
                                put("roomCode", roomCode)
                                put("roster", rosterArr)
                            }
                        )
                    }
                }

                SignalType.ROOM_ROSTER -> {
                    val roomCode = payload.optString("roomCode", "")
                    val current = _activeRoom.value ?: return
                    if (current.roomCode != roomCode) return
                    val arr = payload.optJSONArray("roster") ?: return
                    val merged = current.participants.associateBy { it.deviceId }.toMutableMap()
                    for (i in 0 until arr.length()) {
                        val item = arr.getJSONObject(i)
                        val p = RoomParticipant(
                            deviceId = item.getString("deviceId"),
                            username = item.getString("username"),
                            publicKeyBase64 = item.getString("publicKey"),
                            hostAddress = item.getString("host"),
                            port = item.getInt("port")
                        )
                        merged[p.deviceId] = p
                        if (p.deviceId != myProfile.deviceId) {
                            repository.upsertFriend(p.deviceId, p.username, p.publicKeyBase64, p.hostAddress, p.port)
                        }
                    }
                    _activeRoom.value = current.copy(participants = merged.values.toList())
                }

                SignalType.ROOM_LEAVE -> {
                    val roomCode = payload.optString("roomCode", "")
                    _activeRoom.update { cur ->
                        if (cur != null && cur.roomCode == roomCode) {
                            cur.copy(participants = cur.participants.filterNot { it.deviceId == senderDeviceId })
                        } else cur
                    }
                }

                SignalType.TYPING_STATUS -> {
                    val typing = payload.optBoolean("typing", false)
                    _typingPeers.update { current ->
                        if (typing) current + senderDeviceId else current - senderDeviceId
                    }
                    if (typing) {
                        scope.launch {
                            delay(5000L)
                            _typingPeers.update { it - senderDeviceId }
                        }
                    }
                }

                SignalType.CHAT_TEXT -> {
                    val msgId = payload.getString("messageId")
                    val text = payload.getString("text")
                    val isChatCurrentlyOpen = activeOpenChatPeerId == senderDeviceId
                    val entity = ChatMessageEntity(
                        messageId = msgId,
                        peerDeviceId = senderDeviceId,
                        senderDeviceId = senderDeviceId,
                        isOutgoing = false,
                        messageType = ChatMessageType.TEXT.name,
                        textContent = text,
                        deliveryStatus = ChatDeliveryStatus.DELIVERED.name,
                        isUnread = !isChatCurrentlyOpen,
                        createdAt = System.currentTimeMillis()
                    )
                    repository.saveChatMessage(entity)
                    _typingPeers.update { it - senderDeviceId }

                    if (senderPort > 0) {
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.CHAT_DELIVERED,
                            profile = myProfile,
                            extra = JSONObject().apply { put("messageId", msgId) }
                        )
                    }
                    if (!isChatCurrentlyOpen) {
                        CallNotificationManager.showChatMessageNotification(
                            context = context,
                            peerDeviceId = senderDeviceId,
                            peerUsername = existingFriend?.username ?: senderUsername,
                            previewText = text
                        )
                    }
                }

                SignalType.CHAT_DELIVERED -> {
                    val msgId = payload.optString("messageId", "")
                    if (msgId.isNotBlank()) {
                        repository.updateChatDeliveryStatus(msgId, ChatDeliveryStatus.DELIVERED)
                    }
                }

                SignalType.CHAT_MEDIA_START -> {
                    val msgId = payload.getString("messageId")
                    val mType = ChatMessageType.entries.firstOrNull { it.name == payload.optString("messageType") }
                        ?: ChatMessageType.FILE
                    incomingMediaBuffers[msgId] = IncomingMediaBuffer(
                        messageId = msgId,
                        peerDeviceId = senderDeviceId,
                        senderUsername = existingFriend?.username ?: senderUsername,
                        messageType = mType,
                        caption = payload.optString("caption", ""),
                        fileName = payload.optString("fileName", "attachment"),
                        mime = payload.optString("mime", "application/octet-stream"),
                        totalChunks = payload.optInt("totalChunks", 1).coerceAtLeast(1),
                        durationSeconds = payload.optLong("durationSeconds", 0L),
                        isViewOnce = payload.optBoolean("isViewOnce", false)
                    )
                    _transferProgress.update { it + (msgId to 0.05f) }
                }

                SignalType.CHAT_MEDIA_CHUNK -> {
                    val msgId = payload.getString("messageId")
                    val idx = payload.getInt("index")
                    val data = Base64.decode(payload.getString("data"), Base64.NO_WRAP)
                    val buffer = incomingMediaBuffers[msgId] ?: return
                    buffer.chunks[idx] = data
                    val pct = (buffer.chunks.size.toFloat() / buffer.totalChunks.toFloat()).coerceIn(0.05f, 0.98f)
                    _transferProgress.update { it + (msgId to pct) }
                }

                SignalType.CHAT_MEDIA_CANCEL -> {
                    val msgId = payload.optString("messageId", "")
                    incomingMediaBuffers.remove(msgId)
                    _transferProgress.update { it - msgId }
                }

                SignalType.CHAT_MEDIA_END -> {
                    val msgId = payload.getString("messageId")
                    val buffer = incomingMediaBuffers.remove(msgId) ?: return
                    _transferProgress.update { it - msgId }

                    val out = ByteArrayOutputStream()
                    for (i in 0 until buffer.totalChunks) {
                        buffer.chunks[i]?.let { out.write(it) }
                    }
                    val bytes = out.toByteArray()
                    val ext = when (buffer.messageType) {
                        ChatMessageType.IMAGE -> "jpg"
                        ChatMessageType.VIDEO -> "mp4"
                        ChatMessageType.VOICE_NOTE -> "m4a"
                        ChatMessageType.AUDIO -> "mp3"
                        else -> "bin"
                    }
                    val savedFile = ChatMediaStorage.saveBytesToPrivateFile(context, bytes, buffer.fileName, ext)

                    // Optional auto-export to Gallery if user enabled it in Settings (and NOT View-Once!)
                    val mySettings = repository.settingsFlow.first()
                    if (mySettings.saveChatMediaToGallery && !buffer.isViewOnce) {
                        ChatMediaStorage.saveFileToPublicGallery(context, savedFile, buffer.mime)
                    }

                    val isChatCurrentlyOpen = activeOpenChatPeerId == senderDeviceId
                    val entity = ChatMessageEntity(
                        messageId = msgId,
                        peerDeviceId = senderDeviceId,
                        senderDeviceId = senderDeviceId,
                        isOutgoing = false,
                        messageType = buffer.messageType.name,
                        textContent = buffer.caption,
                        mediaPath = savedFile.absolutePath,
                        mediaMime = buffer.mime,
                        fileName = buffer.fileName,
                        fileSizeBytes = savedFile.length(),
                        durationSeconds = buffer.durationSeconds,
                        isViewOnce = buffer.isViewOnce,
                        deliveryStatus = ChatDeliveryStatus.DELIVERED.name,
                        isUnread = !isChatCurrentlyOpen,
                        createdAt = System.currentTimeMillis()
                    )
                    repository.saveChatMessage(entity)

                    if (senderPort > 0) {
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.CHAT_DELIVERED,
                            profile = myProfile,
                            extra = JSONObject().apply { put("messageId", msgId) }
                        )
                    }
                    if (!isChatCurrentlyOpen) {
                        val label = when {
                            buffer.isViewOnce -> "View-once media"
                            buffer.messageType == ChatMessageType.IMAGE -> "Photo"
                            buffer.messageType == ChatMessageType.VIDEO -> "Video"
                            buffer.messageType == ChatMessageType.VOICE_NOTE -> "Voice message"
                            buffer.messageType == ChatMessageType.AUDIO -> "Audio"
                            else -> "File: ${buffer.fileName}"
                        }
                        CallNotificationManager.showChatMessageNotification(
                            context = context,
                            peerDeviceId = senderDeviceId,
                            peerUsername = buffer.senderUsername,
                            previewText = label
                        )
                    }
                }

                SignalType.RECOVERY_PROBE -> {
                    val rawBundle = repository.buildRecoveryBundleIfMatched(
                        probeDeviceId = senderDeviceId,
                        probeUsername = senderUsername,
                        probeNewPublicKey = senderPublicKey
                    ) ?: return
                    if (senderPort > 0) {
                        val encryptedBundle = CryptoManager.encryptForPeer(
                            myPrivateKeyBase64 = myProfile.privateKeyBase64,
                            peerPublicKeyBase64 = senderPublicKey,
                            plaintext = rawBundle,
                            aad = "pulsecall-recovery"
                        )
                        sendSignedEnvelope(
                            host = remoteHost,
                            port = senderPort,
                            type = SignalType.RECOVERY_BUNDLE,
                            profile = myProfile,
                            extra = JSONObject().apply {
                                put("ciphertext", encryptedBundle)
                                put("listenPort", localPort)
                            }
                        )
                    }
                }

                SignalType.RECOVERY_BUNDLE -> {
                    val ciphertext = payload.optString("ciphertext", "")
                    if (ciphertext.isBlank()) return
                    val plaintext = CryptoManager.decryptFromPeer(
                        myPrivateKeyBase64 = myProfile.privateKeyBase64,
                        peerPublicKeyBase64 = senderPublicKey,
                        encodedCiphertext = ciphertext,
                        aad = "pulsecall-recovery"
                    ) ?: return
                    val restored = repository.ingestRecoveryBundle(plaintext, remoteHost, senderPort)
                    if (restored != null) {
                        val (friendName, callCount) = restored
                        _toastEvents.tryEmit("Recovered friendship with $friendName and $callCount call record(s)!")
                    }
                }

                SignalType.CALL_OFFER -> {
                    if (existingFriend == null) {
                        if (senderPort > 0) {
                            sendSignedEnvelope(
                                remoteHost,
                                senderPort,
                                SignalType.CALL_REJECT,
                                myProfile,
                                JSONObject().apply {
                                    put("callId", payload.optString("callId"))
                                    put("reason", "REJECTED")
                                }
                            )
                        }
                        return
                    }
                    if (existingFriend.publicKeyBase64.isNotBlank() &&
                        existingFriend.publicKeyBase64 != senderPublicKey
                    ) {
                        Log.w(TAG, "Rejected call offer: public key mismatch for ${existingFriend.username}")
                        return
                    }
                    val callId = payload.getString("callId")
                    val callType = CallType.entries.firstOrNull { it.name == payload.optString("callType") }
                        ?: CallType.VIDEO
                    val sdp = payload.getString("sdp")
                    val dtlsFp = payload.optString("dtlsFp", CryptoManager.extractDtlsFingerprint(sdp))
                    _incomingCallOffers.tryEmit(
                        IncomingLanCallOffer(
                            callId = callId,
                            callType = callType,
                            callerDeviceId = senderDeviceId,
                            callerUsername = existingFriend.username,
                            callerPublicKeyBase64 = senderPublicKey,
                            callerHost = remoteHost,
                            callerPort = senderPort,
                            offerSdp = sdp,
                            dtlsFingerprint = dtlsFp
                        )
                    )
                }

                SignalType.CALL_ANSWER -> {
                    val callId = payload.getString("callId")
                    val sdp = payload.getString("sdp")
                    _remoteCallAnswers.tryEmit(callId to sdp)
                }

                SignalType.CALL_ICE -> {
                    val callId = payload.getString("callId")
                    val sdpMid = payload.getString("sdpMid")
                    val sdpMLineIndex = payload.getInt("sdpMLineIndex")
                    val candidate = payload.getString("candidate")
                    _remoteIceCandidates.tryEmit(Triple("$callId|$sdpMid", candidate, sdpMLineIndex))
                }

                SignalType.CALL_REJECT -> {
                    val reason = payload.optString("reason", "REJECTED")
                    _remoteCallEnded.tryEmit(payload.optString("callId") to reason)
                }

                SignalType.CALL_END -> {
                    _remoteCallEnded.tryEmit(payload.optString("callId") to "ENDED")
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Failed to process incoming packet: ${e.message}")
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun recordDiscoveredPeer(
        deviceId: String,
        username: String,
        publicKey: String,
        host: String,
        port: Int,
        publicDiscoverable: Boolean,
        pairCode: String
    ) {
        if (port <= 0) return
        _discoveredPeers.update { current ->
            current + (deviceId to DiscoveredPeer(
                deviceId = deviceId,
                username = username,
                publicKeyBase64 = publicKey,
                hostAddress = host,
                port = port,
                publicDiscoverable = publicDiscoverable,
                pairCode = pairCode,
                lastSeenAt = System.currentTimeMillis()
            ))
        }
    }
}
