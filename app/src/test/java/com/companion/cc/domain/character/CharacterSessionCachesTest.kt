package com.companion.cc.domain.character

import org.junit.Assert.assertEquals
import org.junit.Test

class CharacterSessionCachesTest {
    @Test fun deleteAndRecreateCannotRecoverDraftOrClearAnotherAccount() {
        val owner = "draft-test:a"
        val other = "draft-test"
        val first = CharacterSessionCaches.messageKey(owner, "b")
        val second = CharacterSessionCaches.messageKey(other, "a:b")
        try {
            CharacterSessionCaches.saveDraft(first, "本人草稿")
            CharacterSessionCaches.saveDraft(second, "其他账号")
            assertEquals("本人草稿", CharacterSessionCaches.draft(first))
            CharacterSessionCaches.clearForCharacter(owner, "b")
            assertEquals("", CharacterSessionCaches.draft(first))
            assertEquals("其他账号", CharacterSessionCaches.draft(second))
        } finally {
            CharacterSessionCaches.clearDraft(first)
            CharacterSessionCaches.clearDraft(second)
        }
    }
}
