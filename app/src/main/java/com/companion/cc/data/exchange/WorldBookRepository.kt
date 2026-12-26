package com.companion.cc.data.exchange

import android.content.Context
import androidx.room.withTransaction
import com.companion.cc.data.local.dao.CustomCharacterDao
import com.companion.cc.data.local.database.AppDatabase
import com.companion.cc.data.mapper.CustomCharacterMapper
import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.domain.character.CharacterBookEngine
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.exchange.ExchangeScope
import com.companion.cc.domain.exchange.checkExchange
import com.companion.cc.domain.exchange.validateBook
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.ChatCharacter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Built-ins have no Room row. They use a private file per account + character, never a
 * shared global book. Replace the complete snapshot atomically, including on process death. */
internal class BuiltInBooks(private val directory: File) {
    private fun path(owner: PortraitOwner) = File(directory, owner.directoryName)

    fun read(owner: PortraitOwner): List<CharacterBookEntry> {
        val file = path(owner)
        if (!file.exists()) return emptyList()
        require(file.length() in 1..JSON_LIMIT)
        return ExchangeCodec.readBook(file.readText())
    }

    fun write(owner: PortraitOwner, entries: List<CharacterBookEntry>) {
        if (entries.isEmpty()) {
            Files.deleteIfExists(path(owner).toPath())
            return
        }
        val data = ExchangeCodec.book(entries)
        directory.mkdirs()
        val tmp = File.createTempFile("book-", null, directory)
        try {
            tmp.writeText(data)
            Files.move(tmp.toPath(), path(owner).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}

@Singleton
class WorldBookRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val users: CurrentUserProvider,
    private val catalog: CharacterCatalog,
    private val database: AppDatabase,
    private val dao: CustomCharacterDao,
    private val engine: CharacterBookEngine
) {
    private val builtIns = BuiltInBooks(File(context.noBackupFilesDir, "world-books"))
    private val writes = Mutex()
    private val roomJson = Json { encodeDefaults = true }

    /** Use instead of, not in addition to, the existing character-book injection. */
    suspend fun contextFor(userId: String, characterId: String, message: String): String = withContext(Dispatchers.IO) {
        val scope = ExchangeScope(userId, characterId)
        if (users.requireUserId() != userId) return@withContext ""
        val character = catalog.getCharacter(characterId)
        if (!scope.owns(character)) return@withContext ""
        val entries = read(scope, requireNotNull(character))
        if (users.requireUserId() != userId) "" else engine.buildInjection(entries, message).block
    }

    internal suspend fun load(scope: ExchangeScope): List<CharacterBookEntry> = withContext(Dispatchers.IO) {
        read(scope, resolve(scope))
    }

    private suspend fun resolve(scope: ExchangeScope): ChatCharacter {
        val character = catalog.getCharacter(requireNotNull(scope.characterId))
        checkExchange(users.requireUserId() == scope.userId && scope.owns(character), "账号或角色已更改，请重新打开")
        return requireNotNull(character)
    }

    private suspend fun read(scope: ExchangeScope, character: ChatCharacter): List<CharacterBookEntry> = when (character) {
        is ChatCharacter.BuiltIn -> builtIns.read(PortraitOwner(scope.userId, character.id))
        is ChatCharacter.Custom -> CustomCharacterMapper.toDomain(
            requireNotNull(dao.getCharacterByIdForUser(character.id, scope.userId))
        ).characterBook
    }

    internal suspend fun save(scope: ExchangeScope, previous: List<CharacterBookEntry>, entries: List<CharacterBookEntry>) =
        withContext(Dispatchers.IO) {
            validateBook(entries)
            val stale = "世界书已更改，请重新打开并确认"
            writes.withLock {
                when (val character = resolve(scope)) {
                    is ChatCharacter.BuiltIn -> {
                        val owner = PortraitOwner(scope.userId, character.id)
                        checkExchange(builtIns.read(owner) == previous, stale)
                        builtIns.write(owner, entries)
                    }
                    is ChatCharacter.Custom -> database.withTransaction {
                        val row = requireNotNull(dao.getCharacterByIdForUser(character.id, scope.userId))
                        checkExchange(CustomCharacterMapper.toDomain(row).characterBook == previous, stale)
                        // Preserve all other columns verbatim, including local-only avatar and voice.
                        dao.update(row.copy(characterBook = roomJson.encodeToString(entries), updatedAt = System.currentTimeMillis()))
                    }
                }
            }
        }
}
