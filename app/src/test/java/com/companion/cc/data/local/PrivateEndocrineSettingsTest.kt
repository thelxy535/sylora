package com.companion.cc.data.local

import com.companion.cc.domain.character.EndocrineMode
import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PrivateEndocrineSettingsTest {
    private fun settings() = SettingsManager(RuntimeEnvironment.getApplication(), mock(), Lazy { mock() }, Lazy { mock() })

    @Test fun onlyTheEnabledOwnerAndCharacterCanRecordAndTurningOffForgetsIt() = runBlocking {
        val store = settings()
        val owner = store.getOrCreateUserId()
        val ids = listOf("event", "event:sibling")
        try {
            for (id in ids) {
                assertFalse(store.setRecoveryAt(owner, id, 10L))
                assertTrue(store.setPrivateEndocrine(owner, id, EndocrineMode.CYCLIC, 20_000L))
                assertTrue(store.setRecoveryAt(owner, id, 20L))
            }
            val reopened = settings()
            assertEquals(20L, reopened.privatePanelPrefs(owner, ids.first()).first()?.recordedAt)
            assertNull(reopened.privatePanelPrefs("$owner-alt", ids.first()).first())
            assertFalse(reopened.setRecoveryAt("$owner-alt", ids.first(), null))
            assertTrue(store.setRecoveryAt(owner, ids.first(), null))
            assertNull(store.privatePanelPrefs(owner, ids.first()).first()!!.recordedAt)
            assertTrue(store.setRecoveryAt(owner, ids.first(), 30L))
            assertTrue(store.setPrivateEndocrine(owner, ids.first(), EndocrineMode.OFF, 20_000L))
            assertFalse(store.setRecoveryAt(owner, ids.first(), 35L))
            assertTrue(store.setPrivateEndocrine(owner, ids.first(), EndocrineMode.DIURNAL, 20_001L))
            assertNull(store.privatePanelPrefs(owner, ids.first()).first()!!.recordedAt)
            assertEquals(20L, store.privatePanelPrefs(owner, ids.last()).first()?.recordedAt)
            store.clearCharacterData(owner, ids.last())
            assertTrue(store.setPrivateEndocrine(owner, ids.last(), EndocrineMode.DIURNAL, 20_001L))
            assertNull(store.privatePanelPrefs(owner, ids.last()).first()!!.recordedAt)
        } finally { ids.forEach { store.clearCharacterData(owner, it) } }
    }

    @Test fun reopeningAndReselectingCyclicPreserveTheAnchorButChangingModesRestartsIt() = runBlocking {
        val store = settings()
        val owner = store.getOrCreateUserId()
        val character = "muse"
        try {
            assertNull(store.privateEndocrine(owner, character).first())
            assertTrue(store.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_000L))
            val reopened = settings()
            assertEquals(owner, reopened.getOrCreateUserId())
            val selection = reopened.privateEndocrine(owner, character)
            assertEquals(EndocrineMode.CYCLIC to 20_000L, selection.first())
            assertTrue(reopened.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_005L))
            assertEquals(EndocrineMode.CYCLIC to 20_000L, selection.first())
            assertTrue(reopened.setPrivateEndocrine(owner, character, EndocrineMode.DIURNAL, 20_006L))
            assertEquals(EndocrineMode.DIURNAL to 20_006L, selection.first())
            assertTrue(reopened.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_007L))
            assertEquals(EndocrineMode.CYCLIC to 20_007L, selection.first())
        } finally {
            store.clearCharacterData(owner, character)
        }
    }

    @Test fun staleOwnerCannotReadChangeOrClearTheCurrentSelection() = runBlocking {
        val store = settings()
        val owner = store.getOrCreateUserId()
        val character = "iris"
        val other = "other-$owner"
        try {
            assertTrue(store.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_010L))
            assertNull(store.privateEndocrine(other, character).first())
            assertFalse(store.setPrivateEndocrine(other, character, EndocrineMode.DIURNAL, 20_011L))
            assertFalse(store.setPrivateEndocrine(other, character, EndocrineMode.OFF, 20_012L))
            store.clearCharacterData(other, character)
            assertEquals(EndocrineMode.CYCLIC to 20_010L, store.privateEndocrine(owner, character).first())
        } finally {
            store.clearCharacterData(owner, character)
        }
    }

    @Test fun turningOffAndDeletingOnlyClearTheSelectedCharacter() = runBlocking {
        val store = settings()
        val owner = store.getOrCreateUserId()
        val character = "luna"
        val sibling = "luna:alt"
        try {
            assertTrue(store.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_020L))
            assertNull(store.privateEndocrine(owner, sibling).first())
            assertTrue(store.setPrivateEndocrine(owner, sibling, EndocrineMode.DIURNAL, 20_021L))
            assertTrue(store.setPrivateEndocrine(owner, character, EndocrineMode.OFF, 20_022L))
            val reopened = settings()
            assertNull(reopened.privateEndocrine(owner, character).first())
            assertEquals(EndocrineMode.DIURNAL to 20_021L, reopened.privateEndocrine(owner, sibling).first())
            assertTrue(reopened.setPrivateEndocrine(owner, character, EndocrineMode.CYCLIC, 20_023L))
            assertEquals(EndocrineMode.CYCLIC to 20_023L, reopened.privateEndocrine(owner, character).first())
            reopened.clearCharacterData(owner, character)
            assertNull(store.privateEndocrine(owner, character).first())
            assertEquals(EndocrineMode.DIURNAL to 20_021L, store.privateEndocrine(owner, sibling).first())
        } finally {
            store.clearCharacterData(owner, character)
            store.clearCharacterData(owner, sibling)
        }
    }
}
