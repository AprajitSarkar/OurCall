package com.example.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.example.crypto.CryptoManager
import com.example.data.PulseCallRepository
import com.example.data.local.CallType
import com.example.data.local.LocalProfileEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/**
 * 100% Serverless Local Wi-Fi / Hotspot Peer Discovery & Direct Signed TCP Signaling.
 *
 * - Advertises "_pulsecall._tcp." via Android NsdManager (mDNS) so devices on the same Wi-Fi
 *   or mobile hotspot detect each other immediately without any internet server.
 * - Runs a lightweight local TCP ServerSocket for cryptographically signed JSON envelopes
 *   (HELLO, FRIEND_REQUEST, FRIEND_ACCEPT, RECOVERY_PROBE, CALL_OFFER, CALL_ANSWER, CALL_ICE).
 * - Automatically performs same-device recovery when a reinstalled phone announces its
 *   unchanged Android deviceId + previous username to an online friend.
 */
class LocalNetworkSignaling(
    private val context: Context,
    private val repository: PulseCallRepository
) {
    companion object {
        private const val TAG = "LocalNetSignaling"
        private const val SERVICE_TYPE = "_pulsecall._tcp."
        private const val SOCKET_TIMEOUT_MS = 4500
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var multicastLock: WifiManager.MulticastLock? = null
    private var serverSocket: ServerSocket? = null
    private var localPort: Int = 0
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
            multicastLock = wifiManager?.createMulticastLock("pulsecall_mdns")?.apply {
                setReferenceCounted(true)
                acquire()
            }
            val socket = ServerSocket(0)
            serverSocket = socket
            localPort = socket.localPort
            isRunning = true
            _isLocalActive.value = true

            // Accept incoming signed peer connections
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
            // Also proactively ping any previously saved friends on their last known LAN endpoint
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
            serviceName = "PulseCall_${deviceHash.take(10)}"
            serviceType = SERVICE_TYPE
            port = localPort
            setAttribute("h", deviceHash)
            setAttribute("p", if (publicDiscoverable) "1" else "0")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
                Log.d(TAG, "NSD registered: ${info.serviceName} on port $localPort")
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "registerService error: ${e.message}")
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
                val lostPrefix = service.serviceName.removePrefix("PulseCall_")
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
        } catch (e: Exception) {
            Log.w(TAG, "discoverServices error: ${e.message}")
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
                            if (info.port > 0) {
                                onResolvedHost(host, info.port)
                            }
                            try {
                                manager.unregisterServiceInfoCallback(this)
                            } catch (_: Exception) {
                            }
                        }
                        override fun onServiceLost() {}
                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "registerServiceInfoCallback failed: ${e.message}")
            }
        } else {
            try {
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress ?: return
                        if (info.port > 0) {
                            onResolvedHost(host, info.port)
                        }
                    }
                })
            } catch (e: Exception) {
                Log.w(TAG, "resolveService failed: ${e.message}")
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
                }
            )
            // Automatically probe for same-device reinstall recovery
            sendSignedEnvelope(
                host = host,
                port = port,
                type = SignalType.RECOVERY_PROBE,
                profile = profile,
                extra = JSONObject().apply {
                    put("listenPort", localPort)
                }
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
                        }
                    )
                }
            }
        }
    }

    fun triggerRecoveryScan() {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            val peers = _discoveredPeers.value.values.toList()
            if (peers.isEmpty()) {
                _toastEvents.tryEmit("No online peers detected on local Wi-Fi yet. Ensure both phones are open on the same Wi-Fi or connect via QR Invite.")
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

    fun sendCallEnd(host: String, port: Int, callId: String, rejected: Boolean = false) {
        scope.launch {
            val profile = repository.getProfileOnce() ?: return@launch
            sendSignedEnvelope(
                host = host,
                port = port,
                type = if (rejected) SignalType.CALL_REJECT else SignalType.CALL_END,
                profile = profile,
                extra = JSONObject().apply { put("callId", callId) }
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

            // Mandatory cryptographic verification on EVERY incoming message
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
                    if (peerPublic || existingFriend != null) {
                        recordDiscoveredPeer(senderDeviceId, senderUsername, senderPublicKey, remoteHost, senderPort, peerPublic)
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
                            }
                        )
                    }
                }

                SignalType.HELLO_ACK -> {
                    val peerPublic = payload.optBoolean("publicDiscoverable", true)
                    if (peerPublic || existingFriend != null) {
                        recordDiscoveredPeer(senderDeviceId, senderUsername, senderPublicKey, remoteHost, senderPort, peerPublic)
                    }
                }

                SignalType.FRIEND_REQUEST -> {
                    val mySettings = repository.settingsFlow.first()
                    if (!mySettings.publicDiscoverable && existingFriend == null) {
                        // Respect "Friends Only / Invite-Only" privacy setting
                        if (senderPort > 0) {
                            sendSignedEnvelope(remoteHost, senderPort, SignalType.FRIEND_REJECT, myProfile, JSONObject())
                        }
                        return
                    }
                    if (existingFriend != null) {
                        // Already friends — auto-accept & sync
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
                        (list.filterNot { it.fromDeviceId == senderDeviceId } + req)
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

                SignalType.RECOVERY_PROBE -> {
                    // If this phone recognizes the reinstalled device by BOTH deviceId & username,
                    // encrypt the shared call history bundle with ECDH + AES-256-GCM and send it back!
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
                    // Enforce strict 1-to-1 friend authentication: only verified friends can ring this phone
                    if (existingFriend == null) {
                        if (senderPort > 0) {
                            sendSignedEnvelope(
                                remoteHost,
                                senderPort,
                                SignalType.CALL_REJECT,
                                myProfile,
                                JSONObject().apply { put("callId", payload.optString("callId")) }
                            )
                        }
                        return
                    }
                    // Verify pinned public key matches (blocks third-party impersonation)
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
                    _remoteCallEnded.tryEmit(payload.optString("callId") to "REJECTED")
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
        publicDiscoverable: Boolean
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
                lastSeenAt = System.currentTimeMillis()
            ))
        }
    }
}
