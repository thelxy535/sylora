package com.companion.cc.data.theme

import com.companion.cc.data.exchange.copyBounded
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Stable storage names, independent of the display language and the picked file name. */
enum class Outfit(val label: String) {
    CASUAL("休闲装"), FORMAL("正装"), SPORT("运动装"), FESTIVE("节日装")
}

/** Lives under the portrait owner's private directory; the same lock and deletion job cover both. */
data class Wardrobe(
    val outfits: Map<Outfit, File> = emptyMap(),
    val active: Outfit? = null
) {
    val selected: File? get() = outfits[active]

    companion object {
        private const val SELECTION = ".outfit"
        private fun image(dir: File, slot: Outfit) = File(dir, "outfit-${slot.name}")

        fun read(dir: File): Wardrobe {
            if (!dir.isDirectory) return Wardrobe()
            val outfits = buildMap {
                for (slot in Outfit.entries) {
                    val file = image(dir, slot)
                    if (file.isFile) put(slot, file)
                }
            }
            val selection = File(dir, SELECTION)
            val active = if (outfits.isNotEmpty() && selection.isFile) {
                val name = selection.readText()
                outfits.keys.firstOrNull { it.name == name }
            } else null
            return Wardrobe(outfits, active)
        }

        internal suspend fun replace(dir: File, slot: Outfit, input: InputStream, validate: suspend (File) -> Unit) {
            Files.createDirectories(dir.toPath())
            val pending = File(dir, ".pending") // Same scratch file as portrait imports; cleared on recovery.
            try {
                val context = currentCoroutineContext()
                pending.outputStream().use { output ->
                    input.copyBounded(output, CharacterPortraitStore.MAX_BYTES) { context.ensureActive() }
                }
                validate(pending)
                context.ensureActive()
                Files.move(pending.toPath(), image(dir, slot).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }

        internal fun select(dir: File, slot: Outfit?) {
            val selection = File(dir, SELECTION)
            if (slot == null) {
                Files.deleteIfExists(selection.toPath())
                return
            }
            require(image(dir, slot).isFile) { "请先添加这套服装" }
            val pending = File(dir, ".pending")
            try {
                pending.writeText(slot.name)
                Files.move(pending.toPath(), selection.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }

        internal fun remove(dir: File, slot: Outfit) {
            if (read(dir).active == slot) select(dir, null)
            Files.deleteIfExists(image(dir, slot).toPath())
        }
    }
}
