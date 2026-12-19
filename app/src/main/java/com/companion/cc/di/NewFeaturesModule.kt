package com.companion.cc.di

import com.companion.cc.domain.manager.MemoryLayerManager
import com.companion.cc.domain.manager.MidTermMemoryManager
import com.companion.cc.domain.manager.PersonalityManager
import com.companion.cc.domain.manager.VectorMemoryManager
import com.companion.cc.domain.repository.MessageRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * 新功能依赖注入模块
 */
@Module
@InstallIn(SingletonComponent::class)
object NewFeaturesModule {

    @Provides
    @Singleton
    fun provideMemoryLayerManager(
        messageRepository: MessageRepository,
        vectorMemoryManager: VectorMemoryManager,
        midTermMemoryManager: MidTermMemoryManager,
        personalityManager: PersonalityManager
    ): MemoryLayerManager {
        return MemoryLayerManager(
            messageRepository = messageRepository,
            vectorMemoryManager = vectorMemoryManager,
            midTermMemoryManager = midTermMemoryManager,
            personalityManager = personalityManager
        )
    }

}
