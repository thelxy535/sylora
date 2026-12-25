package com.companion.cc.data.theme

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class PortraitSlot { NEUTRAL, REPLYING, HAPPY, SAD, ANXIOUS, TIRED }

internal class PortraitImportException(message: String) : IllegalArgumentException(message)

private inline fun requireImage(valid: Boolean, message: () -> String) {
    if (!valid) throw PortraitImportException(message())
}

internal data class PortraitOwner(val userId: String, val characterId: String) {
    init {
        require(userId.isNotBlank() && characterId.isNotBlank())
    }

    // A length prefix keeps ("a:b", "c") distinct from ("a", "b:c"). IDs never become paths.
    val directoryName: String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest("${userId.length}:$userId$characterId".encodeToByteArray())
    )
}

internal data class PortraitAlbum(
    val files: Map<PortraitSlot, File>,
    val visible: Boolean,
    val revision: Long,
    val avatar: File? = null,
    val useAvatar: Boolean = false,
    val wardrobe: Wardrobe = Wardrobe()
)

/** Private, non-backed-up copies. No picker grant, original URI or chat attachment is retained. */
@Singleton
class CharacterPortraitStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val users: CurrentUserProvider,
    private val catalog: CharacterCatalog
) {
    private val lock = Mutex()
    private val revision = MutableStateFlow(0L)

    private fun directory(owner: PortraitOwner) = File(context.noBackupFilesDir, "portraits/${owner.directoryName}")

    internal fun observe(owner: PortraitOwner): Flow<PortraitAlbum> = revision.map {
        withContext(Dispatchers.IO) {
            lock.withLock {
                val dir = directory(owner)
                val files = buildMap {
                    if (dir.isDirectory) {
                        // A killed picker import must never appear as a finished expression.
                        File(dir, PENDING).delete()
                        for (slot in PortraitSlot.entries) {
                            val file = File(dir, slot.name)
                            if (file.isFile) put(slot, file)
                        }
                    }
                }
                val avatar = File(dir, AVATAR).takeIf { it.isFile }
                val hasImage = PortraitSlot.NEUTRAL in files
                val wardrobe = Wardrobe.read(dir)
                PortraitAlbum(files, (hasImage || avatar != null || wardrobe.selected != null) && !File(dir, HIDDEN).exists(),
                    revision.value, avatar, avatar != null && (!hasImage || !File(dir, STATIC).exists()), wardrobe)
            }
        }
    }

    internal suspend fun replace(owner: PortraitOwner, slot: PortraitSlot, source: Uri) =
        importFile(owner, source, slot)

    internal suspend fun importAvatar(owner: PortraitOwner, source: Uri) = importFile(owner, source, null)

    private suspend fun importFile(owner: PortraitOwner, source: Uri, slot: PortraitSlot?) = change(owner) { dir ->
        requireImage(source.scheme == ContentResolver.SCHEME_CONTENT) { "请从本机选择文件" }
        requireImage(slot == null || slot == PortraitSlot.NEUTRAL || File(dir, PortraitSlot.NEUTRAL.name).isFile) { "请先添加日常立绘" }
        val limit = if (slot == null) AvatarSession.MAX_BYTES else MAX_BYTES
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create portrait directory")
        val pending = File(dir, PENDING)
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("Unreadable image")
            input.use {
                pending.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = it.read(buffer)
                        if (count < 0) break
                        if (count == 0) throw IOException("Cannot read image data")
                        total += count
                        requireImage(total <= limit) { if (slot == null) "模型包不能超过 64 MiB" else "每张立绘不能超过 12 MiB" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (slot != null) validate(pending) else {
                AvatarSession.open(pending).use { session ->
                    val preview = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                    try {
                        session.draw(preview, 1.0 / 30, PortraitSlot.NEUTRAL)
                    } finally {
                        preview.recycle()
                    }
                }
            }
            // Recheck after decoding: the picker can outlive the account or character. Under
            // the same lock as cleanup, a deleted character cannot resurrect a late import.
            val character = catalog.getCharacter(owner.characterId)
            requireImage(character != null && (character !is ChatCharacter.Custom || character.userId == owner.userId) &&
                users.requireUserId() == owner.userId) { "当前角色已不可用" }
            currentCoroutineContext().ensureActive()
            Files.move(pending.toPath(), File(dir, slot?.name ?: AVATAR).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    internal suspend fun setVisible(owner: PortraitOwner, visible: Boolean) = change(owner) { dir ->
        if (File(dir, PortraitSlot.NEUTRAL.name).isFile || File(dir, AVATAR).isFile || Wardrobe.read(dir).selected != null) {
            val hidden = File(dir, HIDDEN)
            if (visible) Files.deleteIfExists(hidden.toPath()) else hidden.createNewFile()
        }
    }

    internal suspend fun useAvatar(owner: PortraitOwner, enabled: Boolean) = change(owner) { dir ->
        if (File(dir, AVATAR).isFile && File(dir, PortraitSlot.NEUTRAL.name).isFile) {
            val marker = File(dir, STATIC)
            if (enabled) Files.deleteIfExists(marker.toPath()) else marker.createNewFile()
        }
    }

    internal suspend fun removeAvatar(owner: PortraitOwner) = change(owner) { dir ->
        Files.deleteIfExists(File(dir, AVATAR).toPath())
        Files.deleteIfExists(File(dir, STATIC).toPath())
    }

    internal suspend fun clearImages(owner: PortraitOwner) = change(owner) { dir ->
        for (slot in PortraitSlot.entries) Files.deleteIfExists(File(dir, slot.name).toPath())
        Files.deleteIfExists(File(dir, STATIC).toPath())
    }

    internal suspend fun removeExpression(owner: PortraitOwner, slot: PortraitSlot) = change(owner) { dir ->
        require(slot != PortraitSlot.NEUTRAL)
        Files.deleteIfExists(File(dir, slot.name).toPath())
    }

    suspend fun clear(userId: String, characterId: String) = change(PortraitOwner(userId, characterId)) { dir ->
        if (dir.exists() && !dir.deleteRecursively()) throw IOException("Cannot clear character portraits")
    }

    internal suspend fun change(owner: PortraitOwner, block: suspend (File) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            block(directory(owner))
            revision.value++
        }
    }

    internal fun validate(file: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        requireImage(bounds.outMimeType in MIME_TYPES && width > 0 && height > 0) { "请选择可读取的 PNG、WebP 或 JPEG 图片" }
        requireImage(maxOf(width, height) <= 8192 && width.toLong() * height <= 24_000_000L) {
            "图片过大，请缩小到 2400 万像素以内，长边不超过 8192 像素"
        }
        // Bounds alone also succeed on truncated headers. Decode a small sample before replacing.
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(maxOf(width, height).div(512).coerceAtLeast(1))
            }
        } else {
            bounds.inJustDecodeBounds = false
            while (maxOf(width, height) / bounds.inSampleSize.coerceAtLeast(1) > 1024) {
                bounds.inSampleSize = bounds.inSampleSize.coerceAtLeast(1) * 2
            }
            requireNotNull(BitmapFactory.decodeFile(file.path, bounds)) { "无法读取图片，请换一张试试" }
        }
        bitmap.recycle()
    }

    internal companion object {
        const val MAX_BYTES = 12L * 1024 * 1024
        val MIME_TYPES = listOf("image/png", "image/webp", "image/jpeg")
        private const val AVATAR = "avatar.zip"
        private const val STATIC = ".static"
        private const val HIDDEN = ".hidden"
        private const val PENDING = ".pending"
    }
}
