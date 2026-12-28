package com.companion.cc.ui.group

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/** Standard deepseek-ai/DeepSeek-V3: https://www.siliconflow.cn/models/deepseek-ai%2FDeepSeek-V3
 * Microyuan, no cache discounts. The full input context is reserved independently of max_tokens.
 * One supervisor-provisioned file for all three invocations, outside build/checkout directories.
 * Never create, truncate, repair or reset it here. An orphaned reservation stops the campaign.
 */
internal class V3Budget private constructor(private val channel: FileChannel, private val midnightExtension: Boolean) : Closeable {
    private var next = 0
    private var pending = false
    var committed = 0
        private set

    private val limitForNext: Int get() = if (midnightExtension && schedule.getOrNull(next)?.first == ProbeStage.MIDNIGHT) 5_000_000 else LIMIT

    private fun restore() {
        checkNotNull(channel.tryLock()) { "V3 budget busy" }
        check(channel.size() in 1..4096)
        val bytes = ByteBuffer.allocate(channel.size().toInt())
        while (bytes.hasRemaining()) check(channel.read(bytes) > 0)
        val journal = String(bytes.array(), Charsets.US_ASCII)
        check(journal.startsWith(HEADER) && journal.endsWith('\n'))
        for (entry in journal.removePrefix(HEADER).dropLast(1).split('\n')) {
            if (entry.isEmpty() && journal == HEADER) break
            if (!pending) {
                check(entry == "R $next" && next < schedule.size && committed + RESERVE <= limitForNext)
                committed += RESERVE
                pending = true
            } else {
                val charge = entry.removePrefix("S $next ").toInt()
                check(entry == "S $next $charge" && charge in 1..RESERVE)
                committed += charge - RESERVE
                pending = false
                next++
            }
        }
        check(!pending) { "V3 reservation unresolved" }
        if (midnightExtension) check(schedule.getOrNull(next) == (ProbeStage.MIDNIGHT to 0)) {
            "V3 extension requires a settled campaign immediately before MIDNIGHT"
        }
    }

    private fun append(entry: String) {
        val data = ByteBuffer.wrap("$entry\n".toByteArray(Charsets.US_ASCII))
        while (data.hasRemaining()) check(channel.write(data) > 0)
        channel.force(true)
    }

    @Synchronized fun reserve(stage: ProbeStage, index: Int) {
        check(!pending && schedule.getOrNull(next) == (stage to index)) { "V3 stage out of order or already spent" }
        check(committed + RESERVE <= limitForNext) { "V3 shared CNY budget exhausted" }
        pending = true
        committed += RESERVE
        append("R $next")
    }

    @Synchronized fun settle(sample: ProbeSample) {
        check(pending && sample.complete && sample.step == schedule[next].let { (stage, index) -> stage.steps[index] })
        val charge = sample.usageCharge ?: RESERVE
        check(charge in 1..RESERVE)
        append("S $next $charge")
        committed += charge - RESERVE
        next++
        pending = false
    }

    override fun close() = channel.close()

    companion object {
        const val HEADER = "SYLORA-V3-CNY3-2-7-6-v1\n"
        const val INPUT = 163840
        const val OUTPUT = 500
        const val RESERVE = INPUT * 2 + OUTPUT * 8
        const val LIMIT = 3_000_000
        private val schedule = ProbeStage.entries.flatMap { stage -> (0 until stage.limit).map { stage to it } }

        /** Deliberate one-time provisioning, never invoked by a live run. */
        fun initialize(file: File) {
            FileChannel.open(file.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, WRITE).use { channel ->
                val header = ByteBuffer.wrap(HEADER.toByteArray(Charsets.US_ASCII))
                while (header.hasRemaining()) check(channel.write(header) > 0)
                channel.force(true)
            }
        }

        fun open(file: File, midnightExtension: Boolean = false): V3Budget {
            val budget = V3Budget(FileChannel.open(file.toPath(), READ, WRITE), midnightExtension)
            try {
                budget.restore()
                return budget
            } catch (e: Exception) {
                budget.close()
                throw e
            }
        }
    }
}
