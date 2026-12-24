package com.codily.payhook.di

import com.codily.payhook.data.sdui.FirebaseSduiRepository
import com.codily.payhook.domain.sdui.SduiRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SduiModule {

    @Binds
    @Singleton
    abstract fun bindSduiRepository(impl: FirebaseSduiRepository): SduiRepository

    companion object {
        @Provides
        @Singleton
        fun provideSduiJson(): Json {
            return Json {
                ignoreUnknownKeys = true
                coerceInputValues = true
                encodeDefaults = true
                classDiscriminator = "type"
            }
        }
    }
}
