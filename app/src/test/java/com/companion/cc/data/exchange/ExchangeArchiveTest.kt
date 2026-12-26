package com.companion.cc.data.exchange

import com.companion.cc.data.theme.PortraitSlot
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExchangeArchiveTest {
    @get:Rule val files = TemporaryFolder()

    private fun archive(vararg names: String): File = files.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.setComment("private annotation")
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("{}".encodeToByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun onlyKnownSlotsAreExtractedAndNeutralComesFirst() {
        val neutral = files.newFile().apply { writeText("base") }
        val happy = files.newFile().apply { writeText("smile") }
        val target = files.newFile()
        ExchangeArchive.writePortraits(mapOf(PortraitSlot.HAPPY to happy, PortraitSlot.NEUTRAL to neutral), target)
        val result = mutableMapOf<PortraitSlot, ByteArrayOutputStream>()
        val slots = ExchangeArchive.readPortraits(target) { slot -> ByteArrayOutputStream().also { result[slot] = it } }
        assertEquals(listOf(PortraitSlot.NEUTRAL, PortraitSlot.HAPPY), slots)
        assertEquals("smile", result.getValue(PortraitSlot.HAPPY).toString())
        assertEquals("base", result.getValue(PortraitSlot.NEUTRAL).toString())
    }

    @Test fun rejectsTraversalAbsolutePathsDuplicateNamesMissingBaseAndDamagedArchives() {
        for (path in listOf("../NEUTRAL.png", "/NEUTRAL.png", "C:/NEUTRAL.png", "a\\NEUTRAL.png", "HAPPY.png", "other.png")) {
            assertThrows(Exception::class.java) { ExchangeArchive.readPortraits(archive(path)) { ByteArrayOutputStream() } }
        }
        val bad = listOf(archive("NEUTRAL.png", "neutral.png"), files.newFile().apply { writeText("not zip") },
            archive("NEUTRAL.png").apply { writeBytes(readBytes().copyOf(40)) })
        for (file in bad) assertThrows(Exception::class.java) { ExchangeArchive.readPortraits(file) { ByteArrayOutputStream() } }
    }

    @Test fun modelTransportRebuildsWithoutCommentsAndRejectsUnrelatedAttachments() {
        val names = arrayOf("model/b.model3.json", "model/b.moc3", "model/t.png")
        val target = files.newFile()
        assertEquals(3, ExchangeArchive.model(archive(*names), target))
        ZipFile(target).use { zip ->
            assertNull(zip.comment)
            assertEquals(names.toList(), zip.entries().toList().map { it.name })
        }
        for (bad in listOf("../private.png", "file:/etc.png", "model/b.exe", "chat.json", "b.model3.json", "MODEL/T.PNG")) {
            assertThrows(Exception::class.java) { ExchangeArchive.model(archive(*names, bad), files.newFile()) }
        }
    }
}
