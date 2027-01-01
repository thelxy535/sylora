package com.companion.cc.domain.character

/**
 * What the user is asking for on this turn, read from their own words.
 *
 * One classification feeds three places so a card, a built-in character and the listening window
 * never disagree: card-aware focus ([PersonalLife]), the built-in conversation guidance, and the
 * number of following turns that stay in listening mode. Quoted speech and negated requests are
 * stripped first, so "他说别问了" or "我并不是不想说" never change how the character reads the turn.
 */
internal object UserTurnIntent {

    enum class Intent { STOP, LISTEN, HELP, SWITCH, CORRECTION, VIEW, RECONSIDER, PLANS, DAILY_NEWS, GREETING, OTHER }

    private val space = listOf(
        "别问了", "别再问", "别追问", "不想说", "不想聊", "先不聊", "让我静静", "别打扰",
        "想一个人待", "到此为止", "先说到这"
    )
    private val listening = listOf(
        "听我说", "听我讲", "不用安慰", "别给建议", "别给我建议", "不用给建议", "不要建议", "别讲道理",
        "只是想吐槽", "只想吐槽", "想发发牢骚", "别分析", "听着就好", "听我吐槽", "让我说完"
    )
    private val advice = Regex("怎么办|怎么做才好|怎么回[他她复]|怎么处理|该怎么|有啥办法|有什么办法|出个主意|给(?:我)?(?:点|个|些|一点)?建议|帮我(?:分析|想想|想个)")
    private val noAdvice = Regex("(?:别|不要|不用|不需要|不想听)(?:再|急着)?(?:给我?|帮我|告诉我)?(?:点|些|任何)?(?:建议|分析|想办法|该?怎么办|该怎么做)")
    private val revision = Regex("[，,。；;！!\\n]\\s*(?:不过|但|可|那)?(?:现在|这次|这回|还是|改主意了)")
    private val change = Regex("换个?话题|聊点别的|说点别的|说完了|吐槽完了|说回正事|不说这个|说说你|对了[，,]")
    private val reported = Regex("“[^”]*”|「[^」]*」|‘[^’]*’|\"[^\"]*\"|(?:他|她|朋友|同事|妈妈|爸爸|对方)(?:刚才|昨天|却|又|也|都)?(?:跟我|对我)?(?:说|问|叫|让我|不想|不肯|不愿|不听)[^，,。！？!?；;]*")
    private val negated = Regex("(?:并?不是|没有|并非|你不肯|你不愿|你不想|你没|你不|没人|不愿意|不想再?)(?:说|要|让你)?(?:不想[说聊]|听我[说讲]|别问了|给我建议|问怎么办)")
    // 这些不是新增字段，只是把同一张角色卡里已经写下的取舍，在自然问法里识别出来。
    private val ownView = Regex("你自己呢|你怎么看|你怎么想|你(?:更)?喜欢|你更想|你选(?:哪个|什么)|说实话|你觉得呢|换成你呢|如果是你呢")
    private val reconsider = Regex("你(?:还|会不会|会|现在|这次|刚才|又|突然|为什么|是|不是|依然|仍然|还是|愿意|想|要|也|打算)*(?:改主意|改变(?:主意|想法|看法|决定)|改口|坚持原来|选原来)|你(?:还是|依然|仍然|还)会?选|(?:^|[，,。])\\s*(?:还会选|还是会选|依然选|仍然选|为什么(?:又|突然)?改口)")
    private val plans = Regex("在忙啥|在忙什么|在干嘛|在做什么|有啥打算|什么安排|最近怎么样|有什么计划|忙完了吗|你在干啥|你忙啥呢|说说你(?:近况|最近)|(?:你(?:的)?(?:事|目标|计划|项目)?|)(?:进展如何|进展呢|做到哪了)")
    private val dailyNews = Regex("(?:你)?(?:今天|最近)(?:有(?:没)?有?|碰到什么|遇到什么|有什么样的)(?:什么|啥|些)?新鲜事")
    private val shortAnswer = setOf("嗯", "嗯嗯", "行", "好", "好的", "好呀", "对", "是", "不是", "随便", "哦", "没有", "还好", "算了")
    private val greeting = Regex("^(?:hi|hello|hey|嗨|你好|哈喽|在吗|早|早安|早上好|晚上好)[!！?？。,.，～~ ]*$", RegexOption.IGNORE_CASE)

