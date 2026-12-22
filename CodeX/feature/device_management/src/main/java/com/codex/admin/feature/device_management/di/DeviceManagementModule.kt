package com.codex.admin.feature.device_management.di

import android.graphics.Bitmap
import com.codex.admin.feature.device_management.data.DeviceManagementRepositoryImpl
import com.codex.admin.feature.device_management.domain.repository.DeviceManagementRepository
import com.codex.admin.feature.device_management.domain.usecase.QrBitmapRenderer
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceManagementModule {

    @Binds
    @Singleton
    abstract fun bindDeviceManagementRepository(
        impl: DeviceManagementRepositoryImpl
    ): DeviceManagementRepository

    companion object {
        @Provides
        @Singleton
        fun provideQrBitmapRenderer(): QrBitmapRenderer = QrBitmapRenderer { matrix ->
            Bitmap.createBitmap(matrix.pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        }

        @Provides
        @Singleton
        fun provideDeviceClock(): DeviceClock = DeviceClock { System.currentTimeMillis() }
    }
}

fun interface DeviceClock {
    fun nowEpochMs(): Long
}
