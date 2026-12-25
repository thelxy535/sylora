package com.companion.cc.data.theme

import java.io.File
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WardrobeTest {
    @get:Rule val root = TemporaryFolder()
    private fun dir(user: String, id: String) = File(root.root, PortraitOwner(user, id).directoryName)

    private suspend fun add(dir: File, slot: Outfit, text: String) {
        Wardrobe.replace(dir, slot, text.byteInputStream()) { require(it.readText() == text) }
    }

    @Test fun switchingAndRemovalSurviveReopensAndLeaveOriginalAndOtherOwnersAlone() = runBlocking {
        val first = dir("a:b", "../c")
        val second = dir("a", "b:../c")
        val sibling = dir("a:b", "c")
        add(first, Outfit.FORMAL, "jacket")
        add(first, Outfit.SPORT, "running")
        add(second, Outfit.SPORT, "second")
        add(sibling, Outfit.SPORT, "sibling")
        File(first, PortraitSlot.NEUTRAL.name).writeText("original")
        Wardrobe.select(first, Outfit.FORMAL)
        assertEquals("jacket", Wardrobe.read(first).selected?.readText())
        Wardrobe.select(first, Outfit.SPORT)
        Wardrobe.select(second, Outfit.SPORT)
        Wardrobe.remove(first, Outfit.FORMAL)
        assertEquals("running", Wardrobe.read(first).selected?.readText())
        Wardrobe.remove(first, Outfit.SPORT)
        assertNull(Wardrobe.read(first).selected)
        assertTrue(Wardrobe.read(first).outfits.isEmpty())
        add(first, Outfit.SPORT, "new")
        assertNull(Wardrobe.read(first).selected)
        assertEquals("original", File(first, PortraitSlot.NEUTRAL.name).readText())
        assertNull(Wardrobe.read(sibling).selected)
        assertEquals("second", Wardrobe.read(second).selected?.readText())
        Wardrobe.select(second, null)
        assertNull(Wardrobe.read(second).selected)
        assertEquals("second", Wardrobe.read(second).outfits.getValue(Outfit.SPORT).readText())
    }

    @Test fun rejectedAndOversizeImportsNeverDisplaceActiveOutfit() = runBlocking {
        val target = dir("one", "friend")
        add(target, Outfit.CASUAL, "original")
        Wardrobe.select(target, Outfit.CASUAL)
        try {
            Wardrobe.replace(target, Outfit.CASUAL, "new".byteInputStream()) { throw IllegalArgumentException("stale picker") }
            fail("rejected import")
        } catch (_: IllegalArgumentException) { }
        val endless = object : InputStream() {
            var consumed = 0L
            override fun read(): Int = error("expected block read")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                consumed += len
                check(consumed <= CharacterPortraitStore.MAX_BYTES + DEFAULT_BUFFER_SIZE)
                return len
            }
        }
        try {
            Wardrobe.replace(target, Outfit.CASUAL, endless) { fail("over-limit data reached decoder") }
            fail("expected size limit")
        } catch (_: IllegalArgumentException) { }
        assertEquals("original", Wardrobe.read(target).selected?.readText())
        assertFalse(File(target, ".pending").exists())
    }
}
