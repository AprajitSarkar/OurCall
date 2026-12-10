package com.example.p2p

import com.example.data.local.CallType

data class DiscoveredPeer(
    val deviceId: String,
    val username: String,
    val publicKeyBase64: String,
    val hostAddress: String,
    val port: Int,
    val publicDiscoverable: Boolean,
    val lastSeenAt: Long = System.currentTimeMillis()
)

data class IncomingFriendRequest(
    val fromDeviceId: String,
    val fromUsername: String,
    val fromPublicKeyBase64: String,
    val hostAddress: String,
    val port: Int,
    val receivedAt: Long = System.currentTimeMillis()
)

enum class SignalType {
    HELLO,
    HELLO_ACK,
    FRIEND_REQUEST,
    FRIEND_ACCEPT,
    FRIEND_REJECT,
    RECOVERY_PROBE,
    RECOVERY_BUNDLE,
    CALL_OFFER,
    CALL_ANSWER,
    CALL_ICE,
    CALL_REJECT,
    CALL_END
}

enum class InviteKind {
    OFFER,
    ANSWER
}

data class ServerlessInvitePayload(
    val kind: InviteKind,
    val callId: String,
    val callType: CallType,
    val deviceId: String,
    val username: String,
    val publicKeyBase64: String,
    val sdp: String,
    val dtlsFingerprint: String,
    val signature: String
)

data class IncomingLanCallOffer(
    val callId: String,
    val callType: CallType,
    val callerDeviceId: String,
    val callerUsername: String,
    val callerPublicKeyBase64: String,
    val callerHost: String,
    val callerPort: Int,
    val offerSdp: String,
    val dtlsFingerprint: String
)
