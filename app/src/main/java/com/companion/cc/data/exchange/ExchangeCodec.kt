package com.companion.cc.data.exchange

import com.companion.cc.data.character.CharacterExportFormat
import com.companion.cc.data.character.CharacterTransferCodec
import com.companion.cc.domain.exchange.SharedTheme
import com.companion.cc.domain.exchange.checkExchange
import com.companion.cc.domain.exchange.validateBook
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.CustomCharacter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal const val JSON_LIMIT = 2L * 1024 * 1024

/** A SAF size is optional and untrusted. Never write the chunk that crosses the limit. */
internal fun InputStream.copyBounded(output: OutputStream, limit: Long, checkActive: () -> Unit = {}): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var size = 0L
    while (true) {
        checkActive()
        val count = read(buffer)
        if (count < 0) break
        size += count
        checkExchange(count > 0 && size <= limit, "文件读取异常或超过大小限制")
        output.write(buffer, 0, count)
    }
    checkExchange(size > 0, "文件为空")
    return size
}

internal object ExchangeCodec {
    private val json = Json { encodeDefaults = true }
    private val credential = Regex(
        """(?i)(?:\bsk-[a-z0-9_-]{12,}|\bbearer\s+\S{8,}|(?:api[_ -]?key|access[_ -]?token|password|密钥|口令)["']?\s*[:=：]\s*\S+)"""
    )
    private val privateKeys = setOf("apikey", "token", "accesstoken", "password", "messages", "history", "userid", "chatlog")

    @Serializable
    private data class Book(val entries: List<CharacterBookEntry>, val format: String = "sylora_worldbook", val version: Int = 1)

    // Limit depth and allocation before deserializing an untrusted tree. Check decoded strings,
    // not the raw bytes: JSON escapes must not bypass duplicate-key or credential checks.
    fun inspect(text: String) {
        checkExchange(text.length <= JSON_LIMIT && text.encodeToByteArray().size <= JSON_LIMIT, "JSON 不能超过 2 MiB")
        JsonReader(text.reader()).use { reader ->
            var remaining = 15000
            fun visit(depth: Int) {
                checkExchange(depth <= 16 && --remaining >= 0, "JSON 层级或条目过多")
                when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> {
                        reader.beginObject()
                        val fields = hashSetOf<String>()
                        while (reader.hasNext()) {
                            val name = reader.nextName()
                            checkExchange(name.length <= 128 && fields.add(name), "字段重复或过长")
                            checkExchange(name.lowercase().replace("_", "") !in privateKeys && !credential.containsMatchIn(name),
                                "内容包含私密字段，请先移除")
                            visit(depth + 1)
                        }
                        reader.endObject()
                    }
                    JsonToken.BEGIN_ARRAY -> {
                        reader.beginArray()
                        while (reader.hasNext()) visit(depth + 1)
                        reader.endArray()
                    }
                    JsonToken.STRING -> {
                        val value = reader.nextString()
                        checkExchange(value.length <= 32768 && '\u0000' !in value, "文本过长或包含无效字符")
                        checkExchange(!credential.containsMatchIn(value), "检测到疑似密钥，请先移除")
                    }
                    JsonToken.BOOLEAN, JsonToken.NUMBER, JsonToken.NULL -> reader.skipValue()
                    else -> error("Invalid JSON token")
                }
            }
            require(reader.peek() == JsonToken.BEGIN_OBJECT)
            visit(0)
            require(reader.peek() == JsonToken.END_DOCUMENT)
        }
    }

    private fun envelope(raw: String, format: String): String {
        inspect(raw)
        val root = json.parseToJsonElement(raw).jsonObject
        checkExchange(root["format"]?.jsonPrimitive?.content == format && root["version"]?.jsonPrimitive?.intOrNull == 1,
            "文件类型或版本不匹配")
        return raw
    }

    fun theme(value: SharedTheme): String = json.encodeToString(value)
    fun readTheme(raw: String): SharedTheme = json.decodeFromString(envelope(raw, "sylora_theme"))

    fun book(entries: List<CharacterBookEntry>): String {
        validateBook(entries)
        return json.encodeToString(Book(entries)).also(::inspect)
    }

    fun readBook(raw: String): List<CharacterBookEntry> =
        json.decodeFromString<Book>(envelope(raw, "sylora_worldbook")).entries.also(::validateBook)

    // Do not serialize an entity, conversation, settings, voice id, local image or its URI.
    fun card(character: CustomCharacter): String {
        val safe = character.copy(avatar = null, voiceConfig = null)
        validateCard(safe)
        return CharacterTransferCodec.serialize(safe, CharacterExportFormat.SYLORA_JSON).also(::inspect)
    }

    fun readCard(raw: String, userId: String): CustomCharacter {
        require(userId.isNotBlank())
        inspect(raw)
        val root = json.parseToJsonElement(raw).jsonObject
        val sylora = root["format"]?.jsonPrimitive?.content == "sylora_character"
        val data: JsonObject
        if (sylora) {
            checkExchange(root["formatVersion"]?.jsonPrimitive?.intOrNull == 1, "角色卡版本不受支持")
            data = root
            checkExchange((root["characterBook"]?.jsonArray?.size ?: 0) <= 100, "角色卡中的世界书超出限制")
        } else {
            checkExchange("format" !in root && root["spec"]?.jsonPrimitive?.content in setOf("chara_card_v2", "chara_card_v3"),
                "请选择弦曜或 V2/V3 角色卡 JSON")
            data = root.getValue("data").jsonObject
        }
        require(data.getValue("name").jsonPrimitive.isString)
        val parsed = CharacterTransferCodec.parse(raw, userId).getOrThrow()
        return parsed.copy(avatar = null, voiceConfig = null).also(::validateCard)
    }

    private fun validateCard(card: CustomCharacter) {
        checkExchange(card.name.isNotBlank() && card.name.length <= 80 && card.name.none { it.isISOControl() || it in '\u202A'..'\u202E' },
            "角色名称无效或超过 80 字")
        with(card.personality) {
            require(listOf(openness, conscientiousness, extraversion, agreeableness, neuroticism).all { it in 0f..1f })
            require(customTraits.size <= 100)
        }
        with(card.rhythm) {
            require(wakeHour in 0f..24f && sleepHour in 0f..24f && socialBattery in 0f..1f &&
                memoryStickiness in 0f..1f && recoverySpeed in 0f..1f)
        }
        validateBook(card.characterBook)
    }
}
