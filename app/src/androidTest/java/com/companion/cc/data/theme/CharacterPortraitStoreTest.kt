package com.companion.cc.data.theme

import android.graphics.Bitmap
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import java.io.File
import java.io.RandomAccessFile
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CharacterPortraitStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val owner = PortraitOwner("user:a", "../friend")
    private val other = PortraitOwner("user", "a:../friend")
    private val sibling = PortraitOwner(owner.userId, "sibling")
    private val users = object : CurrentUserProvider {
        override val userId = MutableStateFlow(owner.userId)
        override suspend fun requireUserId(): String = userId.value
    }
    private var deleted = false
    private val catalog = object : CharacterCatalog {
        override fun observeCharacters() = flowOf(emptyList<ChatCharacter>())
        override suspend fun getCharacter(characterId: String): ChatCharacter? = if (deleted) null
            else ChatCharacter.BuiltIn(characterId, "name", null, "")
    }
    private fun openStore() = CharacterPortraitStore(context, users, catalog)
    private val store = openStore()
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    )
    private suspend fun add(target: PortraitOwner, slot: PortraitSlot = PortraitSlot.NEUTRAL, input: ByteArray = png, size: Long? = null) {
        val file = File.createTempFile("portrait-import", ".png", context.cacheDir)
        try {
            file.writeBytes(input)
            if (size != null) RandomAccessFile(file, "rw").use { it.setLength(size) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            store.replace(target, slot, uri)
        } finally {
            file.delete()
        }
    }

    @After fun clean() = runBlocking {
        for (target in listOf(owner, other, sibling)) store.clear(target.userId, target.characterId)
    }

    @Test fun hideReplaceRemoveAndCleanupStayInsideOneOwner() = runBlocking {
        add(owner)
        add(owner, PortraitSlot.HAPPY)
        add(sibling)
        users.userId.value = other.userId
        add(other)
        users.userId.value = owner.userId
        store.setVisible(owner, false)
        add(owner)
        val hidden = openStore().observe(owner).first()
        assertFalse(hidden.visible)
        assertArrayEquals(png, hidden.files.getValue(PortraitSlot.NEUTRAL).readBytes())
        store.removeExpression(owner, PortraitSlot.HAPPY)
        assertEquals(setOf(PortraitSlot.NEUTRAL), store.observe(owner).first().files.keys)
        store.clear(owner.userId, owner.characterId)
        assertFalse(hidden.files.getValue(PortraitSlot.NEUTRAL).exists())
        assertTrue(openStore().observe(owner).first().files.isEmpty())
        assertTrue(openStore().observe(other).first().visible)
        assertTrue(openStore().observe(sibling).first().visible)
    }

    @Test fun oversizeImportLeavesExistingArtIntact() = runBlocking {
        add(owner)
        try {
            add(owner, size = CharacterPortraitStore.MAX_BYTES + 1)
            fail("Expected size rejection")
        } catch (_: IllegalArgumentException) { }
        val current = store.observe(owner).first()
        assertTrue(current.visible)
        assertArrayEquals(png, current.files.getValue(PortraitSlot.NEUTRAL).readBytes())
    }

    @Test fun latePickerResultsCannotRecreateDeletedCharactersOrLandInAnotherAccount() = runBlocking {
        add(owner)
        deleted = true
        store.clear(owner.userId, owner.characterId)
        try {
            add(owner)
            fail("Expected deleted character rejection")
        } catch (_: IllegalArgumentException) { }
        deleted = false
        users.userId.value = other.userId
        try {
            add(owner)
            fail("Expected old account rejection")
        } catch (_: IllegalArgumentException) { }
        assertTrue(store.observe(owner).first().files.isEmpty())
        assertTrue(store.observe(other).first().files.isEmpty())
    }

    @Test fun animatedPackageSurvivesFailedReplacementAndRemainsSeparateFromStaticArt() = runBlocking {
        val file = File.createTempFile("avatar", ".zip", context.cacheDir)
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            add(owner)
            avatarFixture(file)
            store.importAvatar(owner, uri)
            val imported = openStore().observe(owner).first()
            assertTrue(imported.visible && imported.useAvatar)
            val original = requireNotNull(imported.avatar).readBytes()
            assertNull(store.observe(other).first().avatar)
            assertNull(store.observe(sibling).first().avatar)
            for (case in 0..3) {
                when (case) {
                    0 -> file.writeText("not a zip")
                    1 -> avatarFixture(file, missingTexture = true)
                    2 -> avatarFixture(file, duplicateModel = true)
                    3 -> { avatarFixture(file); deleted = true }
                }
                try {
                    store.importAvatar(owner, uri)
                    fail("invalid or stale package $case replaced a working model")
                } catch (_: PortraitImportException) { }
                assertArrayEquals(original, requireNotNull(store.observe(owner).first().avatar).readBytes())
            }
            deleted = false
            store.useAvatar(owner, false)
            assertFalse(openStore().observe(owner).first().useAvatar)
            store.useAvatar(owner, true)
            store.clearImages(owner)
            assertTrue(store.observe(owner).first().useAvatar)
            store.setVisible(owner, false)
            assertFalse(openStore().observe(owner).first().visible)
            store.removeAvatar(owner)
            assertFalse(requireNotNull(imported.avatar).exists())
        } finally {
            file.delete()
        }
    }

    @Test fun realMeshRespondsToExpressionsAndTapMotion() {
        val file = File.createTempFile("movement", ".zip", context.cacheDir)
        try {
            avatarFixture(file)
            val a = Bitmap.createBitmap(200, 320, Bitmap.Config.ARGB_8888)
            val b = Bitmap.createBitmap(200, 320, Bitmap.Config.ARGB_8888)
            AvatarSession.open(file).use { session ->
                session.draw(a, 0.05, PortraitSlot.NEUTRAL)
                assertFalse("empty frame", a.sameAs(b))
                repeat(6) { session.draw(b, 0.1, PortraitSlot.HAPPY) }
                assertFalse("expression must move vertices", a.sameAs(b))
            }
            AvatarSession.open(file).use { session ->
                session.draw(a, 0.05, PortraitSlot.NEUTRAL, tap = true)
                repeat(7) { session.draw(b, 0.1, PortraitSlot.NEUTRAL) }
                assertFalse("touch motion must advance", a.sameAs(b))
            }
        } finally {
            file.delete()
        }
    }

    @Test fun malformedImageDoesNotDisplaceValidArt() = runBlocking {
        add(owner)
        try {
            add(owner, input = "not an image".encodeToByteArray())
            fail("Expected invalid image rejection")
        } catch (_: IllegalArgumentException) { }
        assertArrayEquals(png, store.observe(owner).first().files.getValue(PortraitSlot.NEUTRAL).readBytes())
    }
}
