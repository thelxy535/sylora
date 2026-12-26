package com.companion.cc.data.theme

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class BackdropDecodeTest {
    @Test fun publishesOnlyDecodableImagesInTheManagedDirectory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = VisualBackdropStore(context)
        val root = File(context.filesDir, "visual-backdrops")
        val before = root.listFiles().orEmpty().toSet()
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="
        )
        val reference = store.importImage(png.inputStream())
        try {
            val uri = Uri.parse(reference)
            assertEquals("file", uri.scheme)
            val image = File(requireNotNull(uri.path))
            assertEquals(root.canonicalFile, image.canonicalFile.parentFile)
            assertEquals(1, BitmapFactory.decodeFile(image.path).width)
            try {
                store.importImage(png.inputStream(0, 16))
                fail("Truncated PNG published")
            } catch (_: IllegalArgumentException) {
                assertEquals(setOf(image), root.listFiles().orEmpty().toSet() - before)
            }
        } finally {
            store.discardManaged(reference)
        }
        assertEquals(before, root.listFiles().orEmpty().toSet())
    }
}
