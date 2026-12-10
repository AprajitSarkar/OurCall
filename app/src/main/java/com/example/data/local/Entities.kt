package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class CallType {
    AUDIO,
    VIDEO
}

enum class CallDirection {
    INCOMING,
    OUTGOING
}

enum class CallStatus {
    COMPLETED,
    MISSED,
    DECLINED
}

/**
 * Single-row table holding this phone's local identity & E2EE cryptographic keypair.
 * Stored 100% on-device; never uploaded to any server.
 */
@Entity(tableName = "local_profile")
data class LocalProfileEntity(
    @PrimaryKey val id: Int = 1,
    val deviceId: String,
    val username: String,
    val publicKeyBase64: String,
    val privateKeyBase64: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Accepted friends stored strictly on each device with pinned cryptographic identity keys.
 */
@Entity(tableName = "friends")
data class FriendEntity(
    @PrimaryKey val friendDeviceId: String,
    val username: String,
    val publicKeyBase64: String,
    val safetyCode: String,
    val lastHostAddress: String? = null,
    val lastPort: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis()
)

/**
 * Call history records shared identically between the two participating devices via P2P sync.
 */
@Entity(tableName = "call_records")
data class CallRecordEntity(
    @PrimaryKey val callId: String,
    val friendDeviceId: String,
    val friendUsername: String,
    val callType: String, // CallType.name
    val direction: String, // CallDirection.name
    val status: String, // CallStatus.name
    val startedAt: Long,
    val durationSeconds: Long = 0L
)
