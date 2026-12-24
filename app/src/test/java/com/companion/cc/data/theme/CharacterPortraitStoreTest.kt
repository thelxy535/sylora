package com.companion.cc.data.theme

import android.content.Context
import android.net.Uri
import com.companion.cc.domain.character.CharacterCatalog
import com.companion.cc.domain.identity.CurrentUserProvider
import com.companion.cc.domain.model.ChatCharacter
import java.io.InputStream
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
// Robolectric 4.10's native decoder rejects every file descriptor on API 28–29.
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CharacterPortraitStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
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
    private val uri = Uri.parse("content://local.portrait.test/picked")
    private val png = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
    )
    private suspend fun add(target: PortraitOwner, slot: PortraitSlot = PortraitSlot.NEUTRAL, input: InputStream = png.inputStream()) {
        shadowOf(context.contentResolver).registerInputStream(uri, input)
        store.replace(target, slot, uri)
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
        val oversized = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = len
        }
        try {
            add(owner, input = oversized)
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

    @Test fun malformedImageDoesNotDisplaceValidArt() = runBlocking {
        add(owner)
        try {
            add(owner, input = "not an image".byteInputStream())
            fail("Expected invalid image rejection")
        } catch (_: IllegalArgumentException) { }
        assertArrayEquals(png, store.observe(owner).first().files.getValue(PortraitSlot.NEUTRAL).readBytes())
    }
}
