package com.ctrl.client.feature.local_connection

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class LocalConnectionModule {

    @Binds
    @Singleton
    abstract fun bindAdminDiscoverer(impl: NsdAdminDiscoverer): AdminDiscoverer

    @Binds
    @Singleton
    abstract fun bindCtrlSignalingClient(impl: CtrlWebSocketClient): CtrlSignalingClient

    companion object {
        @Provides
        @Singleton
        fun provideBaseOkHttpClient(): OkHttpClient = OkHttpClient.Builder().build()
    }
}
