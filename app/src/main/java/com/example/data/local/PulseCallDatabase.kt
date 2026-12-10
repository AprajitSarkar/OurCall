package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        LocalProfileEntity::class,
        FriendEntity::class,
        CallRecordEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class PulseCallDatabase : RoomDatabase() {
    abstract fun pulseCallDao(): PulseCallDao

    companion object {
        @Volatile
        private var INSTANCE: PulseCallDatabase? = null

        fun getInstance(context: Context): PulseCallDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PulseCallDatabase::class.java,
                    "pulsecall_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
