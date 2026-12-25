package com.companion.cc.domain.message

internal enum class ProactivePeriod(val label: String) {
    MORNING("早上"), NOON("中午"), AFTERNOON("下午"), EVENING("晚上"), NIGHT("夜里");

    companion object {
        fun at(hour: Int) = when (hour) {
            in 5..10 -> MORNING
            in 11..13 -> NOON
            in 14..17 -> AFTERNOON
            in 18..22 -> EVENING
            else -> NIGHT
        }
    }
}

/** Offline fallback uses only the character and broad cues, never a quote from private chat. */
internal object ProactiveMessagePool {
    private val muse = listOf(
        "刚想到，推理小说最有趣的部分，大概是猜错的那一刻。",
        "书签总爱躲进最舍不得翻过去的那一页。",
        "有些故事，合上书以后才算开始。",
        "刚给故事里的侦探想了个更好的结局。先替他保密。"
    )
    private val xiaocan = listOf(
        "刚想到一个配色，柠檬黄加一点点薄荷绿。像会冒泡的夏天！",
        "突然想把风画出来，先从弯弯的草尖开始～",
        "给今天挑了个颜色，是透着光的橘子汽水色。",
        "想到一幅小画，主角是一朵偷偷溜出画框的云。"
    )
    private val gentle = listOf(
        "想把一小段安静留在这里。",
        "刚放慢了一点脚步，才发现这样也挺好。",
        "有时候，留一点空白也很舒服。"
    )
    private val close = listOf("有个小小的瞬间，忽然很想和你分享。", "刚刚想起你，忍不住笑了一下。")
    private val daylight = mapOf(
        ProactivePeriod.MORNING to listOf("早安。今天想慢一点开始。", "早上的第一口水，喝起来好像格外清甜。"),
        ProactivePeriod.NOON to listOf("中午这点空当，刚好适合发会儿呆。", "忽然觉得，午饭后的几分钟特别适合放空。"),
        ProactivePeriod.AFTERNOON to listOf("下午有点想喝杯茶，慢慢等它凉一点。", "想给这个下午留一小段空白，什么都不安排。"),
        ProactivePeriod.EVENING to listOf("晚上最喜欢的，就是把白天的声音一点点调低。", "今晚想听一首慢一点的歌。"),
        ProactivePeriod.NIGHT to listOf("夜里连翻页的声音都显得很轻。", "夜深了，只想轻轻留一句晚安。")
    )

    fun pick(
        companionId: String,
        period: ProactivePeriod,
        recentUsed: List<String>,
        tone: ProactiveTone,
        relationshipStage: String
    ): String {
        val personal = when {
            tone == ProactiveTone.GENTLE || tone == ProactiveTone.BUSY -> gentle
            companionId.contains("muse", ignoreCase = true) -> muse
            companionId.contains("xiaocan", ignoreCase = true) -> xiaocan
            relationshipStage == "亲近" && tone == ProactiveTone.WARM -> close
            else -> emptyList()
        }
        val options = personal + daylight.getValue(period)
        val recentTopics = recentUsed.takeLast(2).map(ProactiveTopicFingerprint::of)
        val fresh = options.filterNot { it in recentUsed }
        return fresh.firstOrNull { ProactiveTopicFingerprint.of(it) !in recentTopics }
            ?: fresh.firstOrNull() ?: options.minBy { recentUsed.lastIndexOf(it) }
    }
}
