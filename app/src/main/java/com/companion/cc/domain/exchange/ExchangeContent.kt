package com.companion.cc.domain.exchange

import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.CustomCharacter
import com.companion.cc.ui.designsystem.MaterialStyle
import kotlinx.serialization.Serializable

internal class ExchangeFailure(message: String) : IllegalArgumentException(message)

internal fun checkExchange(ok: Boolean, message: String) {
    if (!ok) throw ExchangeFailure(message)
}

internal enum class ExchangeKind(val title: String, val stem: String, val archive: Boolean = false) {
    CARD("角色卡", "character"), BOOK("世界书", "worldbook"),
    PORTRAITS("立绘形象包", "portraits", true), AVATAR("动态形象包", "live2d", true), THEME("主题", "theme");

    val mime get() = if (archive) "application/zip" else "application/json"
    val fileName get() = "sylora-$stem." + if (archive) "zip" else "json"
}

internal data class ExchangeScope(val userId: String, val characterId: String?) {
    init { require(userId.isNotBlank() && characterId?.isBlank() != true) }

    fun owns(character: ChatCharacter?): Boolean = character != null && character.id == characterId &&
        (character !is ChatCharacter.Custom || character.userId == userId)
}

@Serializable
internal data class SharedTheme(
    val mode: String,
    val material: String,
    val accentHex: String?,
    val glassOpacity: Float,
    val format: String = "sylora_theme",
    val version: Int = 1
) {
    init {
        checkExchange(format == "sylora_theme" && version == 1 &&
            mode in setOf("system", "dark", "light", "glacier", "dawn") &&
            MaterialStyle.entries.any { it.name == material } &&
            (accentHex == null || accentHex.matches(Regex("#[0-9a-fA-F]{6}"))) && glassOpacity in 0.28f..0.88f,
            "主题模式、颜色或透明度无效")
    }
}

internal fun validateBook(entries: List<CharacterBookEntry>) {
    checkExchange(entries.size <= 100, "每个角色最多 100 条世界书词条")
    entries.forEach { entry ->
        checkExchange(entry.content.isNotBlank() && entry.content.length <= 1000, "词条正文须为 1–1000 字")
        checkExchange(entry.constant || entry.keys.isNotEmpty(), "非常驻词条需要关键词")
        checkExchange(entry.keys.size <= 20 && entry.keys.all { it.isNotBlank() && it.length <= 80 },
            "每条最多 20 个关键词，每个 1–80 字")
    }
}

/** Imported cards always get a fresh id and never take over a local character's history. */
internal fun CustomCharacter.asNewCard(existing: Collection<String>): CustomCharacter {
    val names = existing.mapTo(hashSetOf()) { it.trim().lowercase() }
    if (name.lowercase() !in names) return this
    var number = 1
    var candidate: String
    do {
        val suffix = "（副本${number++}）"
        candidate = name.take(80 - suffix.length).dropLastWhile(Char::isHighSurrogate) + suffix
    } while (candidate.lowercase() in names)
    return copy(name = candidate)
}
