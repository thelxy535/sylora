package com.companion.cc.domain.memory

/** Search the subject of a question, not conversational glue such as “你还记得我喜欢”. */
internal object RecallTopics {
    private const val MAX_TERMS = 16
    private val followUp = Regex("(?:那|所以)?(?:后来呢|然后呢|上次那个呢|那件事呢|接着说|继续说|还有呢|结果呢)[呀啊吗？?！!。… ]*")
    private val correction = Regex("记错了|别再提|别记住|忘掉|忘了吧|不再|改成|不是.{1,20}而是|我(?:现在|已经)?(?:不喜欢|不爱|讨厌)")
    private val nameQuestion = Regex("我(?:的名字|叫什么|叫啥|的姓名|的昵称)|怎么称呼我|叫我什么|\\bmy name\\b")
    private val drinkQuestion = Regex("(?:喜欢|爱|常|偏好|平时)喝(?:什么|啥|哪)|(?:什么|哪种)饮[品料]")
    private val petName = Regex("(猫|狗|宠物)(?:咪|狗|的)?(?:叫什么|叫啥|名字)")
    private val filler = Regex("你还记得|还记得|记不记得|你知道|能不能|告诉我|还记不记得|记得|之前|上次|以前|刚才|提过的?|说过的?|什么|怎么|那个|这个|最近|今天|我们|喜欢|想要|想起|关于|想聊聊|聊聊|你好|早上好|晚上好|谢谢|在吗|再见|哈哈|对了|知道|可以|其实|有没有|一下|现在|我最|我的")
    private val words = Regex("[a-z0-9]{2,}|[一-鿿]+")
    private val stopWords = setOf("hi", "hey", "hello", "the", "do", "you", "my", "what", "is", "am", "are", "remember", "me", "like", "of", "and", "about", "that", "was", "this", "thanks", "ok", "it", "to", "in")
    private val singleTopics = "茶猫狗花书画鱼酒饭药糖奶辣甜咸酸苦".toSet()

    fun resolve(query: String, previous: String): String {
        val text = query.trim().lowercase()
        return if (followUp.matches(text)) previous.trim().lowercase() else text
    }

    fun terms(text: String): List<String> {
        if (text.isBlank() || correction.containsMatchIn(text) || ReflectionEvidence.isCorrection(text)) return emptyList()
        petName.find(text)?.let { return listOf(it.groupValues[1]) }
        if (nameQuestion.containsMatchIn(text)) return listOf("名字", "姓名", "昵称", "叫我", "我叫", "用户叫", "称呼", "name")
        if ("生日" in text || "birthday" in text) return listOf("生日", "出生日期", "birthday")
        if (drinkQuestion.containsMatchIn(text)) return listOf("饮品", "饮料", "喝", "咖啡", "茶", "果汁", "牛奶")
        val terms = linkedSetOf<String>()
        // Keep the end of long messages: the actual question often follows a long introduction.
        val clean = filler.replace(text.takeLast(512), " ")
        for (match in words.findAll(clean)) {
            val word = match.value
            if (word.first() < '一') {
                if (word !in stopWords) terms.add(word)
                continue
            }
            val run = word.trim { it in "你我他她它了啊呀呢嘛吗吧的是有还想请说就都也那这和去很再最要在把叫问跟啦嗯哦" }
            if (run.length == 1 && run[0] in singleTopics) terms.add(run)
            for (i in 0 until run.lastIndex) terms.add(run.substring(i, i + 2))
        }
        return terms.toList().takeLast(MAX_TERMS)
    }
}
