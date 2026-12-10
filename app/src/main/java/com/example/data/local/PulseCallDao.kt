package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PulseCallDao {

    // --- Local Profile ---
    @Query("SELECT * FROM local_profile WHERE id = 1 LIMIT 1")
    fun observeProfile(): Flow<LocalProfileEntity?>

    @Query("SELECT * FROM local_profile WHERE id = 1 LIMIT 1")
    suspend fun getProfileOnce(): LocalProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProfile(profile: LocalProfileEntity)

    // --- Friends ---
    @Query("SELECT * FROM friends ORDER BY lastSeenAt DESC, username ASC")
    fun observeFriends(): Flow<List<FriendEntity>>

    @Query("SELECT * FROM friends")
    suspend fun getFriendsOnce(): List<FriendEntity>

    @Query("SELECT * FROM friends WHERE friendDeviceId = :deviceId LIMIT 1")
    suspend fun getFriendByDeviceId(deviceId: String): FriendEntity?

    @Query("SELECT * FROM friends WHERE LOWER(username) = LOWER(:username) LIMIT 1")
    suspend fun getFriendByUsername(username: String): FriendEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFriend(friend: FriendEntity)

    @Query("UPDATE friends SET lastHostAddress = :host, lastPort = :port, lastSeenAt = :seenAt WHERE friendDeviceId = :deviceId")
    suspend fun updateFriendEndpoint(deviceId: String, host: String, port: Int, seenAt: Long)

    @Query("UPDATE friends SET publicKeyBase64 = :publicKey, safetyCode = :safetyCode, lastSeenAt = :seenAt WHERE friendDeviceId = :deviceId")
    suspend fun updateFriendKey(deviceId: String, publicKey: String, safetyCode: String, seenAt: Long)

    @Query("DELETE FROM friends WHERE friendDeviceId = :deviceId")
    suspend fun deleteFriend(deviceId: String)

    // --- Call History ---
    @Query("SELECT * FROM call_records ORDER BY startedAt DESC")
    fun observeCallHistory(): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_records WHERE friendDeviceId = :friendDeviceId ORDER BY startedAt DESC")
    suspend fun getCallHistoryForFriend(friendDeviceId: String): List<CallRecordEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCallRecordIfAbsent(record: CallRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCallRecord(record: CallRecordEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCallRecords(records: List<CallRecordEntity>)

    @Query("DELETE FROM call_records WHERE friendDeviceId = :friendDeviceId")
    suspend fun deleteCallsForFriend(friendDeviceId: String)
}
