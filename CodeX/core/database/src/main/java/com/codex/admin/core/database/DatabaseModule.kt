package com.codex.admin.core.database

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCodeXDatabase(
        @ApplicationContext context: Context,
    ): CodeXDatabase = Room.databaseBuilder(
        context,
        CodeXDatabase::class.java,
        CodeXDatabase.DATABASE_NAME,
    ).build()

    @Provides
    fun provideAdminAuthDao(database: CodeXDatabase): AdminAuthDao =
        database.adminAuthDao()

    @Provides
    fun providePairedDeviceDao(database: CodeXDatabase): PairedDeviceDao =
        database.pairedDeviceDao()

    @Provides
    fun provideSessionLogDao(database: CodeXDatabase): SessionLogDao =
        database.sessionLogDao()
}
