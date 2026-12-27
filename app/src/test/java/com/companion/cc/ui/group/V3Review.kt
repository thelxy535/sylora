package com.companion.cc.ui.group

import com.google.gson.GsonBuilder
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.*

/** Deliberately separate from stdout, HTTP and the budget journal. Only synthetic reply fields. */
internal class V3Review(private val directory: Path, private val credential: String, private val live: Boolean) {
    init {
        val resolved = directory.toRealPath()
        check(resolved == directory.toAbsolutePath().normalize() && !resolved.startsWith(Path.of("").toRealPath())) {
            "V3 review directory must be provisioned outside the checkout"
        }
    }

    fun save(stage: ProbeStage, index: Int, sample: ProbeSample, raw: String, shown: String?, saved: List<String>) {
        val fields = listOfNotNull(raw, shown) + saved
        check(fields.none { credential in it || SECRET.containsMatchIn(it) }) { "V3 sample withheld: credential-like content" }
        val record = mapOf("source" to if (live) "live-synthetic" else "offline-fixture", "stage" to stage.name, "step" to index + 1,
            "time" to stage.dateTime(sample.step).toString(), "channel" to if (sample.step.privateChat) "private" else "group",
            "actor" to if (sample.step.peer) "B" else "A", "reply" to raw, "complete" to sample.complete,
            "activityBlocked" to sample.blocked, "lastVisible" to shown, "savedReplies" to saved,
            "exactSavedStepMatches" to sample.matchedSavedSteps, "activityProjection" to sample.hasActivityProjection,
            "sourceCandidates" to sample.sourceCandidates, "priorQuestionSteps" to sample.priorQuestionSteps,
            "blockedTextMatches" to sample.blockedTextMatches, "asksAboutLunch" to sample.asksAboutLunch)
        val target = directory.resolve("sylora-v3-${stage.name}-${index + 1}.json")
        val acl = Files.getFileAttributeView(directory, AclFileAttributeView::class.java, NOFOLLOW_LINKS)
        val user = acl?.let { directory.fileSystem.userPrincipalLookupService.lookupPrincipalByName(System.getProperty("user.name")) }
        val attribute: FileAttribute<*> = if (user != null) {
            val entry = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(user)
                .setPermissions(AclEntryPermission.values().toSet()).build()
            object : FileAttribute<List<AclEntry>> {
                override fun name() = "acl:acl"
                override fun value() = listOf(entry)
            }
        } else PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        FileChannel.open(target, setOf(CREATE_NEW, WRITE), attribute).use { file ->
            if (user != null) {
                val targetAcl = Files.getFileAttributeView(target, AclFileAttributeView::class.java, NOFOLLOW_LINKS)
                targetAcl.acl = listOf(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(user)
                    .setPermissions(AclEntryPermission.values().toSet()).build())
                check(targetAcl.acl.none { it.type() == AclEntryType.ALLOW && it.principal() != user })
            }
            val bytes = ByteBuffer.wrap(JSON.toJson(record).toByteArray(Charsets.UTF_8))
            while (bytes.hasRemaining()) check(file.write(bytes) > 0)
            file.force(true)
        }
    }

    private companion object {
        val JSON = GsonBuilder().serializeNulls().create()
        val SECRET = Regex("(?i)\\b(?:bearer\\s+\\S+|sk-[a-z0-9_-]{8,}|authorization\\s*:|api[_-]?key\\s*[:=])")
    }
}
