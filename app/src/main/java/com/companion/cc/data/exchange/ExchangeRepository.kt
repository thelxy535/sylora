package com.companion.cc.data.exchange

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.companion.cc.data.local.SettingsManager
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.theme.CharacterPortraitStore
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.data.theme.PortraitSlot
import com.companion.cc.data.theme.VisualCustomizationManager
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.exchange.ExchangeFailure
import com.companion.cc.domain.exchange.ExchangeKind
import com.companion.cc.domain.exchange.ExchangeScope
import com.companion.cc.domain.exchange.SharedTheme
import com.companion.cc.domain.exchange.asNewCard
import com.companion.cc.domain.exchange.checkExchange
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.domain.repository.CustomCharacterRepository
import com.companion.cc.ui.components.ThemeModeV7
import com.companion.cc.ui.designsystem.MaterialStyle
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Only this local snapshot can be committed. Never reopen a provider URI after preview. */
internal class PreparedExchange(
    val scope: ExchangeScope,
    val kind: ExchangeKind,
    val file: File,
    val details: String,
    val conflict: String? = null,
    val applyImport: (suspend () -> Unit)? = null
) {
    // Recipients read a FileProvider stream asynchronously, even after the chooser closes.
    var shared = false
    fun discard() { if (!shared) file.parentFile?.deleteRecursively() }
}

