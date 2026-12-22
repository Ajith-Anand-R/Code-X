package com.ctrl.client.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        LocalDeviceEntity::class,
        AdminPairingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class CtrlDatabase : RoomDatabase() {
    abstract fun registrationDao(): RegistrationDao
}
