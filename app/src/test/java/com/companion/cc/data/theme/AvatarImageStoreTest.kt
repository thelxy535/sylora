package com.companion.cc.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.companion.cc.data.local.SettingsManager
import dagger.Lazy
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AvatarImageStoreTest {
    @Test fun replacingAndClearingAvatarsPreservesTheOriginalAndAnyRemainingOwner() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val settings = SettingsManager(context, mock(), Lazy { mock() }, Lazy { mock() })
        val owner = settings.getOrCreateUserId()
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val original = File.createTempFile("avatar-", ".png", context.filesDir)
        val first = AvatarImageStore.saveBitmap(context, bitmap)
        val next = AvatarImageStore.saveBitmap(context, bitmap)
        val shared = File(requireNotNull(first.path))
        val replacement = File(requireNotNull(next.path))
        try {
            settings.saveUserAvatar(Uri.fromFile(original).toString())
            settings.saveUserAvatar(first.toString())
            assertTrue(original.isFile)
            assertTrue(shared.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
            assertNotNull(BitmapFactory.decodeFile(shared.path))
            settings.saveCompanionAvatar(owner, "muse", first.toString())
            settings.saveUserAvatar(next.toString())
            assertEquals(next.toString(), settings.userAvatarFlow.first())
            assertEquals(first.toString(), settings.getCompanionAvatarFlow("muse").first())
            assertTrue(shared.isFile)
            settings.clearCharacterData(owner, "muse")
            assertFalse(shared.exists())
            assertTrue(replacement.isFile)
            settings.saveUserAvatar(null)
            assertFalse(replacement.exists())
        } finally {
            bitmap.recycle()
            original.delete()
            shared.delete()
            replacement.delete()
        }
    }
}
