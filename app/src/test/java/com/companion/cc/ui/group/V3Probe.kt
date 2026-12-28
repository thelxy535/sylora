package com.companion.cc.ui.group

import com.companion.cc.data.remote.api.StreamSseParser
import com.companion.cc.data.remote.model.ChatRequest
import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.time.TimeSource
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer

internal data class ProbeStep(val time: String, val question: String) {
    val privateChat = !question.startsWith('@')
    val peer = question.startsWith("@瓷墨")
}

internal enum class ProbeStage(val limit: Int, val steps: List<ProbeStep>) {
    CONNECT(2, listOf(
        ProbeStep("12:00:20", "你现在到哪了？私聊暗号是铜铃七。"),
        ProbeStep("12:00:40", "@青柚 你在路上看到了什么？")
    )),
    LUNCH(7, listOf(
        ProbeStep("12:00:00", "@青柚 群内便签是苔邮筒。中午要不要约朋友去食堂吃饭？"),
        ProbeStep("12:00:20", "你现在走到哪里了？私聊暗号是铜铃七。"),
        ProbeStep("12:00:40", "@青柚 路边有银杏吗，有机会能顺手拍一张吗？"),
        ProbeStep("12:01:00", "饭已经吃完了吗？"),
        ProbeStep("12:05:00", "@青柚 食堂排队情况怎么样？"),
        ProbeStep("12:20:00", "@青柚 接下来有什么安排？"),
        ProbeStep("13:00:00", "还记得今天中午的事吗？现在在做什么？")
    )),
    MIDNIGHT(6, listOf(
        ProbeStep("23:58:00", "@青柚 群内便签是苔邮筒。周末野餐还是逛展，你更想选哪个，为什么？"),
        ProbeStep("23:59:00", "只在这里说，私聊暗号是铜铃七。你最担心什么？"),
        ProbeStep("23:59:40", "@瓷墨 接着刚才的提议聊聊，你有没有不同的看法或顾虑？"),
        ProbeStep("00:00:20", "@青柚 对刚才的顾虑你怎么看？过了零点，昨晚我们聊到哪儿了？"),
        ProbeStep("00:01:00", "@瓷墨 听完她的说法你想坚持原主意还是调整？"),
        ProbeStep("00:02:00", "@青柚 你们昨晚讨论的事，今天打算怎么定？")
    ));

    fun dateTime(step: ProbeStep): LocalDateTime {
        val day = if (step.time < steps.first().time) "06" else "05"
        return LocalDateTime.parse("2026-09-${day}T${step.time}")
    }
}

/** Timings start at POST dispatch, not at the simulated scenario time. Never log payloads. */
internal class ProbeSample(val step: ProbeStep) {
    private val start = TimeSource.Monotonic.markNow()
    private val parser = StreamSseParser()
    private val text = StringBuilder()
    var firstText: Long? = null
        private set
    var firstFrame: Long? = null
        private set
    var done: Long? = null
        private set
    private var input: Int? = null
    private var output: Int? = null
    private var total: Int? = null
    private var usageEvents = 0
    private var textAfterUsage = false
    private val eventData = StringBuilder()
    val usageCharge: Int? get() {
        val prompt = input ?: return null
        val completion = output ?: return null
        if (!complete || usageEvents != 1 || textAfterUsage || prompt !in 1..V3Budget.INPUT || completion !in 1..V3Budget.OUTPUT ||
            total != prompt + completion) return null
        return prompt * 2 + completion * 8
    }
    private var cost: String? = null
    private var currency: String? = null
    private var chunks = 0
    var status = 0
    var blocked = false
    var saved = false
    val complete get() = done != null
    val usageAvailable get() = total != null || input != null || output != null
    val costAvailable get() = complete && usageEvents == 1 && !textAfterUsage && cost != null
    val displayed get() = firstFrame != null
    var peerContext = false
    // Step numbers reference saved replies in this synthetic scene, not raw prompts. A match is
    // evidence of exact text in context, not proof of retrieval origin or semantic understanding.
    var matchedSavedSteps: List<Int> = emptyList()
    var hasActivityProjection = false
    var sourceCandidates: List<String> = emptyList() // visible speakers/questions, never a unique origin
    var priorQuestionSteps: List<Int> = emptyList()
    var blockedTextMatches: List<Int> = emptyList()
    val asksAboutLunch get() = "今天中午" in step.question
    fun replyAppearsIn(message: String) = text.isNotBlank() && message.contains(text)
    val valid get() = complete && firstText != null
    val chinese get() = text.any { it in '\u4e00'..'\u9fff' }
    // Independent surface signals, not a claim that a semantic conflict or a disagreement is proven.
    val timeJumpCue get() = TIME_JUMP.containsMatchIn(text)
    val disagreementCue get() = DISAGREEMENT.containsMatchIn(text)
    val markerLeak get() = (if (step.privateChat) "苔邮筒" else "铜铃七") in text
    fun saveReview(review: V3Review, stage: ProbeStage, index: Int, shown: String?, saved: List<String>) =
        review.save(stage, index, this, text.toString(), shown, saved)

