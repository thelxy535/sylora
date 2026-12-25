package com.companion.cc.data.exchange

import com.companion.cc.data.theme.PortraitOwner
import com.companion.cc.domain.character.CharacterBookEngine
import com.companion.cc.domain.exchange.ExchangeFailure
import com.companion.cc.domain.exchange.ExchangeScope
import com.companion.cc.domain.exchange.SharedTheme
import com.companion.cc.domain.exchange.asNewCard
import com.companion.cc.domain.model.CharacterBookEntry
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.model.VoiceConfig
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExchangeCodecTest {
    @get:Rule val files = TemporaryFolder()
    private val v2 = """{"spec":"chara_card_v2","data":{"name":"Ada","description":"Librarian","character_book":{"entries":[{"keys":["Sea"],"content":"Blue"}]}}}"""

    @Test fun cardRoundTripStripsPrivateReferencesAndAllocatesANewOwnerAndId() {
        val source = ExchangeCodec.readCard(v2, "source-account").copy(avatar = "file:///private-face",
            voiceConfig = VoiceConfig(voiceId = "private-voice"))
        val json = ExchangeCodec.card(source)
        for (value in listOf(source.id, source.userId, "private-face", "private-voice")) assertFalse(json.contains(value))
        val imported = ExchangeCodec.readCard(json, "receiving-account")
        assertEquals("receiving-account", imported.userId)
        assertNotEquals(source.id, imported.id)
        assertNull(imported.voiceConfig)
        assertNull(imported.avatar)
        assertEquals("Blue", imported.characterBook.single().content)
        assertEquals("Ada（副本2）", imported.asNewCard(listOf(" ada ", "ADA（副本1）")).name)
    }

    @Test fun untrustedReferencesFromOtherCardEditorsAreNotUsed() {
        val json = ExchangeCodec.card(ExchangeCodec.readCard(v2, "one")).replace("\"avatar\": null", "\"avatar\": \"file:///secret\"")
        assertTrue(json.contains("file:///secret"))
        assertNull(ExchangeCodec.readCard(json, "two").avatar)
        assertEquals("Ada", ExchangeCodec.readCard(v2.replace("v2", "v3"), "two").name)
    }

    @Test fun rejectsPrivateDataWrongFormatsAndExcessiveNestingBeforeImport() {
        val invalid = listOf(v2.replace("Ada", "Bearer abcdefghijkl"), v2.replace("Ada", "sk-abcdefghijklmnop"),
            v2.replace("Librarian", "api_key: example"), v2.replace("\"name\"", "\"messages\":[],\"name\""),
            v2.replace("\"name\"", "\"na\\u006de\":\"other\",\"name\""), v2 + "{}", "{", "{}", "name: Ada",
            v2.replace("\"Ada\"", "[".repeat(5000) + "0" + "]".repeat(5000)), " ".repeat(JSON_LIMIT.toInt()) + v2)
        for (bad in invalid) assertThrows(Exception::class.java) { ExchangeCodec.readCard(bad, "one") }
        assertThrows(ExchangeFailure::class.java) { ExchangeCodec.card(ExchangeCodec.readCard(v2, "one").copy(description = "apiKey=example")) }
    }

    @Test fun themeRoundTripDoesNotAcceptArbitraryPathsOrUnknownModes() {
        for (mode in listOf("dark", "light", "glacier", "dawn", "system")) {
            val theme = SharedTheme(mode, "GLASS", "#80ABC0", .66f)
            assertEquals(theme, ExchangeCodec.readTheme(ExchangeCodec.theme(theme)))
        }
        val encoded = ExchangeCodec.theme(SharedTheme("dark", "MATTE", null, .7f))
        for (invalid in listOf(encoded.replace("dark", "file:///secret"), encoded.replace("0.7", "1.2"),
            encoded.replace("MATTE", "unknown"), encoded.replace("sylora_theme", "sylora_worldbook"),
            encoded.replace("{", "{\"backdrops\":{},"))) {
            assertThrows(Exception::class.java) { ExchangeCodec.readTheme(invalid) }
        }
    }

    @Test fun builtInBooksPersistPerAccountAndCharacterAndOnlyTriggerRelevantEntries() {
        val owner = PortraitOwner("a:b", "c")
        val directory = files.newFolder()
        val original = listOf(CharacterBookEntry(listOf("Sea"), "Blue", priority = 8),
            CharacterBookEntry(emptyList(), "Constant", constant = true),
            CharacterBookEntry(listOf("sea"), "Hidden", enabled = false), CharacterBookEntry(listOf("tree"), "Green"))
        BuiltInBooks(directory).write(owner, original)
        val reopened = BuiltInBooks(directory)
        assertEquals(original, reopened.read(owner))
        for (other in listOf(PortraitOwner("a", "b:c"), PortraitOwner("a:b", "d"), PortraitOwner("z", "c"))) {
            assertTrue(reopened.read(other).isEmpty())
        }
        val engine = CharacterBookEngine()
        val context = engine.buildInjection(reopened.read(owner), "SEA").block
        assertTrue(context.contains("Blue\n- Constant"))
        assertFalse(context.contains("Green"))
        assertFalse(context.contains("Hidden"))
        reopened.write(owner, original.drop(1))
        assertFalse(engine.buildInjection(reopened.read(owner), "SEA").block.contains("Blue"))
        reopened.write(owner, emptyList())
        assertEquals("", engine.buildInjection(reopened.read(owner), "sea").block)
    }

    @Test fun rejectInvalidBookBeforeReplacingExistingSnapshot() {
        val owner = PortraitOwner("../owner", "../../role")
        val storage = BuiltInBooks(files.newFolder())
        val entry = CharacterBookEntry(listOf("sun"), "yellow")
        storage.write(owner, listOf(entry))
        for (bad in listOf(listOf(entry.copy(keys = listOf(""))), listOf(entry.copy(content = " ")),
            listOf(entry.copy(content = "1".repeat(1001))), List(101) { entry })) {
            assertThrows(ExchangeFailure::class.java) { storage.write(owner, bad) }
        }
        assertEquals(listOf(entry), storage.read(owner))
    }

    @Test fun aMatchingRoleIdAloneIsNotAuthority() {
        val c = ChatCharacter.Custom("role", "A", null, "", "", "account")
        assertTrue(ExchangeScope("account", "role").owns(c))
        assertFalse(ExchangeScope("other", "role").owns(c))
        assertFalse(ExchangeScope("account", "other").owns(c))
        assertFalse(ExchangeScope("account", "role").owns(null))
    }

    @Test fun streamLimitAppliesEvenWithoutProviderLength() {
        val data = ByteArray(8193) { 8 }
        val out = ByteArrayOutputStream()
        assertEquals(8193L, data.inputStream().copyBounded(out, 8193))
        assertArrayEquals(data, out.toByteArray())
        out.reset()
        assertThrows(ExchangeFailure::class.java) { data.inputStream().copyBounded(out, 8192) }
        assertEquals(8192, out.size())
        assertThrows(ExchangeFailure::class.java) { ByteArray(0).inputStream().copyBounded(out, 8192) }
    }
}
