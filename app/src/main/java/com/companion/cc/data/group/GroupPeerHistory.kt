package com.companion.cc.data.group

import com.companion.cc.domain.group.PeerTie

data class PeerOpening(
    val seq: Long, val senderId: String?, val senderName: String, val opening: String, val createdAt: Long
)

/** Replay committed lines only. Clearing history or rejoining invalidates both directions. */
internal object GroupPeerHistory {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private const val ABSENCE = 14 * DAY
    private const val PAGE_SIZE = 160
    private const val SEPARATORS = "，,：:！!？?、。~～；;"
    private val space = listOf("请别再问", "别再问我", "先别找我", "先别打扰我", "让我静静", "我想静一静", "别再联系我")
    private val reopen = listOf("可以接着聊了", "我愿意继续聊", "可以再找我了")
    private val answers = setOf("好呀", "好啊", "谢谢你", "我同意", "我也觉得", "我没问题", "没问题", "可以呀")
    private val dissent = listOf("我不同意", "我不赞同", "我不认同", "我不赞成", "我有不同意见", "我反对")

    private fun Char.separator() = isWhitespace() || this in SEPARATORS
    private fun String.hasMention() = '@' in this || '＠' in this
    private data class Address(val target: String, val body: String)
    private enum class Signal { ORDINARY, SPACE, REOPEN, SUPPORT, DISSENT, APOLOGY, OFFER, FORGIVE, ACCEPT }

    // Only the speaker's own opening statement counts. Don't promote a quote, a question,
    // or a trailing mention of support into a change of relationship.
    private fun signal(text: String): Signal {
        val clause = text.takeWhile { !it.separator() }
        if (text.getOrNull(clause.length) in listOf('?', '？')) return Signal.ORDINARY
        return when {
            space.any { clause.startsWith(it) } -> Signal.SPACE
            clause in reopen -> Signal.REOPEN
            dissent.any { clause.startsWith(it) } -> Signal.DISSENT
            else -> when (clause) {
                "我支持你", "我也支持你", "我会支持你", "我一直支持你", "我站你这边", "我相信你", "我也相信你",
                "我信任你", "我也信任你", "我愿意相信你", "我愿意帮你", "我会帮你", "我陪你" -> Signal.SUPPORT
                "对不起", "我错了", "我向你道歉", "是我错了", "刚才是我不对", "刚才我不对" -> Signal.APOLOGY
                "我们和好吧", "和好吧", "我们和解吧" -> Signal.OFFER
                "我接受你的道歉", "我接受道歉", "我原谅你了", "我原谅你" -> Signal.FORGIVE
                "我愿意和好", "我们和好了", "我同意和好", "我愿意和解" -> Signal.ACCEPT
                else -> Signal.ORDINARY
            }
        }
    }

    private data class Turn(val from: String, val at: Long, val seq: Long, val signal: Signal)
    private class PairHistory {
        var pending: Turn? = null
        private var firstExchange = 0L
        private var lastExchange = 0L
        private val boundaries = mutableSetOf<String>()
        private var support: Turn? = null
        private var disagreement = false
        private var repaired = false
        private var trusted = false

        private fun exchange(at: Long) {
            if (firstExchange == 0L) firstExchange = at
            if (at - lastExchange >= ABSENCE) {
                trusted = false
                repaired = false
            }
            lastExchange = at
        }

        fun observe(turn: Turn, named: Boolean) {
            val previous = pending
            val elapsed = if (previous == null || previous.from == turn.from) -1L else turn.at - previous.at
            // A bare answer needs an immediately preceding address. Missing seqs also block
            // matches across hidden, deleted, third-party and account-owner messages.
            if (!named && (elapsed !in 0..10 * 60_000L || previous?.seq != turn.seq - 1)) return
            pending = null
            when (turn.signal) {
                Signal.SPACE -> {
                    boundaries.add(turn.from)
                    support = null
                    trusted = false
                    return
                }
                Signal.REOPEN, Signal.OFFER -> {
                    boundaries.remove(turn.from)
                    if (turn.signal == Signal.REOPEN || !disagreement) return
                }
                else -> Unit
            }
            if (boundaries.isNotEmpty()) return

            if (turn.signal == Signal.DISSENT) {
                disagreement = true
                repaired = false
                trusted = false
                support = null
                if (named) pending = turn
                return
            }
            if (disagreement) {
                // A proposal alone, unrelated small talk, silence and generic assent never
                // end a disagreement. An explicit reply may come back on a later day.
                val accepted = when (previous?.signal) {
                    Signal.APOLOGY -> turn.signal == Signal.FORGIVE || turn.signal == Signal.ACCEPT
                    Signal.OFFER -> turn.signal == Signal.ACCEPT
                    else -> false
                }
                if (accepted && elapsed in 0 until ABSENCE) {
                    exchange(turn.at)
                    repaired = true
                    disagreement = false
                } else if (turn.signal == Signal.APOLOGY || turn.signal == Signal.OFFER) pending = turn
                return
            }

            if (turn.signal == Signal.SUPPORT) {
                val other = support
                support = turn
                if (other != null && other.from != turn.from && turn.at - other.at in 0 until ABSENCE) {
                    exchange(turn.at)
                    trusted = true
                    return
                }
            }
            if (elapsed in 0..6 * HOUR) exchange(turn.at) else if (named) pending = turn
        }

