package com.ctrl.client.feature.session_management.di

import com.ctrl.client.feature.session_management.AndroidMediaProjectionServiceController
import com.ctrl.client.feature.session_management.CaptureSessionController
import com.ctrl.client.feature.session_management.MediaProjectionServiceController
import com.ctrl.client.feature.session_management.PersistentVirtualDisplayAdapter
import com.ctrl.client.feature.session_management.StreamSenderController
import com.ctrl.client.feature.session_management.WebRtcSenderAdapter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SessionManagementModule {

    @Binds
    @Singleton
    abstract fun bindMediaProjectionServiceController(
        impl: AndroidMediaProjectionServiceController,
    ): MediaProjectionServiceController

    @Binds
    @Singleton
    abstract fun bindCaptureSessionController(
        impl: PersistentVirtualDisplayAdapter,
    ): CaptureSessionController

    @Binds
    @Singleton
    abstract fun bindStreamSenderController(
        impl: WebRtcSenderAdapter,
    ): StreamSenderController
}
