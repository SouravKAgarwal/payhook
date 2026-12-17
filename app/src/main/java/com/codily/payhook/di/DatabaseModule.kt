package com.codily.payhook.di

import android.content.Context
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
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
    fun providePayHookDatabaseHelper(
        @ApplicationContext context: Context,
    ): PayHookDatabaseHelper = PayHookDatabaseHelper.createForProduction(context)
}
