package com.codily.payhook.di

import android.content.Context
import com.codily.payhook.TransactionQueueDb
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
    fun provideTransactionQueueDb(
        @ApplicationContext context: Context,
    ): TransactionQueueDb = TransactionQueueDb.getInstance(context)
}
