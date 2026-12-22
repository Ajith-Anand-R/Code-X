package com.ctrl.client.core.database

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
    fun provideCtrlDatabase(
        @ApplicationContext context: Context,
    ): CtrlDatabase =
        Room.databaseBuilder(
            context,
            CtrlDatabase::class.java,
            "ctrl.db",
        ).build()

    @Provides
    fun provideRegistrationDao(database: CtrlDatabase): RegistrationDao =
        database.registrationDao()
}
