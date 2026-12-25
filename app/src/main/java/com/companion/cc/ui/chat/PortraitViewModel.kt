package com.companion.cc.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.PortraitImportException
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.Mood
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal fun selectPortrait(mood: Mood, replying: Boolean, available: Set<PortraitSlot>): PortraitSlot? {
    if (PortraitSlot.NEUTRAL !in available) return null
    if (replying && PortraitSlot.REPLYING in available) return PortraitSlot.REPLYING
    val expression = when (mood) {
        Mood.HAPPY, Mood.CONTENT, Mood.EXCITED -> PortraitSlot.HAPPY
        Mood.SAD -> PortraitSlot.SAD
        Mood.ANXIOUS -> PortraitSlot.ANXIOUS
        Mood.TIRED -> PortraitSlot.TIRED
        Mood.CALM -> PortraitSlot.NEUTRAL
    }
    return if (expression in available) expression else PortraitSlot.NEUTRAL
}

internal data class PortraitEdit(val owner: PortraitOwner, val saving: Boolean, val error: String? = null)

@HiltViewModel
internal class PortraitViewModel @Inject constructor(
    users: CurrentUserProvider,
    private val store: CharacterPortraitStore
) : ViewModel() {
    val userId = users.userId.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _edit = MutableStateFlow<PortraitEdit?>(null)
    val edit: kotlinx.coroutines.flow.StateFlow<PortraitEdit?> = _edit

    fun dismissError(owner: PortraitOwner) {
        if (_edit.value?.let { it.owner == owner && !it.saving } == true) _edit.value = null
    }

    fun album(owner: PortraitOwner) = store.observe(owner)

    fun replace(owner: PortraitOwner, slot: PortraitSlot, source: Uri) = save(owner) {
        store.replace(owner, slot, source)
    }

    fun setVisible(owner: PortraitOwner, visible: Boolean) = save(owner) { store.setVisible(owner, visible) }

    fun remove(owner: PortraitOwner, slot: PortraitSlot) = save(owner) { store.removeExpression(owner, slot) }

    fun clear(owner: PortraitOwner) = save(owner) { store.clearImages(owner) }

    fun importAvatar(owner: PortraitOwner, source: Uri) = save(owner) { store.importAvatar(owner, source) }

    fun useAvatar(owner: PortraitOwner, enabled: Boolean) = save(owner) { store.useAvatar(owner, enabled) }

    fun removeAvatar(owner: PortraitOwner) = save(owner) { store.removeAvatar(owner) }

    private fun save(owner: PortraitOwner, action: suspend () -> Unit) {
        if (edit.value?.saving == true || owner.userId != userId.value) return
        _edit.value = PortraitEdit(owner, saving = true)
        viewModelScope.launch {
            val error = try {
                action()
                null
            } catch (e: PortraitImportException) {
                e.message
            } catch (_: IllegalArgumentException) {
                "无法读取立绘，请重新选择图片"
            } catch (_: SecurityException) {
                "没有权限读取文件，请重新选择"
            } catch (_: IOException) {
                "无法读取或保存角色形象，请检查文件和存储空间"
            }
            _edit.value = error?.let { PortraitEdit(owner, saving = false, error = it) }
        }
    }
}
