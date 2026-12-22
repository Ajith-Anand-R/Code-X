package com.codex.admin.feature.local_server.di

import com.codex.admin.feature.local_server.data.repository.RoomPairedDeviceStore
import com.codex.admin.feature.local_server.domain.repository.PairedDeviceStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class LocalServerModule {

    @Binds
    @Singleton
    abstract fun bindPairedDeviceStore(impl: RoomPairedDeviceStore): PairedDeviceStore
}