    private val rejectName = Regex("(?:^|[，,。！？!；;\\n])\\s*(?:请|以后|麻烦你|你|请你|以后请|你以后)?(?:别|不要)再?" +
        "(?:这么叫我|这样叫我|用昵称(?:叫我)?|[叫喊]我(?:宝贝|宝宝|亲爱的|小可爱|老婆|老公|亲|昵称|小名))" +
        "[了啦啊]?(?=$|[，,。！!；;\\n])")
    private val allowName = Regex("^(?:现在|以后)?(?:可以用昵称|可以叫我昵称|可以用昵称叫我|可以这么叫我|可以这样叫我)了?[。！!~～]?$")
    private val corrected = Regex("(?:^|[，,。！？!?；;\\n])\\s*(?:你误会我了|你误会了|你理解错了|我不是那个意思|你记错了|我没这么说过)(?=$|[，,。！？!?；;\\n])")

    fun direct(query: String): String = query.replace(reported, " ").replace(negated, " ").trim()

    fun classify(direct: String): Intent {
        val latest = revision.findAll(direct).lastOrNull()?.let { direct.substring(it.range.first) }
        return when {
            space.any(direct::contains) -> Intent.STOP
            latest != null && advice.containsMatchIn(latest) && !noAdvice.containsMatchIn(latest) &&
                listening.none(latest::contains) -> Intent.HELP
            listening.any(direct::contains) || noAdvice.containsMatchIn(direct) -> Intent.LISTEN
            isCorrection(direct) || rejectsNickname(direct) -> Intent.CORRECTION
            advice.containsMatchIn(direct) -> Intent.HELP
            reconsider.containsMatchIn(direct) -> Intent.RECONSIDER
            ownView.containsMatchIn(direct) -> Intent.VIEW
            dailyNews.containsMatchIn(direct) -> Intent.DAILY_NEWS
            plans.containsMatchIn(direct) -> Intent.PLANS
            change.containsMatchIn(direct) -> Intent.SWITCH
            greeting.matches(direct) -> Intent.GREETING
            else -> Intent.OTHER
        }
    }

    fun of(query: String): Intent = classify(direct(query))

    fun shortResponse(input: String): Boolean =
        input.trimEnd('。', '！', '!', '~', '～', '…', '.').trim() in shortAnswer

    fun rejectsNickname(direct: String): Boolean = rejectName.containsMatchIn(direct)

    fun allowsNickname(direct: String): Boolean = allowName.matches(direct)

    fun isCorrection(direct: String): Boolean = corrected.containsMatchIn(direct)

    /** A request to be heard keeps its weight for the next turns instead of one reply. */
    fun nextListeningTurns(intent: Intent, continuing: Boolean, previous: Int): Int = when (intent) {
        Intent.LISTEN -> 3
        Intent.OTHER -> if (continuing) (previous - 1).coerceIn(0, 2) else 0
        else -> 0
    }

    fun listeningNow(intent: Intent, continuing: Boolean, listeningTurns: Int): Boolean =
        intent == Intent.LISTEN || (intent == Intent.OTHER && continuing && listeningTurns > 0)

    /** An answer that is already being given must not be bounced back as another question. */
    fun holdsQuestions(intent: Intent, continuing: Boolean, short: Boolean, listening: Boolean): Boolean = when (intent) {
        Intent.STOP, Intent.LISTEN, Intent.HELP, Intent.CORRECTION,
        Intent.VIEW, Intent.PLANS, Intent.DAILY_NEWS, Intent.RECONSIDER, Intent.GREETING -> true
        Intent.SWITCH -> false
        Intent.OTHER -> continuing && (listening || short)
    }

    /** A closing or retracting turn outranks old facts; recalling them would reopen what was closed. */
    fun holdsRecall(intent: Intent): Boolean = intent == Intent.STOP || intent == Intent.CORRECTION

    /** Built-in characters read the same intents; cards get their own card-aware wording. */
    fun guidance(intent: Intent): String = when (intent) {
        Intent.STOP -> "对方想先停下。这一轮简短收住，不追问、不索取回应，也不把自己的心事顶上来。"
        Intent.LISTEN -> "对方想被听见。接住刚说的具体细节，不给方案、分析和建议，也不必每轮都说‘我在听’。"
        Intent.HELP -> "对方主动要办法。就眼前的难处说一个具体可行的选择，不替对方决定。"
        Intent.CORRECTION -> "对方在纠正你的理解。撤回上一轮的推断，按对方刚澄清的意思接话，不辩解也不追着解释。"
        else -> ""
    }
}
