package com.codex.admin.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AdminCredentialEntity::class,
        PairedDeviceEntity::class,
        SessionLogEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class CodeXDatabase : RoomDatabase() {
    abstract fun adminAuthDao(): AdminAuthDao
    abstract fun pairedDeviceDao(): PairedDeviceDao
    abstract fun sessionLogDao(): SessionLogDao

    companion object {
        const val DATABASE_NAME = "codex_admin.db"
    }
}