        fun tie(speaker: String, peer: String, now: Long): PeerTie? = when {
            peer in boundaries -> PeerTie.GIVE_SPACE
            speaker in boundaries -> PeerTie.KEEP_DISTANCE
            disagreement -> PeerTie.DISAGREEMENT
            lastExchange == 0L -> null
            now - lastExchange >= ABSENCE -> PeerTie.RECONNECTING
            trusted -> PeerTie.TRUSTED
            repaired -> PeerTie.REPAIRED
            lastExchange - firstExchange >= DAY -> PeerTie.FAMILIAR
            else -> PeerTie.MET
        }
    }

    /** Keep one page plus one small state per current peer, not a second copy of the chat. */
    suspend fun replay(
        speaker: String, roster: Map<String, String>, joins: Map<String, Long>,
        now: Long, page: suspend (afterSeq: Long, limit: Int) -> List<PeerOpening>
    ): Map<String, PeerTie> {
        var cursor = joins[speaker] ?: return emptyMap()
        if (joins.size < 2 || !roster.keys.containsAll(joins.keys)) return emptyMap()
        val history = Projection(speaker, roster, joins, now)
        while (true) {
            val rows = page(cursor, PAGE_SIZE)
            rows.forEach(history::read)
            if (rows.size < PAGE_SIZE) break
            cursor = rows.last().seq
        }
        return history.ties()
    }

    private class Projection(
        val speaker: String, val roster: Map<String, String>, val joins: Map<String, Long>, val now: Long
    ) {
        private val pairs = mutableMapOf<String, PairHistory>()
        private val names = joins.keys.groupBy { roster.getValue(it).trim().lowercase() }
        private val ordered = names.keys.filter { it.isNotBlank() }.sortedByDescending { it.length }
        private fun startsWithName(text: String) = ordered.firstOrNull { name ->
            text.startsWith(name, ignoreCase = true) && (text.length == name.length || text[name.length].separator())
        }
        private fun directed(text: String): Address? {
            val trimmed = text.trimStart()
            val at = trimmed.startsWith('@') || trimmed.startsWith('＠')
            val rest = if (at) trimmed.drop(1) else trimmed
            val name = startsWithName(rest) ?: return null
            val target = names.getValue(name).singleOrNull() ?: return null
            val body = rest.drop(name.length).trimStart { it.separator() }
            if (body.isBlank() || body.hasMention() || startsWithName(body) != null) return null
            return Address(target, body)
        }
        private fun shortAnswer(text: String, signal: Signal): Boolean {
            if (text.hasMention() || startsWithName(text) != null) return false
            val answer = text.takeWhile { !it.separator() }
            if (signal == Signal.ORDINARY && answer !in answers) return false
            return startsWithName(text.drop(answer.length).trimStart { it.separator() }) == null
        }

        fun read(line: PeerOpening) {
            val from = line.senderId ?: return
            if (line.createdAt !in 1..now || from !in joins ||
                !line.senderName.trim().equals(roster.getValue(from).trim(), ignoreCase = true)) return
            val text = line.opening.trimStart()
            val address = directed(text)
            val signal = signal(address?.body ?: text)
            if (address == null && !shortAnswer(text, signal)) return
            val peer = when {
                from == speaker -> address?.target ?: pairs.entries.singleOrNull {
                    it.value.pending?.seq == line.seq - 1
                }?.key ?: return
                address == null || address.target == speaker -> from
                else -> return
            }
            if (peer == speaker || line.seq <= maxOf(joins.getValue(peer), joins.getValue(speaker))) return
            val pair = pairs.getOrPut(peer) { PairHistory() }
            pair.observe(Turn(from, line.createdAt, line.seq, signal), address != null)
        }

        fun ties() = pairs.mapNotNull { (peer, pair) ->
            pair.tie(speaker, peer, now)?.let { peer to it }
        }.toMap()
    }
}