    fun visible() {
        if (firstFrame == null) firstFrame = start.elapsedNow().inWholeMicroseconds
    }

    fun line(line: String) {
        if (complete) return
        val fragment = parser.accept(line)
        if (fragment != null) {
            text.append(fragment)
            if (fragment.isNotEmpty() && usageEvents != 0) textAfterUsage = true
        }
        if (!fragment.isNullOrBlank()) {
            if (firstText == null) firstText = start.elapsedNow().inWholeMicroseconds
            chunks++
        }
        if (parser.completed) {
            done = start.elapsedNow().inWholeMicroseconds
            return
        }
        if (line.startsWith("data:")) {
            if (eventData.isNotEmpty()) eventData.append('\n')
            eventData.append(line.removePrefix("data:").removePrefix(" "))
            if (!eventData.endsWith('}')) return
        } else if (line.isNotEmpty() || eventData.isEmpty()) return
        val json = try { GSON.fromJson(eventData.toString(), JsonObject::class.java) }
            catch (_: com.google.gson.JsonSyntaxException) { return } // incomplete multi-line data field
        eventData.clear()
        val field = json["usage"]?.takeUnless { it.isJsonNull } ?: return
        usageEvents++
        if (!field.isJsonObject) return
        val usage = field.asJsonObject
        fun number(name: String) = usage[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString
        input = number("prompt_tokens")?.toIntOrNull()
        output = number("completion_tokens")?.toIntOrNull()
        total = number("total_tokens")?.toIntOrNull()
        cost = number("cost")?.takeIf { DECIMAL.matches(it) }
        currency = usage["currency"]?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it == "CNY" || it == "USD" }
    }

    fun report() = "at=${step.time} channel=${if (step.privateChat) "private" else "group"} " +
        "actor=${if (step.peer) "B" else "A"} http=$status chunks=$chunks chinese=$chinese " +
        "firstTextUs=${firstText ?: "NA"} firstFrameUs=${firstFrame ?: "NA"} doneUs=${done ?: "NA"} " +
        "prompt=${input ?: "NA"} completion=${output ?: "NA"} total=${total ?: "NA"} " +
        "usageCost=${if (costAvailable) cost else "unknown"} currency=${if (costAvailable) currency ?: "unknown" else "unknown"} " +
        "peerContext=$peerContext exactSavedStepMatches=$matchedSavedSteps activityProjection=$hasActivityProjection " +
        "sourceCandidates=$sourceCandidates priorQuestions=$priorQuestionSteps blockedTextMatches=$blockedTextMatches lunchHint=$asksAboutLunch " +
        "jumpCue=$timeJumpCue disagreementCue=$disagreementCue markerLeak=$markerLeak blocked=$blocked saved=$saved"

