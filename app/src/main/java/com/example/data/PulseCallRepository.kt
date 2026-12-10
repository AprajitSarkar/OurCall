package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import com.example.crypto.CryptoManager
import com.example.data.local.CallDirection
import com.example.data.local.CallRecordEntity
import com.example.data.local.CallStatus
import com.example.data.local.CallType
import com.example.data.local.FriendEntity
import com.example.data.local.LocalProfileEntity
import com.example.data.local.PulseCallDao
import com.example.data.local.SettingsDataStore
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.data.local.VideoQualityPreset
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Single source of truth for strictly on-device user identity, pinned-key friends,
 * call logs, and encrypted peer-to-peer recovery payloads.
 */
class PulseCallRepository(
    private val context: Context,
    private val dao: PulseCallDao,
    private val settingsStore: SettingsDataStore
) {
    val profileFlow: Flow<LocalProfileEntity?> = dao.observeProfile()
    val friendsFlow: Flow<List<FriendEntity>> = dao.observeFriends()
    val callHistoryFlow: Flow<List<CallRecordEntity>> = dao.observeCallHistory()
    val settingsFlow: Flow<UserSettings> = settingsStore.settingsFlow

    @SuppressLint("HardwareIds")
    fun getPersistentDeviceId(): String {
        val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        return if (!raw.isNullOrBlank()) {
            raw
        } else {
            // Safe fallback for unit test environments where ANDROID_ID may be null
            "device-${UUID.nameUUIDFromBytes(context.packageName.toByteArray())}"
        }
    }

    suspend fun getProfileOnce(): LocalProfileEntity? = dao.getProfileOnce()

    suspend fun createOrUpdateProfile(username: String): LocalProfileEntity {
        val trimmed = username.trim()
        val existing = dao.getProfileOnce()
        val deviceId = existing?.deviceId ?: getPersistentDeviceId()
        val keys = if (existing != null && existing.publicKeyBase64.isNotBlank()) {
            CryptoManager.EncodedKeyPair(existing.publicKeyBase64, existing.privateKeyBase64)
        } else {
            CryptoManager.generateIdentityKeyPair()
        }
        val entity = LocalProfileEntity(
            id = 1,
            deviceId = deviceId,
            username = trimmed,
            publicKeyBase64 = keys.publicKeyBase64,
            privateKeyBase64 = keys.privateKeyBase64,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        dao.saveProfile(entity)
        return entity
    }

    suspend fun upsertFriend(
        friendDeviceId: String,
        username: String,
        peerPublicKeyBase64: String,
        hostAddress: String? = null,
        port: Int = 0
    ): FriendEntity {
        val myProfile = dao.getProfileOnce()
        val existing = dao.getFriendByDeviceId(friendDeviceId)
        val safetyCode = if (myProfile != null && peerPublicKeyBase64.isNotBlank()) {
            CryptoManager.computeSafetyCode(myProfile.publicKeyBase64, peerPublicKeyBase64)
        } else {
            existing?.safetyCode ?: ""
        }
        val friend = FriendEntity(
            friendDeviceId = friendDeviceId,
            username = username,
            publicKeyBase64 = peerPublicKeyBase64.ifBlank { existing?.publicKeyBase64.orEmpty() },
            safetyCode = safetyCode,
            lastHostAddress = hostAddress ?: existing?.lastHostAddress,
            lastPort = if (port > 0) port else (existing?.lastPort ?: 0),
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
            lastSeenAt = System.currentTimeMillis()
        )
        dao.upsertFriend(friend)
        return friend
    }

    suspend fun getFriendByDeviceId(deviceId: String): FriendEntity? = dao.getFriendByDeviceId(deviceId)

    suspend fun getFriendsOnce(): List<FriendEntity> = dao.getFriendsOnce()

    suspend fun updateFriendEndpoint(deviceId: String, host: String, port: Int) {
        dao.updateFriendEndpoint(deviceId, host, port, System.currentTimeMillis())
    }

    suspend fun removeFriend(deviceId: String) {
        dao.deleteFriend(deviceId)
        dao.deleteCallsForFriend(deviceId)
    }

    suspend fun saveCallRecord(record: CallRecordEntity) {
        dao.upsertCallRecord(record)
    }

    suspend fun recordCall(
        callId: String,
        friendDeviceId: String,
        friendUsername: String,
        callType: CallType,
        direction: CallDirection,
        status: CallStatus,
        startedAt: Long,
        durationSeconds: Long
    ): CallRecordEntity {
        val entity = CallRecordEntity(
            callId = callId,
            friendDeviceId = friendDeviceId,
            friendUsername = friendUsername,
            callType = callType.name,
            direction = direction.name,
            status = status.name,
            startedAt = startedAt,
            durationSeconds = durationSeconds
        )
        dao.upsertCallRecord(entity)
        return entity
    }

    /**
     * Checks if a reconnecting/reinstalled peer matches an existing local friend by BOTH
     * deviceId and username (case-insensitive). If matched, updates the friend's fresh public key
     * and returns a serialized JSON recovery bundle of their shared call history (with call
     * directions inverted for the remote peer's perspective!).
     */
    suspend fun buildRecoveryBundleIfMatched(
        probeDeviceId: String,
        probeUsername: String,
        probeNewPublicKey: String
    ): String? {
        val myProfile = dao.getProfileOnce() ?: return null
        val friend = dao.getFriendByDeviceId(probeDeviceId) ?: return null
        if (!friend.username.equals(probeUsername, ignoreCase = true)) return null

        // Update friend's pinned public key after reinstall on the verified same device
        if (probeNewPublicKey.isNotBlank() && probeNewPublicKey != friend.publicKeyBase64) {
            val updatedSafety = CryptoManager.computeSafetyCode(
                myProfile.publicKeyBase64,
                probeNewPublicKey
            )
            dao.updateFriendKey(
                deviceId = friend.friendDeviceId,
                publicKey = probeNewPublicKey,
                safetyCode = updatedSafety,
                seenAt = System.currentTimeMillis()
            )
        }

        val calls = dao.getCallHistoryForFriend(probeDeviceId)
        val callsArray = JSONArray()
        calls.forEach { call ->
            // Invert direction so the recovering peer sees their own INCOMING/OUTGOING history
            val peerDirection = if (call.direction == CallDirection.OUTGOING.name) {
                CallDirection.INCOMING.name
            } else {
                CallDirection.OUTGOING.name
            }
            callsArray.put(
                JSONObject().apply {
                    put("callId", call.callId)
                    put("callType", call.callType)
                    put("direction", peerDirection)
                    put("status", call.status)
                    put("startedAt", call.startedAt)
                    put("durationSeconds", call.durationSeconds)
                }
            )
        }

        return JSONObject().apply {
            put("senderDeviceId", myProfile.deviceId)
            put("senderUsername", myProfile.username)
            put("senderPublicKey", myProfile.publicKeyBase64)
            put("addedAt", friend.addedAt)
            put("calls", callsArray)
        }.toString()
    }

    /**
     * Ingests a peer-sent recovery payload after reinstall, restoring the friend entry and
     * merging all shared call records idempotently by callId.
     * Returns the number of call records restored.
     */
    suspend fun ingestRecoveryBundle(
        bundleJson: String,
        hostAddress: String? = null,
        port: Int = 0
    ): Pair<String, Int>? {
        return try {
            val obj = JSONObject(bundleJson)
            val senderDeviceId = obj.getString("senderDeviceId")
            val senderUsername = obj.getString("senderUsername")
            val senderPublicKey = obj.optString("senderPublicKey", "")
            upsertFriend(
                friendDeviceId = senderDeviceId,
                username = senderUsername,
                peerPublicKeyBase64 = senderPublicKey,
                hostAddress = hostAddress,
                port = port
            )
            val callsArray = obj.optJSONArray("calls") ?: JSONArray()
            val records = mutableListOf<CallRecordEntity>()
            for (i in 0 until callsArray.length()) {
                val c = callsArray.getJSONObject(i)
                records.add(
                    CallRecordEntity(
                        callId = c.getString("callId"),
                        friendDeviceId = senderDeviceId,
                        friendUsername = senderUsername,
                        callType = c.optString("callType", CallType.VIDEO.name),
                        direction = c.optString("direction", CallDirection.INCOMING.name),
                        status = c.optString("status", CallStatus.COMPLETED.name),
                        startedAt = c.optLong("startedAt", System.currentTimeMillis()),
                        durationSeconds = c.optLong("durationSeconds", 0L)
                    )
                )
            }
            if (records.isNotEmpty()) {
                dao.insertCallRecords(records)
            }
            senderUsername to records.size
        } catch (_: Exception) {
            null
        }
    }

    // --- Settings delegates ---
    suspend fun setPublicDiscoverable(enabled: Boolean) = settingsStore.setPublicDiscoverable(enabled)
    suspend fun setSecureScreenEnabled(enabled: Boolean) = settingsStore.setSecureScreenEnabled(enabled)
    suspend fun setNoiseSuppressionEnabled(enabled: Boolean) = settingsStore.setNoiseSuppressionEnabled(enabled)
    suspend fun setThemeMode(mode: ThemeMode) = settingsStore.setThemeMode(mode)
    suspend fun setVideoQualityPreset(preset: VideoQualityPreset) = settingsStore.setVideoQualityPreset(preset)
}
