package com.secretarrow.fl.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.secretarrow.fl.core.crypto.CryptoVault
import com.secretarrow.fl.core.crypto.KeystoreVault
import com.secretarrow.fl.core.data.repo.AiRepository
import com.secretarrow.fl.core.data.repo.AirdropRepository
import com.secretarrow.fl.core.data.repo.SettingsRepository
import com.secretarrow.fl.core.data.repo.StatsRepository
import com.secretarrow.fl.core.data.repo.WalletRepository
import com.secretarrow.fl.core.notifications.Notifier
import com.secretarrow.fl.core.rust.FlCoreBridge
import com.secretarrow.fl.core.rust.RustFlCoreBridge
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private const val DATASTORE_NAME = "fl_settings"

@Module
@InstallIn(SingletonComponent::class)
object DataStoreModule {
    @Provides
    @Singleton
    fun provideDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> =
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile(DATASTORE_NAME) },
        )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BindsModule {
    @Binds
    @Singleton
    abstract fun bindFlCoreBridge(impl: RustFlCoreBridge): FlCoreBridge

    @Binds
    @Singleton
    abstract fun bindCryptoVault(impl: KeystoreVault): CryptoVault

    @Binds
    @Singleton
    abstract fun bindWalletRepository(impl: com.secretarrow.fl.core.data.repo.WalletRepositoryImpl): WalletRepository

    @Binds
    @Singleton
    abstract fun bindAirdropRepository(impl: com.secretarrow.fl.core.data.repo.AirdropRepositoryImpl): AirdropRepository

    @Binds
    @Singleton
    abstract fun bindStatsRepository(impl: com.secretarrow.fl.core.data.repo.StatsRepositoryImpl): StatsRepository

    @Binds
    @Singleton
    abstract fun bindAiRepository(impl: com.secretarrow.fl.core.data.repo.AiRepositoryImpl): AiRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: com.secretarrow.fl.core.data.repo.SettingsRepositoryImpl): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindNotifier(impl: com.secretarrow.fl.core.notifications.SystemNotifier): Notifier
}
