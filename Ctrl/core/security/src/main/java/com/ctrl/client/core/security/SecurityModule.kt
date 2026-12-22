package com.ctrl.client.core.security

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SecurityModule {

    @Provides
    @Singleton
    fun provideKeystoreCryptoManager(): KeystoreCryptoManager = KeystoreCryptoManager()

    @Provides
    @Singleton
    fun provideSecretCryptoManager(impl: KeystoreCryptoManager): SecretCryptoManager = impl

    @Provides
    @Singleton
    fun providePinnedTlsSocketFactory(): PinnedTlsSocketFactory = PinnedTlsSocketFactory()

    @Provides
    @Singleton
    fun provideHmacSigner(): HmacSigner = HmacSigner()
}
