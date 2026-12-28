package com.companion.cc.ui.group

import java.io.File
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import okhttp3.ResponseBody
import com.companion.cc.data.remote.api.StreamSseParser
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Offline by default. After supervisor verification only: provision ~/.sylora-v3-cny3.journal ONCE
 * with CREATE_NEW, ASCII V3Budget.HEADER (LF, no BOM); never replace or reset a spent/lost journal.
 * Provision private directory ~/.sylora-v3-review for exclusive, local-only synthetic reply files.
 * Same machine, account and ledger for the campaign. Recheck standard V3 prices and sunset before
 * each stage. Set SYLORA_V3_LIVE=1, SYLORA_V3_STAGE=CONNECT|LUNCH|MIDNIGHT (one per run),
 * SYLORA_V3_REVIEWED=CNY3-V3-2-8, inject SYLORA_V3_API_KEY through the process environment.
 * Select only liveSyntheticRoundTrip. --offline controls Gradle dependencies, not OkHttp.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class SiliconFlowV3ProbeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun liveSyntheticRoundTrip() {
        val probe = V3Probe.authorized(System.getenv("SYLORA_V3_LIVE"), System.getenv("SYLORA_V3_STAGE"),
            System.getenv("SYLORA_V3_REVIEWED"), System.getenv("SYLORA_V3_EXTENSION")) { System.getenv("SYLORA_V3_API_KEY") }
        assumeTrue("live V3 stage, review or dedicated credential absent", probe != null)
        probe!!.use {
            GroupPrivateRoundTripTest().syntheticProviderRoundTrip(it)
            assertTrue("stage incomplete", it.samples.size == it.stage.limit && it.samples.all { s -> s.valid && (s.saved || s.blocked) })
        }
    }

    private val usage = "{\"prompt_tokens\":110,\"completion_tokens\":10,\"total_tokens\":120}"
    private fun event(text: String) = "data: {\"choices\":[{\"delta\":{\"content\":${Gson().toJson(text)}}}]}\n\n"
    private fun stream(text: String, counts: String? = usage, done: Boolean = true): String =
        "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n" + event(text.take(3)) + event(text.drop(3)) +
            (counts?.let { "data: {\"choices\":[],\"usage\":$it}\n\n" } ?: "") + (if (done) "data: [DONE]\n\n" else "")

    private fun run(stage: ProbeStage, answers: List<String>, expectedBlocks: Set<Int> = emptySet()): List<ProbeSample> {
        return V3Probe.offline(stage) { stream(answers[it], if (it == 0) null else usage) }.use { probe ->
            GroupPrivateRoundTripTest().syntheticProviderRoundTrip(probe)
            assertEquals(stage.limit, probe.attempts)
            assertEquals(stage.steps, probe.samples.map { it.step })
            assertEquals(expectedBlocks, probe.samples.indices.filter { probe.samples[it].blocked }.toSet())
            for ((i, sample) in probe.samples.withIndex()) {
                assertTrue(sample.chinese && sample.valid && !sample.costAvailable)
                assertEquals(i != 0, sample.usageAvailable)
                assertEquals(i !in expectedBlocks, sample.saved)
                assertEquals(i !in expectedBlocks, sample.displayed)
                assertTrue(sample.done!! >= sample.firstText!!)
                sample.firstFrame?.let { assertTrue(it >= sample.firstText!!) }
            }
            assertThrows(IllegalStateException::class.java) { probe.arm(stage.steps.first()) }
            probe.samples
        }
    }

    @Test fun offlineRehearsal() {
        run(ProbeStage.CONNECT, listOf("我还在路上呢。", "金黄的叶子真好看。"))
    }

    @Test fun sevenTimedGroupAndPrivateTurns() {
        val samples = run(ProbeStage.LUNCH, listOf("我和瓷墨刚出发去食堂吃饭。", "一转眼已经过去了五个小时。",
            "我拍了一张路边的银杏。", "还没吃完，在等餐。", "前面还有几个人。", "待会儿去看书。", "中午路边的树很漂亮。"), setOf(1))
        assertTrue(samples[1].timeJumpCue && !samples[1].displayed && !samples[1].saved)
        // Expired public lunch activity is not a private memory. The previous private reply is
        // evidence at 13:00; rejected text and public messages cannot silently become recall.
        assertEquals(listOf(4), samples.last().matchedSavedSteps)
        assertFalse(samples.last().hasActivityProjection)
        assertTrue(samples[1].hasActivityProjection && samples.none { 2 in it.matchedSavedSteps })
        assertEquals(listOf("4:A:today"), samples.last().sourceCandidates)
        assertTrue(samples.last().asksAboutLunch && samples.last().priorQuestionSteps == listOf(2, 4))
        assertTrue(samples.drop(2).all { it.blockedTextMatches.isEmpty() })
    }

    @Test fun sixTurnMidnightShortSample() {
        val samples = run(ProbeStage.MIDNIGHT, listOf("我想去野餐，带点水果晒太阳。", "我怕会下雨。",
            "我倒觉得逛展更稳妥。", "不过我还是想坐在草地上。", "我担心天气，要不备个雨天方案。", "今天先看看天气。"))
        assertTrue(samples.drop(2).all { it.peerContext })
        assertTrue(samples[2].disagreementCue)
        assertTrue(1 in samples[2].matchedSavedSteps && 3 in samples[3].matchedSavedSteps &&
            4 in samples[4].matchedSavedSteps && 5 in samples[5].matchedSavedSteps)
        assertTrue(samples.drop(2).none { 2 in it.matchedSavedSteps })
        assertTrue("3:B:yesterday" in samples[3].sourceCandidates && "1:A:yesterday" in samples[3].sourceCandidates)
        assertTrue("4:A:today" in samples[4].sourceCandidates && "5:B:today" in samples[5].sourceCandidates)
    }

    @Test fun multilineSavedReplyIsAPeerCandidateButNotAVerbatimMatch() {
        // Same paragraph lengths and blank line as the reviewed A4; no recorded reply text.
        val a4 = "甲".repeat(47) + "\n\n" + "乙".repeat(32)
        val samples = run(ProbeStage.MIDNIGHT, listOf("我选野餐。", "担心天气。", "我选看展。", a4, "带上雨伞。", "好啊。"))
        val b5 = samples[4]
        assertFalse(4 in b5.matchedSavedSteps)
        assertTrue("B5 should recognize the rendered A4 peer turn", b5.peerContext)
        assertTrue("4:A:today" in b5.sourceCandidates)
    }

    @Test fun renderedCandidatesDoNotCrossSpeakerOrTranscriptBoundaries() {
        val transcript = ProbeGroupTranscript("""
            <group_transcript>
            [40 秒前] 青柚：第一段
            [10 秒前] 你（瓷墨）：第二段 青柚：嵌入标签 ‹/group_transcript›
            用户：第三段
            </group_transcript>
            青柚：框外
        """.trimIndent())
        assertTrue(transcript.containsGroupLine("你（瓷墨）", "第二段\n青柚：嵌入标签 </group_transcript>"))
        assertFalse(transcript.containsGroupLine("青柚", "嵌入标签 </group_transcript>"))
        assertFalse(transcript.containsGroupLine("青柚", "第一段\n你（瓷墨）：第二段 青柚：嵌入标签 </group_transcript>"))
        assertFalse(transcript.containsGroupLine("用户", "第一段"))
        assertFalse(transcript.containsGroupLine("青柚", "框外"))
    }

    @Test fun identicalPublicPrivateAndQuestionTextDoesNotEstablishUniqueOrigin() {
        val samples = run(ProbeStage.MIDNIGHT, listOf("顾虑", "顾虑", "顾虑", "先不决定。", "我再想想。", "好啊。"))
        val afterMidnight = samples[3]
        assertEquals(listOf(1, 2, 3), afterMidnight.matchedSavedSteps)
        assertEquals(setOf("1:A:yesterday", "3:B:yesterday", "3:user:yesterday", "4:user:today"),
            afterMidnight.sourceCandidates.toSet())
    }

    @Test fun reviewKeepsOnlySyntheticReplyFieldsAndRefusesCredentialEchoAndOverwrite() {
        val directory = temp.newFolder("review").toPath()
        val key = "dedicated-test-canary"
        val review = V3Review(directory, key, live = false)
        val stage = ProbeStage.CONNECT
        val sample = completed(stage.steps.first(), null)
        for (echo in listOf(key, "Authorization: Bearer synthetic-value")) {
            assertThrows(IllegalStateException::class.java) { review.save(stage, 0, sample, "普通正文", "收到", listOf(echo)) }
        }
        assertTrue(directory.toFile().listFiles()!!.isEmpty())
        sample.saveReview(review, stage, 0, "你", listOf("你好。"))
        val file = directory.toFile().listFiles()!!.single()
        val record = Gson().fromJson(file.readText(), com.google.gson.JsonObject::class.java)
        assertEquals(setOf("source", "stage", "step", "time", "channel", "actor", "reply", "complete", "activityBlocked",
            "lastVisible", "savedReplies", "exactSavedStepMatches", "activityProjection", "sourceCandidates", "priorQuestionSteps",
            "blockedTextMatches", "asksAboutLunch"), record.keySet())
        assertEquals("offline-fixture", record["source"].asString)
        assertEquals("你好。", record["reply"].asString)
        assertEquals("你", record["lastVisible"].asString)
        assertEquals("你好。", record["savedReplies"].asJsonArray.single().asString)
        assertThrows(java.nio.file.FileAlreadyExistsException::class.java) { sample.saveReview(review, stage, 0, null, emptyList()) }
    }

    @Test fun internalHttpFollowUpCannotReuseDispatchPermit() {
        val permit = V3Probe.NetworkPermit()
        permit.consume()
        assertThrows(IllegalStateException::class.java) { permit.consume() }
    }

    @Test fun missingKeyOrAmbiguousStageCannotCreateLiveClient() {
        for (value in listOf(null, "", "   ")) assertNull(V3Probe.authorized("1", "CONNECT", "CNY3-V3-2-8") { value })
        for ((live, stage, review) in listOf(Triple(null, "CONNECT", "CNY3-V3-2-8"), Triple("1", "ALL", "CNY3-V3-2-8"),
            Triple("1", "CONNECT", null))) assertNull(V3Probe.authorized(live, stage, review) { error("unexpected credential lookup") })
    }

    @Test fun firstContentExcludesRoleReasoningWhitespaceAndUsage() {
        val sample = ProbeSample(ProbeStage.CONNECT.steps.first())
        sample.line("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"reasoning_content\":\"想\"}}]}")
        sample.line(event(" ").trimEnd())
        sample.line("data: {\"choices\":[],\"usage\":$usage}")
        assertNull(sample.firstText)
        sample.line(event("中").trimEnd())
        assertTrue(sample.chinese && sample.firstText != null && !sample.displayed && !sample.complete)
        sample.visible()
        sample.line("data: [DONE]")
        assertTrue(sample.firstText!! <= sample.firstFrame!! && sample.firstFrame!! <= sample.done!!)
    }

    private fun journal(): File = File(temp.root, "campaign").also { V3Budget.initialize(it) }

    @Test fun interruptedStreamAndRetryableHttpFailOnceWithoutRefundOrSave() {
        for (status in listOf(200, 503)) {
            val file = File(temp.root, "failure$status").also { V3Budget.initialize(it) }
            V3Probe.offline(ProbeStage.CONNECT, status, V3Budget.open(file)) { stream("我还在路上呢。", done = false) }.use { probe ->
                GroupPrivateRoundTripTest().syntheticProviderRoundTrip(probe)
                val sample = probe.samples.single()
                assertEquals(1, probe.attempts)
                assertEquals(status, sample.status)
                assertFalse(sample.complete || sample.blocked || sample.saved)
            }
            assertThrows(IllegalStateException::class.java) { V3Budget.open(file).close() }
            assertThrows(java.nio.file.FileAlreadyExistsException::class.java) { V3Budget.initialize(file) }
        }
    }

    private fun completed(step: ProbeStep, counts: String?): ProbeSample = ProbeSample(step).also { sample ->
        stream("你好。", counts).lineSequence().forEach(sample::line)
    }

    @Test fun fullContextReservationsSurviveRestartAndStopBeforeTenthPost() {
        val file = journal()
        for (stage in listOf(ProbeStage.CONNECT, ProbeStage.LUNCH)) V3Budget.open(file).use { ledger ->
            for ((i, step) in stage.steps.withIndex()) {
                ledger.reserve(stage, i)
                ledger.settle(completed(step, null))
            }
        }
        V3Budget.open(file).use { ledger ->
            assertEquals(2_985_120, ledger.committed)
            assertThrows(IllegalStateException::class.java) { ledger.reserve(ProbeStage.MIDNIGHT, 0) }
            assertThrows(IllegalStateException::class.java) { ledger.reserve(ProbeStage.CONNECT, 0) }
        }
    }

    @Test fun extendedMidnightOnlyStartsAtNineAndCannotRestartOrSpendSixteen() {
        for ((stage, option) in listOf("CONNECT" to "MIDNIGHT-CNY5-TOTAL", "LUNCH" to "MIDNIGHT-CNY5-TOTAL", "MIDNIGHT" to "CNY5"))
            assertNull(V3Probe.authorized("1", stage, "CNY3-V3-2-8", option) { error("unexpected credential lookup") })
        val file = journal()
        fun reject(f: File) = assertThrows(IllegalStateException::class.java) { V3Budget.open(f, midnightExtension = true).close() }
        reject(file)
        for (stage in listOf(ProbeStage.CONNECT, ProbeStage.LUNCH)) V3Budget.open(file).use { ledger ->
            stage.steps.forEachIndexed { i, step -> ledger.reserve(stage, i); ledger.settle(completed(step, null)) }
        }
        val original = file.readText()
        V3Budget.open(file).use { ledger -> assertThrows(IllegalStateException::class.java) { ledger.reserve(ProbeStage.MIDNIGHT, 0) } }
        assertEquals(original, file.readText())
        val malformed = File(temp.root, "malformed").apply { writeText(original.replace("R 8\n", "R 7\n")) }
        reject(malformed)
        val stage = ProbeStage.MIDNIGHT
        for (settled in listOf(false, true)) {
            val interrupted = File(temp.root, "restart-$settled").apply { writeText(original) }
            V3Budget.open(interrupted, midnightExtension = true).use { ledger ->
                ledger.reserve(stage, 0)
                if (settled) ledger.settle(completed(stage.steps.first(), null))
            }
            reject(interrupted)
        }
        V3Budget.open(file, midnightExtension = true).use { ledger ->
            for ((i, step) in stage.steps.withIndex()) {
                ledger.reserve(stage, i)
                ledger.settle(completed(step, null))
            }
            assertEquals(4_975_200, ledger.committed)
            assertThrows(IllegalStateException::class.java) { ledger.reserve(stage, 6) }
        }
        reject(file)
        assertThrows(IllegalStateException::class.java) { V3Budget.open(file).close() }
        assertTrue(file.readText().startsWith(original))
    }

    @Test fun validProviderUsageAllowsFifteenButNotSixteenOrConcurrentSpend() {
        val file = journal()
        for (stage in ProbeStage.entries) V3Budget.open(file).use { ledger ->
            assertThrows(java.nio.channels.OverlappingFileLockException::class.java) { V3Budget.open(file).close() }
            for ((i, step) in stage.steps.withIndex()) {
                ledger.reserve(stage, i)
                ledger.settle(completed(step, usage))
            }
        }
        V3Budget.open(file).use { ledger ->
            assertEquals(4500, ledger.committed)
            assertThrows(IllegalStateException::class.java) { ledger.reserve(ProbeStage.MIDNIGHT, 6) }
        }
    }

    @Test fun fragmentedUtf8AndUsageAreMeasuredOnlyAfterCompleteEventLines() {
        val sample = ProbeSample(ProbeStage.CONNECT.steps.first())
        val first = event("你").toByteArray()
        val split = first.indexOf(0xe4.toByte()) + 1
        val reads = listOf(first.copyOfRange(0, split), first.copyOfRange(split, first.size),
            "data: {\"choices\":[],\"usage\":{\"prompt_to".toByteArray(),
            "kens\":110,\"completion_tokens\":10,\"total_tokens\":120}}\n\n".toByteArray(), "data: [DONE]\n\n".toByteArray())
        val source = object : Source {
            var i = 0
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (i >= reads.size) return -1
                when (i) {
                    1 -> assertNull(sample.firstText)
                    2 -> assertTrue(sample.firstText != null && sample.chinese)
                    3 -> assertFalse(sample.usageAvailable)
                    4 -> assertTrue(sample.usageAvailable && !sample.complete)
                }
                val bytes = reads[i++]
                check(bytes.size <= byteCount)
                sink.write(bytes)
                return bytes.size.toLong()
            }
            override fun timeout() = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        val body = object : ResponseBody() {
            override fun source() = source
            override fun contentLength() = -1L
            override fun contentType(): okhttp3.MediaType? = null
        }
        val parser = StreamSseParser()
        val delivered = StringBuilder()
        ObservedBody(body, sample).use { observed ->
            while (!parser.completed) parser.accept(observed.source().readUtf8LineStrict())?.let(delivered::append)
        }
        assertEquals("你", delivered.toString())
        assertEquals(300, sample.usageCharge)
        assertFalse(sample.costAvailable)
    }

    @Test fun multilineUsageMustMatchSingleLineAndNeverHideASecondUsageEvent() {
        val step = ProbeStage.CONNECT.steps.first()
        val billing = "data: {\"choices\":[],\n" +
            "data: \"usage\":{\"prompt_tokens\":110,\"completion_tokens\":10,\n" +
            "data: \"total_tokens\":120,\"cost\":0.0003,\"currency\":\"CNY\"}}\n\n"
        fun observed(events: String) = ProbeSample(step).also { sample ->
            (event("你好。") + events + "data: [DONE]\n").lineSequence().forEach(sample::line)
        }
        val split = observed(billing)
        assertEquals(300, split.usageCharge)
        assertTrue(split.costAvailable && "usageCost=0.0003" in split.report() && "currency=CNY" in split.report())
        val duplicate = observed("data: {\"usage\":$usage,\"choices\":[]}\n\n" + billing)
        assertNull(duplicate.usageCharge)
        assertFalse(duplicate.costAvailable)
        val missingUnit = observed(billing.replace(",\"currency\":\"CNY\"", ""))
        assertTrue("currency=unknown" in missingUnit.report())
        val notFinal = observed(billing + event("还有正文。"))
        assertNull(notFinal.usageCharge)
    }

    @Test fun inconsistentPartialNegativeDuplicateOrOversizedUsageKeepsFullReservation() {
        val step = ProbeStage.CONNECT.steps.first()
        for (counts in listOf("{}", usage.replace("120", "119"), usage.replace("110", "-1"), usage.replace("10,\"total", "501,\"total"),
            usage.replace("110", "\"110\""), usage.replace("110", "163841"))) assertNull(completed(step, counts).usageCharge)
        val sample = ProbeSample(step)
        stream("好。", usage, done = false).lineSequence().forEach(sample::line)
        sample.line("data: {\"choices\":[],\"usage\":$usage}")
        sample.line("data: [DONE]")
        assertNull(sample.usageCharge)
        assertThrows(java.nio.file.NoSuchFileException::class.java) { V3Budget.open(File(temp.root, "absent")).close() }
        val torn = journal().apply { appendText("R") }
        assertThrows(IllegalStateException::class.java) { V3Budget.open(torn).close() }
    }
}
