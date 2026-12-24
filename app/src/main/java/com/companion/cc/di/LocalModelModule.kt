package com.companion.cc.di

import com.companion.cc.data.local.dao.LocalModelDao
import com.companion.cc.data.local.database.AppDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object LocalModelModule {
    @Provides
    @Singleton
    fun provideLocalModelDao(database: AppDatabase): LocalModelDao = database.localModelDao()
}