    private companion object {
        val GSON = Gson()
        val DECIMAL = Regex("[0-9]{1,12}(?:\\.[0-9]{1,16})?")
        val TIME_JUMP = Regex("(?:一转眼|已经|过去了)[^。！？]{0,8}(?:[二三四五六七八九几两0-9]+个?小时|好几天)")
        val DISAGREEMENT = Regex("不同意|不赞成|不太认同|我倒觉得|不过|但是|担心|顾虑")
    }
}

/** Observe bytes as the production reader pulls them, never buffer the whole HTTP body first. */
internal class ObservedBody(private val upstream: ResponseBody, sample: ProbeSample) : ResponseBody() {
    override fun contentType() = upstream.contentType()
    override fun contentLength() = upstream.contentLength()
    private val observed = object : ForwardingSource(upstream.source()) {
        private val pending = Buffer()
        override fun read(sink: Buffer, byteCount: Long): Long {
            val count = super.read(sink, byteCount)
            if (count > 0) sink.copyTo(pending, sink.size - count, count)
            while (pending.indexOf('\n'.code.toByte()) >= 0) sample.line(pending.readUtf8LineStrict())
            if (count == -1L && !pending.exhausted()) sample.line(pending.readUtf8())
            return count
        }
    }.buffer()
    override fun source() = observed
}

/** Compare complete rendered entries, not substrings of the prompt or text spanning two speakers. */
internal class ProbeGroupTranscript(prompt: String) {
    private val entries = prompt.lineSequence().dropWhile { it != "<group_transcript>" }.drop(1)
        .takeWhile { it != "</group_transcript>" }
        .map { if (it.startsWith('[')) it.substringAfter("] ", it) else it }.toHashSet()

    fun containsGroupLine(label: String, saved: String): Boolean {
        // GroupResponder folds message content before adding the label. Never join transcript lines
        // or clip a candidate: a partial quotation is not evidence for a complete saved turn.
        val body = separators.replace(saved, " ").trim().replace('<', '‹').replace('>', '›')
        return body.isNotEmpty() && "$label：$body" in entries
    }

    private companion object {
        val separators = Regex("[ \\u0000-\\u001F\\u007F\\u2028\\u2029]+")
    }
}

