package com.ctrl.client.feature.device_registration.di

import com.ctrl.client.feature.device_registration.data.RoomRegistrationRepository
import com.ctrl.client.feature.device_registration.domain.AndroidDeviceInfoProvider
import com.ctrl.client.feature.device_registration.domain.DeviceInfoProvider
import com.ctrl.client.feature.device_registration.domain.RegistrationRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DeviceRegistrationModule {

    @Binds
    @Singleton
    abstract fun bindDeviceInfoProvider(impl: AndroidDeviceInfoProvider): DeviceInfoProvider

    @Binds
    @Singleton
    abstract fun bindRegistrationRepository(impl: RoomRegistrationRepository): RegistrationRepository
}
