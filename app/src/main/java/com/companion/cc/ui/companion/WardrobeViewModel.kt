package com.companion.cc.ui.companion

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.theme.validateLocalImage
import com.companion.cc.data.theme.Outfit
import com.companion.cc.data.theme.PortraitImportException
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.Wardrobe
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@HiltViewModel
internal class WardrobeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val portraits: CharacterPortraitStore,
    private val users: CurrentUserProvider,
    private val catalog: CharacterCatalog
) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    private var failure by mutableStateOf<Pair<PortraitOwner, String>?>(null)
    fun error(owner: PortraitOwner) = failure?.takeIf { it.first == owner }?.second

    fun replace(owner: PortraitOwner, slot: Outfit, source: Uri) = change(owner) { dir ->
        if (source.scheme != ContentResolver.SCHEME_CONTENT) throw PortraitImportException("请从本机选择图片")
        val input = context.contentResolver.openInputStream(source) ?: throw IOException()
        input.use {
            Wardrobe.replace(dir, slot, it) { file ->
                validateLocalImage(file)
                checkOwner(owner)
            }
        }
    }

    fun select(owner: PortraitOwner, slot: Outfit?) = change(owner) { Wardrobe.select(it, slot) }
    fun remove(owner: PortraitOwner, slot: Outfit) = change(owner) { Wardrobe.remove(it, slot) }

    private suspend fun checkOwner(owner: PortraitOwner) {
        val character = catalog.getCharacter(owner.characterId)
        if (character == null || (character is ChatCharacter.Custom && character.userId != owner.userId) ||
            users.requireUserId() != owner.userId) throw PortraitImportException("当前角色已不可用")
    }

    private fun change(owner: PortraitOwner, operation: suspend (File) -> Unit) {
        if (busy) return
        busy = true
        failure = null
        viewModelScope.launch {
            try {
                portraits.change(owner) { dir ->
                    checkOwner(owner)
                    operation(dir)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PortraitImportException) {
                failure = owner to (e.message ?: "图片不可用")
            } catch (_: SecurityException) {
                failure = owner to "没有权限读取图片，请重新选择"
            } catch (_: IllegalArgumentException) {
                failure = owner to "请选择可读取的 PNG、JPEG 或 WebP 图片，最大 12 MiB"
            } catch (_: IOException) {
                failure = owner to "无法读取或保存衣橱，请检查图片与剩余空间"
            } catch (_: IllegalStateException) {
                failure = owner to "当前账号或角色不可用"
            } finally {
                busy = false
            }
        }
    }
}