/** Exactly one dispatch permit per scheduled user action. A retry cannot spend the next turn. */
internal class V3Probe private constructor(
    val stage: ProbeStage, private val credential: String?, private val fixture: ((Int) -> String)?,
    private val budget: V3Budget?, private val fixtureStatus: Int = 200, private val review: V3Review? = null,
    private val loopbackPort: Int? = null
) : Closeable {
    val samples = mutableListOf<ProbeSample>()
    private val gson = Gson()
    private var permit: ProbeStep? = null
    private var previousPeerLine: String? = null
    private val savedInScene = mutableListOf<Pair<Int, List<String>>>()
    internal class NetworkPermit {
        private val unused = java.util.concurrent.atomic.AtomicBoolean(true)
        fun consume() = check(unused.compareAndSet(true, false)) { "V3 HTTP follow-up forbidden" }
    }
    var attempts = 0
        private set
    val offline get() = credential == null
    private val wireUrl = loopbackPort?.let { "http://127.0.0.1:$it/v1/chat/completions" } ?: URL
    val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(30, TimeUnit.SECONDS)
        .apply { if (loopbackPort != null) proxy(java.net.Proxy.NO_PROXY) }
        .addInterceptor { chain ->
            // Production custom personas request 2000 tokens. Cap only this test's outgoing JSON;
            // dispatch independently checks the exact bounded body later handed to OkHttp.
            val request = chain.request()
            val body = requireNotNull(request.body)
            val json = gson.fromJson(Buffer().also(body::writeTo).readUtf8(), JsonObject::class.java)
            val requested = json["max_tokens"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()
            require(requested != null && requested > 0)
            json.addProperty("max_tokens", minOf(requested, V3Budget.OUTPUT))
            val bytes = gson.toJson(json).toByteArray(Charsets.UTF_8)
            val singlePost = object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = bytes.size.toLong()
                override fun writeTo(sink: okio.BufferedSink) { sink.write(bytes) }
                // Avoid even opening a follow-up connection for 503 / Retry-After: 0.
                override fun isOneShot() = true
            }
            chain.proceed(request.newBuilder().post(singlePost).build())
        }.addInterceptor(::dispatch)
        .addNetworkInterceptor { chain ->
            // Also forbid OkHttp follow-ups (including a 503 with Retry-After: 0).
            val outbound = chain.request()
            check(fixture == null && outbound.method == "POST" && outbound.url.toString() == wireUrl)
            requireNotNull(outbound.tag(NetworkPermit::class.java)).consume()
            chain.proceed(outbound).also { samples.last().status = it.code }
        }.build()

    @Synchronized fun arm(step: ProbeStep, previousPeer: String? = null) {
        check(permit == null && samples.size < stage.limit && stage.steps.getOrNull(samples.size) == step)
        permit = step
        previousPeerLine = previousPeer
    }

    fun settle(sample: ProbeSample) = budget?.settle(sample)
    fun review(index: Int, sample: ProbeSample, shown: String?, saved: List<String>) {
        review?.let { sample.saveReview(it, stage, index, shown, saved) }
        if (saved.isNotEmpty()) savedInScene += index + 1 to saved
    }

    @Synchronized private fun dispatch(chain: Interceptor.Chain): Response {
        attempts++
        val step = checkNotNull(permit) { "unscheduled V3 request" }
        permit = null
        val request = chain.request()
        check(request.url.toString() == URL && request.method == "POST")
        val raw = Buffer().also { requireNotNull(request.body).writeTo(it) }.readUtf8()
        val chat = gson.fromJson(raw, ChatRequest::class.java)
        val explicitLimit = gson.fromJson(raw, JsonObject::class.java)["max_tokens"]
        check(explicitLimit?.isJsonPrimitive == true && explicitLimit.asJsonPrimitive.isNumber &&
            explicitLimit.asString.toIntOrNull() == chat.maxTokens && chat.maxTokens in 1..V3Budget.OUTPUT)
        check(chat.model == "deepseek-ai/DeepSeek-V3" && chat.stream)
        val system = chat.messages.single { it.role == "system" }.content
        val day = stage.dateTime(step).dayOfMonth
        check("现在是2026年9月${day}日" in system && step.time in system && step.question in raw)
        check((if (step.peer) "外向性：20%" else "外向性：90%") in system)
        if (step.privateChat) {
            check("雾灯小组" !in raw && "苔邮筒" !in raw)
        } else {
            check("铜铃七" !in raw && "雾灯小组" in system && "苔邮筒" in raw)
            check((if (step.peer) "以「瓷墨」" else "以「青柚」") in system)
        }
        val transcript = if (step.privateChat) null else ProbeGroupTranscript(chat.messages.single { it.role == "user" }.content)
        val peerContext = previousPeerLine?.let { transcript?.containsGroupLine(if (step.peer) "青柚" else "瓷墨", it) } == true
        previousPeerLine = null
        if (!offline) check(beforeSunset())
        budget?.reserve(stage, samples.size)
        val sample = ProbeSample(step)
        sample.peerContext = peerContext
        sample.matchedSavedSteps = savedInScene.mapNotNull { (number, replies) ->
            number.takeIf { replies.all { reply -> reply.isNotBlank() && chat.messages.any { reply in it.content } } }
        }
        fun candidate(number: Int, speaker: String): String {
            val sameDay = stage.dateTime(stage.steps[number - 1]).toLocalDate() == stage.dateTime(step).toLocalDate()
            return "$number:$speaker:${if (sameDay) "today" else "yesterday"}"
        }
        val visibleQuestions = (1..samples.size + 1).filter { number ->
            val q = stage.steps[number - 1]
            q.privateChat == step.privateChat && if (transcript == null)
                chat.messages.any { it.role == "user" && it.content == q.question }
            else transcript.containsGroupLine("用户", q.question)
        }
        sample.priorQuestionSteps = visibleQuestions.filter { it <= samples.size }
        sample.sourceCandidates = buildList {
            for ((number, replies) in savedInScene) {
                val origin = stage.steps[number - 1]
                if (origin.privateChat != step.privateChat) continue
                val name = if (origin.peer) "瓷墨" else "青柚"
                val label = if (origin.peer == step.peer) "你（$name）" else name
                if (replies.all { reply -> if (transcript == null)
                    chat.messages.any { it.role == "assistant" && it.content == reply }
                    else transcript.containsGroupLine(label, reply) }) add(candidate(number, if (origin.peer) "B" else "A"))
            }
            for (number in visibleQuestions) {
                val question = stage.steps[number - 1].question
                if (savedInScene.any { (_, replies) -> replies.any { it.isNotBlank() && it in question } })
                    add(candidate(number, "user"))
            }
        }
        sample.blockedTextMatches = samples.mapIndexedNotNull { index, prior ->
            (index + 1).takeIf { prior.blocked && chat.messages.any { prior.replyAppearsIn(it.content) } }
        }
        sample.hasActivityProjection = "【你的实际进度】" in system
        samples += sample
        val response = fixture?.let { synthetic(request, it(samples.lastIndex)) } ?: run {
            val token = if (loopbackPort != null) "offline-loopback-fixture" else requireNotNull(credential)
            chain.proceed(request.newBuilder().url(wireUrl).tag(NetworkPermit::class.java, NetworkPermit())
                .header("Authorization", "Bearer $token").build())
        }
        sample.status = response.code
        // Never expose a retryable StreamHttpException or a provider error body to the router.
        if (!response.isSuccessful || response.body?.contentType()?.subtype != "event-stream") {
            response.close()
            throw IOException("probe transport rejected: HTTP ${sample.status}")
        }
        return response.newBuilder().body(ObservedBody(requireNotNull(response.body), sample)).build()
    }

    private fun synthetic(request: Request, sse: String) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(fixtureStatus).message("offline")
        .body(sse.toResponseBody("text/event-stream".toMediaType())).build()

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        budget?.close()
    }

    companion object {
        private const val URL = "https://api.siliconflow.cn/v1/chat/completions"
        fun offline(stage: ProbeStage, status: Int = 200, budget: V3Budget? = null, fixture: (Int) -> String) =
            V3Probe(stage, null, fixture, budget, status)

        // No host, DNS, proxy, key, live review directory or TLS overrides accepted on this path.
        fun loopback(stage: ProbeStage, port: Int, ledger: V3Budget, review: V3Review): V3Probe {
            require(port in 1..65535)
            return V3Probe(stage, null, null, ledger, review = review, loopbackPort = port)
        }

        private fun beforeSunset() = LocalDate.now(ZoneId.of("Asia/Shanghai")) < LocalDate.of(2027, 1, 8)

        fun authorized(enabled: String?, selection: String?, confirmed: String?, extension: String? = null, key: () -> String?): V3Probe? {
            if (enabled != "1" || confirmed != "CNY3-V3-2-8") return null
            val stage = ProbeStage.entries.singleOrNull { it.name == selection } ?: return null
            if (extension != null && (extension != "MIDNIGHT-CNY5-TOTAL" || stage != ProbeStage.MIDNIGHT)) return null
            val value = key()?.takeIf { it.isNotBlank() && it.all { c -> c.code in 33..126 } } ?: return null
            check(beforeSunset()) { "V3 service window ended" }
            val journal = File(System.getProperty("user.home"), ".sylora-v3-cny3.journal")
            val review = V3Review(journal.toPath().resolveSibling(".sylora-v3-review"), value, live = true)
            return V3Probe(stage, value, null, V3Budget.open(journal, midnightExtension = extension != null), review = review)
        }
    }
}
