package com.companion.cc.domain.update

import com.companion.cc.data.update.UpdateRejected
import com.companion.cc.data.update.verifyStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class AppReleaseTest {
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private fun item(tag: String, preview: Boolean = '-' in tag, draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$preview,"body":"更新说明",
         "assets":[{"name":"sylora-$tag-android-release.apk","size":3,"digest":"sha256:$hash"}]}
    """

    @Test fun selectsNewestByNumericVersionAndChannelNotListOrder() {
        val list = listOf(item("v0.1.0-beta.10"), item("v0.0.99"), item("v0.1.0-beta.2"),
            item("v0.2.0", draft = true), item("v0.0.98"), item("v0.1.0-beta.1", preview = false))
            .joinToString(",", "[", "]")
        val stable = selectRelease(list, "0.0.94-beta.1", false)!!
        assertEquals("v0.0.99", stable.tag)
        assertEquals("更新说明", stable.notes)
        assertEquals("https://github.com/thelxy535/sylora/releases/download/v0.0.99/sylora-v0.0.99-android-release.apk", stable.apkUrl)
        assertEquals("v0.1.0-beta.10", selectRelease(list, "0.0.99", true)?.tag)
        assertNull(selectRelease(list, "0.1.0", true))
        assertNull(selectRelease(list, "0.0.99", false))
    }

    @Test fun betaToStableAndStableToBeta() {
        val list = "[${item("v1.0.0-rc.3")},${item("v1.0.0")},${item("v1.1.0", preview = true)}]"
        assertEquals("v1.0.0", selectRelease(list, "1.0.0-beta.2", false)?.tag)
        assertNull(selectRelease("[${item("v1.1.0-rc.1")}]", "1.0.0", false))
        assertNull(selectRelease("[${item("v1.0.0-beta.3")}]", "1.0.0-rc.1", true))
    }

    @Test fun refusesUnverifiedAssets() {
        val valid = item("v1.0.0")
        for (bad in listOf(valid.replace(hash, "bad"), valid.replace("release.apk", "debug.apk"),
            valid.replace(":3,", ":999999999,"), item("v1.0.0/other"))) {
            assertNull(selectRelease("[$bad]", "0.1.0", true))
        }
    }

    @Test fun installedIdentityAndVersionMustAgree() {
        val current = ApkIdentity("com.companion.cc", "0.0.95", 29, setOf("certificate"), 26, false)
        val newer = current.copy(versionName = "0.0.96", code = 30)
        assertTrue(compatibleUpdate(current, newer, "v0.0.96", 28))
        for (other in listOf(newer.copy(packageName = "com.companion.cc.debug"), newer.copy(signers = setOf("other")),
            newer.copy(signers = emptySet()), newer.copy(versionName = "0.0.97"), newer.copy(code = 29),
            newer.copy(debuggable = true), newer.copy(minSdk = 29))) {
            assertFalse(compatibleUpdate(current, other, "v0.0.96", 28))
        }
    }

    @Test fun streamRequiresExactLengthAndDigest() {
        val target = AppRelease("v1.0.0", "", 3, hash)
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        runBlocking { verifyStream("abc".byteInputStream(), target, output) { progress.add(it) } }
        assertEquals("abc", output.toString("UTF-8"))
        assertEquals(100, progress.last())
        for (input in listOf("ab", "abcd", "abd")) {
            assertThrows(UpdateRejected::class.java) { runBlocking { verifyStream(input.byteInputStream(), target) } }
        }
    }

    @Test fun automaticChecksRequireOptInAndAreRateLimited() {
        assertFalse(shouldCheck(false, 0, CHECK_INTERVAL))
        assertTrue(shouldCheck(true, 0, 100))
        assertFalse(shouldCheck(true, 100, CHECK_INTERVAL + 99))
        assertTrue(shouldCheck(true, 100, CHECK_INTERVAL + 100))
        assertTrue(shouldCheck(true, 200, 100))
    }
}