/** Called on Dispatchers.IO. Staging uses app-generated names only, never SAF display names. */
@Singleton
internal class ExchangeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val users: CurrentUserProvider,
    private val catalog: CharacterCatalog,
    private val characters: CustomCharacterRepository,
    private val database: AppDatabase,
    private val settings: SettingsManager,
    private val visuals: VisualCustomizationManager,
    private val portraits: CharacterPortraitStore,
    val books: WorldBookRepository
) {
    private val cache get() = File(context.cacheDir, "exchange")
    private val authority get() = "${context.packageName}.fileprovider"
    private fun File.contentUri() = FileProvider.getUriForFile(context, authority, this)

    private suspend fun verify(scope: ExchangeScope) {
        checkExchange(users.requireUserId() == scope.userId &&
            (scope.characterId == null || scope.owns(catalog.getCharacter(scope.characterId))), "账号或角色已更改，请重新打开")
    }

    suspend fun prepare(scope: ExchangeScope, kind: ExchangeKind, source: Uri?): PreparedExchange {
        verify(scope)
        cache.mkdirs()
        val expired = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        cache.listFiles()?.filter { it.lastModified() < expired }?.forEach { it.deleteRecursively() }
        val dir = Files.createTempDirectory(cache.toPath(), "transfer-").toFile()
        val file = File(dir, kind.fileName)
        try {
            val input = source?.let { uri ->
                require(uri.scheme == "content" && uri.authority != authority)
                val job = currentCoroutineContext()
                File(dir, "input").also { temp ->
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                        temp.outputStream().use { output ->
                            stream.copyBounded(output, if (kind.archive) ZIP_LIMIT else JSON_LIMIT) { job.ensureActive() }
                        }
                    }
                }
            }
            val raw = input?.takeUnless { kind.archive }?.readBytes()?.decodeToString(throwOnInvalidSequence = true)?.removePrefix("\uFEFF")
            val preview = when (kind) {
                ExchangeKind.CARD -> card(scope, file, raw)
                ExchangeKind.BOOK -> book(scope, file, raw)
                ExchangeKind.THEME -> theme(scope, file, raw)
                ExchangeKind.PORTRAITS, ExchangeKind.AVATAR -> appearance(scope, kind, file, input)
            }
            input?.delete()
            verify(scope)
            currentCoroutineContext().ensureActive()
            return preview
        } catch (error: Throwable) {
            dir.deleteRecursively()
            throw error
        }
    }

    suspend fun commit(item: PreparedExchange) {
        verify(item.scope)
        requireNotNull(item.applyImport).invoke()
    }

    suspend fun save(item: PreparedExchange, destination: Uri) {
        require(item.applyImport == null && destination.scheme == "content" && destination.authority != authority)
        verify(item.scope)
        val job = currentCoroutineContext()
        item.file.inputStream().use { input ->
            requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { output ->
                input.copyBounded(output, if (item.kind.archive) ZIP_LIMIT else JSON_LIMIT) { job.ensureActive() }
            }
        }
    }

    suspend fun shareIntent(item: PreparedExchange): Intent {
        require(item.applyImport == null && item.file.isFile)
        verify(item.scope)
        val uri = item.file.contentUri()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = item.kind.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, item.kind.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "分享${item.kind.title}")
    }

    private suspend fun card(scope: ExchangeScope, file: File, raw: String?): PreparedExchange {
        val imported = raw?.let { ExchangeCodec.readCard(it, scope.userId) }
        val character = if (imported != null) {
            imported.asNewCard(catalog.observeCharacters().first().map { it.name })
        } else {
            val current = requireNotNull(characters.getCharacterByIdForUser(requireNotNull(scope.characterId), scope.userId))
            file.writeText(ExchangeCodec.card(current))
            current
        }
        val conflict = if (imported != null && imported.name != character.name)
            "已有同名角色。将另存为「${character.name}」，不会覆盖原角色。" else null
        return PreparedExchange(scope, ExchangeKind.CARD, file, character.summary(), conflict, if (imported == null) null else suspend {
            database.withTransaction {
                val names = characters.getCharactersByUser(scope.userId).first().map { it.name }
                checkExchange(character.asNewCard(names).name == character.name, "同名角色已更改，请重新预览")
                characters.saveCharacter(character)
            }
        })
    }

    private fun CustomCharacter.summary() = buildString {
        appendLine("$name · ${characterBook.size} 条世界书 · ${exampleDialogues.size} 组设定示例")
        appendLine("含角色设定、开场白、创作者信息与提示词，不含头像、语音、聊天记录或记忆。")
        for ((label, text) in listOf("介绍" to description, "背景" to backstory, "开场白" to greetingMessage,
            "创作者备注" to creatorNotes, "系统提示" to systemPromptOverride, "附加指令" to postHistoryInstructions)) {
            if (text.isNotBlank()) appendLine("$label：$text")
        }
        if (characterBook.isNotEmpty()) append(characterBook.describe())
    }

    private fun List<CharacterBookEntry>.describe() = joinToString("\n\n") {
        val keys = if (it.constant) "常驻" else it.keys.joinToString("、")
        (if (it.enabled) "" else "已停用 · ") + "$keys · 优先级 ${it.priority}\n${it.content}"
    }

    private suspend fun book(scope: ExchangeScope, file: File, raw: String?): PreparedExchange {
        val current = books.load(scope)
        val entries = raw?.let(ExchangeCodec::readBook) ?: current
        checkExchange(entries.isNotEmpty(), "世界书为空，请先添加词条")
        if (raw == null) file.writeText(ExchangeCodec.book(entries))
        val conflict = if (raw != null && current.isNotEmpty()) "将替换当前角色的 ${current.size} 条词条，请先导出备份。" else null
        return PreparedExchange(scope, ExchangeKind.BOOK, file, "${entries.size} 条词条\n\n${entries.describe()}", conflict,
            if (raw == null) null else suspend { books.save(scope, current, entries) })
    }

    private suspend fun currentTheme(): SharedTheme {
        val visual = visuals.customizationFlow.first()
        return SharedTheme(settings.themeModeFlow.first(), settings.materialStyleFlow.first(),
            visual.accentHex, visual.glassOpacity)
    }

    private suspend fun theme(scope: ExchangeScope, file: File, raw: String?): PreparedExchange {
        val current = currentTheme()
        val next = raw?.let(ExchangeCodec::readTheme) ?: current
        if (raw == null) file.writeText(ExchangeCodec.theme(next))
        val mode = ThemeModeV7.valueOf(next.mode.uppercase()).label
        val detail = "$mode · ${MaterialStyle.valueOf(next.material).label}\n强调色：${next.accentHex ?: "随主题"}\n玻璃不透明度：${(next.glassOpacity * 100).toInt()}%\n不含背景图、字号或动态偏好。"
        return PreparedExchange(scope, ExchangeKind.THEME, file, detail,
            if (raw != null) "将应用到本机整个应用，替换当前配色和材质。" else null,
            if (raw == null) null else suspend {
                checkExchange(currentTheme() == current, "主题已更改，请重新预览")
                withContext(NonCancellable) {
                    if (next.mode != current.mode) settings.saveThemeMode(next.mode)
                    if (next.material != current.material) settings.saveMaterialStyle(next.material)
                    visuals.update { it.copy(accentHex = next.accentHex, glassOpacity = next.glassOpacity) }
                }
                Unit
            })
    }

    private suspend fun appearance(scope: ExchangeScope, kind: ExchangeKind, file: File, source: File?): PreparedExchange {
        val owner = PortraitOwner(scope.userId, requireNotNull(scope.characterId))
        val album = portraits.observe(owner).first()
        suspend fun checkRevision() = checkExchange(portraits.observe(owner).first().revision == album.revision,
            "形象已更改，请重新预览")
        if (kind == ExchangeKind.AVATAR) {
            val original = source ?: album.avatar ?: throw ExchangeFailure("此角色尚无动态形象")
            val count = ExchangeArchive.model(original, file)
            checkRevision()
            return PreparedExchange(scope, kind, file, "Live2D · $count 个模型文件\n仅交换可信且获授权的模型。确认后将在 64 位设备上验证渲染。",
                if (source != null && album.avatar != null) "将替换该角色的动态形象。" else null,
                if (source == null) null else suspend {
                    checkRevision()
                    portraits.importAvatar(owner, file.contentUri())
                    Unit
                })
        }
        val dir = requireNotNull(file.parentFile)
        fun image(slot: PortraitSlot) = File(dir, slot.name)
        val slots = if (source == null) {
            checkExchange(PortraitSlot.NEUTRAL in album.files, "此角色尚无日常立绘")
            album.files.keys.toList()
        } else ExchangeArchive.readPortraits(source) { image(it).outputStream() }
        for (slot in slots) {
            currentCoroutineContext().ensureActive()
            val image = image(slot)
            val input = if (source == null) album.files.getValue(slot) else image
            normalizeImage(input, image)
        }
        checkRevision()
        if (source == null) {
            ExchangeArchive.writePortraits(slots.associateWith(::image), file)
            slots.forEach { image(it).delete() }
        }
        val conflicts = slots.count { it in album.files }
        return PreparedExchange(scope, kind, file, "${slots.size} 张立绘 · ${slots.joinToString("、") { it.label() }}\n图片将去除原始元数据，长边最多 2048 像素。",
            if (source != null && conflicts > 0) "将逐张替换 $conflicts 张同类立绘，其余保留。" else null,
            if (source == null) null else suspend {
                checkRevision()
                var done = 0
                try {
                    for (slot in slots) {
                        portraits.replace(owner, slot, image(slot).contentUri())
                        done++
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    throw ExchangeFailure("已写入 $done/${slots.size} 张，请检查空间和角色后重试")
                }
            })
    }

    private fun PortraitSlot.label() = when (this) {
        PortraitSlot.NEUTRAL -> "日常"
        PortraitSlot.REPLYING -> "回复"
        PortraitSlot.HAPPY -> "开心"
        PortraitSlot.SAD -> "难过"
        PortraitSlot.ANXIOUS -> "焦虑"
        PortraitSlot.TIRED -> "疲惫"
    }

    private fun normalizeImage(source: File, target: File) {
        checkExchange(source.length() in 1..IMAGE_LIMIT, "每张立绘须在 12 MiB 内")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, options)
        val width = options.outWidth
        val height = options.outHeight
        checkExchange(options.outMimeType in CharacterPortraitStore.MIME_TYPES && width in 1..8192 && height in 1..8192 &&
            width.toLong() * height <= 24_000_000L, "图片无效或尺寸过大")
        var sample = 1
        while (maxOf(width, height) > 2048 * sample) sample *= 2
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sample)
            }
        } else {
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            requireNotNull(BitmapFactory.decodeFile(source.path, options))
        }
        try {
            target.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            checkExchange(target.length() in 1..IMAGE_LIMIT, "转换后的立绘超过 12 MiB，请缩小图片")
        } finally {
            bitmap.recycle()
        }
    }
}
