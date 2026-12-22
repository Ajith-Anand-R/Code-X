package com.codex.admin.feature.authentication.di

import com.codex.admin.feature.authentication.data.AuthClock
import com.codex.admin.feature.authentication.data.AuthRepositoryImpl
import com.codex.admin.feature.authentication.domain.repository.AuthRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: AuthRepositoryImpl): AuthRepository

    companion object {
        @Provides
        @Singleton
        fun provideAuthClock(): AuthClock = AuthClock { System.currentTimeMillis() }
    }
}
