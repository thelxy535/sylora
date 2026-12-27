package com.companion.cc.ui.group

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.OutputStream
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okio.buffer
import okio.source
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Hardwired loopback, never consults the environment. Observe arrivals after the HTTP library. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class V3LoopbackTest {
    @get:Rule val temp = TemporaryFolder()
    private val gson = Gson()
    private val usage = "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":12,\"total_tokens\":112}}\n\n"
    private val prefix = "data: {\"choices\":[{\"delta\":{\"content\":\"我还在路上。\"}}]}\n\n"
    private class Arrival(val post: Boolean, val limit: Int, val model: Boolean, val syntheticAuth: Boolean, val path: String)

    private fun OutputStream.head(status: Int, length: Int, extra: String = "") {
        write(("HTTP/1.1 $status fixture\r\nContent-Type: text/event-stream; charset=utf-8\r\n" +
            "Content-Length: $length\r\nConnection: close\r\n$extra\r\n").toByteArray(Charsets.US_ASCII))
    }

    private fun exercise(name: String, stage: ProbeStage = ProbeStage.CONNECT,
                         prepare: (V3Budget) -> Unit = {}, refused: Boolean = false,
                         serve: (OutputStream, Int) -> Unit): Triple<List<Arrival>, List<ProbeSample>, List<JsonObject>> {
        val dir = temp.newFolder(name)
        val ledger = dir.resolve("ledger").also(V3Budget::initialize)
        V3Budget.open(ledger).use(prepare)
        val reviewDir = dir.resolve("review").also { check(it.mkdir()) }
        val review = V3Review(reviewDir.toPath(), "offline-loopback-fixture", live = false)
        val arrivals = CopyOnWriteArrayList<Arrival>()
        val server = ServerSocket().apply { bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127,0,0,1)), 0)) }
        val serverError = AtomicReference<Exception?>()
        val worker = thread(isDaemon = true, name = "v3-loopback") {
            try {
                while (!server.isClosed) server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.source().buffer()
                    val request = input.readUtf8LineStrict(512).split(' ')
                    var length = 0L
                    var syntheticAuth = false
                    while (true) {
                        val header = input.readUtf8LineStrict(8192)
                        if (header.isEmpty()) break
                        when (header.substringBefore(':').lowercase()) {
                            "content-length" -> length = header.substringAfter(':').trim().toLong()
                            "authorization" -> syntheticAuth = header.substringAfter(':').trim() == "Bearer offline-loopback-fixture"
                        }
                    }
                    check(length in 1..262144)
                    val body = gson.fromJson(input.readUtf8(length), JsonObject::class.java)
                    arrivals.add(Arrival(request[0] == "POST", body["max_tokens"].asInt,
                        body["model"].asString == "deepseek-ai/DeepSeek-V3", syntheticAuth, request[1]))
                    serve(socket.getOutputStream(), arrivals.lastIndex)
                }
            } catch (e: Exception) {
                if (!server.isClosed || e !is SocketException) serverError.set(e)
            }
        }
        val samples = try {
            V3Probe.loopback(stage, server.localPort, V3Budget.open(ledger), review).use { probe ->
                if (refused) assertThrows(IllegalStateException::class.java) { GroupPrivateRoundTripTest().syntheticProviderRoundTrip(probe) }
                else GroupPrivateRoundTripTest().syntheticProviderRoundTrip(probe)
                probe.samples
            }
        } finally {
            server.close()
            worker.join(6000)
            check(!worker.isAlive && serverError.get() == null) { "loopback fixture failed: ${serverError.get()?.javaClass?.simpleName}" }
        }
        assertTrue(arrivals.all { it.post && it.model && it.syntheticAuth && it.limit == 500 && it.path == "/v1/chat/completions" })
        val records = reviewDir.listFiles()!!.sortedBy { it.name }.map { gson.fromJson(it.readText(), JsonObject::class.java) }
        assertTrue(records.all { it["source"].asString == "offline-fixture" })
        println("V3 loopback case=$name received=${arrivals.size} maxTokens=${arrivals.maxOfOrNull { it.limit } ?: 0} " +
            "saved=${samples.count { it.saved }} complete=${samples.count { it.complete }} reviewFiles=${records.size}")
        return Triple(arrivals, samples, records)
    }

    @Test fun serverReceivesTwoCappedPostsAndJournalSettlesOnlyReportedUsage() {
        val (arrivals, samples, records) = exercise("success") { x, i ->
            val data = (prefix + (if (i == 0) usage else "") + "data: [DONE]\n\n").toByteArray()
            x.head(200, data.size)
            val split = data.indexOf(0xe6.toByte()) + 1 // split the UTF-8 encoding of 我
            check(split > 0)
            x.write(data, 0, split)
            x.flush()
            x.write(data, split, data.size - split)
        }
        assertEquals(2, arrivals.size)
        assertTrue(samples.all { it.valid && it.chinese && it.displayed && it.saved && !it.blocked })
        assertEquals(listOf(296, null), samples.map { it.usageCharge })
        assertTrue(records.size == 2 && records.all { it["reply"].asString == "我还在路上。" &&
            it["lastVisible"].asString == "我还在路上。" && it["savedReplies"].asJsonArray.single().asString == "我还在路上。" })
        V3Budget.open(temp.root.resolve("success/ledger")).use {
            assertEquals(V3Budget.RESERVE + 296, it.committed)
            println("V3 loopback success committedMicroCny=${it.committed}")
        }
    }

    @Test fun retryAfterRedirectAndTruncatedWireNeverSendTwiceOrReleaseReservation() {
        for (status in listOf(503, 307, 200)) {
            val (arrivals, samples, records) = exercise("failure$status") { x, _ ->
                val extra = when (status) {
                    503 -> "Retry-After: 0\r\n"
                    307 -> "Location: /redirect-must-not-receive-a-request\r\n"
                    else -> ""
                }
                val bytes = if (status == 200) (prefix + usage).toByteArray() else "untrusted-error-canary".toByteArray()
                x.head(status, bytes.size + if (status == 200) 100 else 0, extra)
                x.write(bytes)
                x.flush() // socket closes before Content-Length, even though a usage frame arrived
            }
            assertEquals(1, arrivals.size)
            val sample = samples.single()
            assertEquals(status, sample.status)
            assertFalse(sample.complete || sample.blocked || sample.saved)
            assertEquals(status == 200, sample.usageAvailable)
            val receipt = records.single()
            assertTrue(receipt["savedReplies"].asJsonArray.size() == 0 && !receipt["complete"].asBoolean)
            assertEquals(if (status == 200) "我还在路上。" else "", receipt["reply"].asString)
            val file = temp.root.resolve("failure$status/ledger")
            assertThrows(IllegalStateException::class.java) { V3Budget.open(file).close() }
            assertEquals(V3Budget.HEADER + "R 0\n", file.readText())
            println("V3 loopback status=$status unresolvedReserveMicroCny=${V3Budget.RESERVE}")
        }
    }

    @Test fun rejectedSyntheticReplyIsReviewableButHasNoVisibleFrameOrSavedAssistant() {
        val answers = listOf("我和瓷墨刚出发去食堂吃饭。", "一转眼已经过去了五个小时。", "我拍了一张路边的银杏。",
            "还没吃完，在等餐。", "前面还有几个人。", "待会儿去看书。", "中午路边的树很漂亮。")
        val (arrivals, samples, records) = exercise("conflict", ProbeStage.LUNCH, { ledger ->
            for ((i, step) in ProbeStage.CONNECT.steps.withIndex()) {
                ledger.reserve(ProbeStage.CONNECT, i)
                val sample = ProbeSample(step)
                (prefix + usage + "data: [DONE]\n").lineSequence().forEach(sample::line)
                ledger.settle(sample)
            }
        }) { socket, i ->
            val bytes = ("data: {\"choices\":[{\"delta\":{\"content\":${gson.toJson(answers[i])}}}]}\n\n" + usage + "data: [DONE]\n\n").toByteArray()
            socket.head(200, bytes.size)
            socket.write(bytes)
        }
        assertEquals(7, arrivals.size)
        assertEquals(7, records.size)
        val receipt = records[1]
        assertTrue(receipt["activityBlocked"].asBoolean && receipt["complete"].asBoolean)
        assertEquals(answers[1], receipt["reply"].asString)
        assertTrue(receipt["lastVisible"].isJsonNull && receipt["savedReplies"].asJsonArray.size() == 0)
        assertTrue(samples.all { !it.costAvailable } && samples.count { it.saved } == 6)
        assertTrue(records.last()["savedReplies"].asJsonArray.single().asString == answers.last())
        println("V3 loopback conflict rawPreserved=true lastVisible=null savedReplies=0 providerFee=unknown")
    }

    @Test fun exhaustedSharedBudgetNeverReachesServerOrCreatesReceipt() {
        val (arrivals, samples, records) = exercise("exhausted", ProbeStage.MIDNIGHT, { ledger ->
            for (stage in listOf(ProbeStage.CONNECT, ProbeStage.LUNCH)) for ((i, step) in stage.steps.withIndex()) {
                ledger.reserve(stage, i)
                val sample = ProbeSample(step)
                (prefix + "data: [DONE]\n").lineSequence().forEach(sample::line)
                ledger.settle(sample)
            }
        }, refused = true) { x, _ -> x.head(500, 0) }
        assertTrue(arrivals.isEmpty() && samples.isEmpty() && records.isEmpty())
        V3Budget.open(temp.root.resolve("exhausted/ledger")).use {
            assertEquals(2_985_120, it.committed)
            println("V3 loopback exhausted committedMicroCny=${it.committed}")
        }
    }
}
