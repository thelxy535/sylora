package com.companion.cc.data.theme

import android.net.Uri
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.domain.model.BackdropKind
import com.companion.cc.domain.model.BackdropTarget
import com.companion.cc.domain.model.VisualBackdrop
import com.companion.cc.domain.model.VisualCustomization
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Typed visual preferences plus safe private-backdrop lifecycle management. */
@Singleton
class VisualCustomizationManager @Inject constructor(
    private val settingsManager: SettingsManager,
    private val codec: VisualCustomizationCodec,
    private val backdropStore: VisualBackdropStore
) {
    val customizationFlow: Flow<VisualCustomization> =
        settingsManager.visualCustomizationFlow.distinctUntilChanged().map(codec::decode)

    // A picker import and quick successive controls must never publish stale snapshots.
    private val edits = Mutex()

    suspend fun save(customization: VisualCustomization) {
        edits.withLock { persist(customization) }
    }

    private suspend fun persist(customization: VisualCustomization) {
        settingsManager.saveVisualCustomization(codec.encode(customization))
    }

    internal suspend fun update(transform: (VisualCustomization) -> VisualCustomization): VisualCustomization =
        edits.withLock {
            val current = customizationFlow.first()
            val next = transform(current)
            if (next != current) {
                persist(next)
                if (current.backdrops != next.backdrops) discardReferencesRemovedBy(current, next)
            }
            next
        }

    internal suspend fun applyMaterial(style: String, opacity: Float?) = edits.withLock {
        val serialized = opacity?.let { codec.encode(customizationFlow.first().copy(glassOpacity = it.coerceIn(.28f, .88f))) }
        settingsManager.saveMaterialStyle(style, serialized)
    }

    suspend fun replaceBackdrop(target: BackdropTarget, source: Uri): VisualCustomization =
        edits.withLock {
            val current = customizationFlow.first()
            // Once a private file is published, either commit its reference or discard it.
            withContext(NonCancellable + Dispatchers.IO) {
                val staged = backdropStore.stage(source)
                val previous = current.backdropFor(target)
                val appearance = if (previous.kind == BackdropKind.IMAGE) previous else VisualBackdrop()
                val next = current.withBackdrop(target, appearance.copy(
                    kind = BackdropKind.IMAGE,
                    managedImageReference = staged
                ))
                try {
                    persist(next)
                } catch (error: Exception) {
                    backdropStore.discardManaged(staged)
                    throw error
                }
                discardReferencesRemovedBy(current, next)
                next
            }
        }

    suspend fun clearBackdrop(target: BackdropTarget): VisualCustomization = update { current ->
        current.withBackdrop(target, VisualBackdrop())
    }

    suspend fun reset(): VisualCustomization = update { VisualCustomization.default() }

    private fun VisualCustomization.withBackdrop(
        target: BackdropTarget,
        backdrop: VisualBackdrop
    ): VisualCustomization = copy(backdrops = backdrops + (target to backdrop))

    private suspend fun discardReferencesRemovedBy(
        previous: VisualCustomization,
        next: VisualCustomization
    ) = withContext(NonCancellable + Dispatchers.IO) {
        (previous.managedReferences() - next.managedReferences())
            .forEach(backdropStore::discardManaged)
    }

    private fun VisualCustomization.managedReferences(): Set<String> =
        backdrops.values.mapNotNull { backdrop ->
            backdrop.managedImageReference.takeIf { backdrop.kind == BackdropKind.IMAGE }
        }.toSet()
}
