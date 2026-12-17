package com.codily.payhook.di

import com.codily.payhook.data.qr.MerchantProfileRepository
import com.codily.payhook.data.repository.DefaultAppUpdateRepository
import com.codily.payhook.data.repository.DefaultEcosystemCoordinator
import com.codily.payhook.data.repository.FirebaseAuthRepository
import com.codily.payhook.data.repository.FirebaseDeviceRepository
import com.codily.payhook.data.repository.FirebasePairingRepository
import com.codily.payhook.data.repository.FirebaseSharedQrRepository
import com.codily.payhook.data.repository.FirebaseSharedTransactionRepository
import com.codily.payhook.data.repository.LocalTransactionRepository
import com.codily.payhook.data.repository.SecurePreferencesRepository
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.qr.QrGenerationRepository
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import com.codily.payhook.domain.update.AppUpdateRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: FirebaseAuthRepository): AuthRepository

    @Binds
    @Singleton
    abstract fun bindDeviceRepository(impl: FirebaseDeviceRepository): DeviceRepository

    @Binds
    @Singleton
    abstract fun bindPairingRepository(impl: FirebasePairingRepository): PairingRepository

    @Binds
    @Singleton
    abstract fun bindSharedQrRepository(impl: FirebaseSharedQrRepository): SharedQrRepository

    @Binds
    @Singleton
    abstract fun bindSharedTransactionRepository(
        impl: FirebaseSharedTransactionRepository,
    ): SharedTransactionRepository

    @Binds
    @Singleton
    abstract fun bindTransactionRepository(impl: LocalTransactionRepository): TransactionRepository

    @Binds
    @Singleton
    abstract fun bindPreferencesRepository(impl: SecurePreferencesRepository): PreferencesRepository

    @Binds
    @Singleton
    abstract fun bindQrGenerationRepository(impl: MerchantProfileRepository): QrGenerationRepository

    @Binds
    @Singleton
    abstract fun bindEcosystemCoordinator(impl: DefaultEcosystemCoordinator): EcosystemCoordinator

    @Binds
    @Singleton
    abstract fun bindAppUpdateRepository(impl: DefaultAppUpdateRepository): AppUpdateRepository
}
