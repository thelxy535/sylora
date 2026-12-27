package com.companion.cc.domain.message

import com.companion.cc.domain.character.SceneState

data class ParsedMessageContent(
    val dialogue: String,
    val action: String?,
    val scene: SceneState? = null
)

/** Keeps assistant dialogue and stage direction separate for every message entry point. */
object MessageContentParser {
    private val actionRegex = """\[(?:动作|ACTION|stage\s*direction)[:：]\s*([^\]]+)\]""".toRegex(RegexOption.IGNORE_CASE)
    private val incompleteActionRegex = """\[(?:动作|ACTION|stage\s*direction)[:：][^\]]*$""".toRegex(RegexOption.IGNORE_CASE)
    private val sceneRegex = """\[(?:场景|SCENE)[:：]\s*([^\]]+)\]""".toRegex(RegexOption.IGNORE_CASE)
    private val incompleteSceneRegex = """\[(?:场景|SCENE)[:：][^\]]*$""".toRegex(RegexOption.IGNORE_CASE)
    private val markdownActionRegex = """^(?:\*\s*(.+?)\s*\*|_\s*(.+?)\s*_)$""".toRegex()
    private val leadingMarkdownActionRegex = """^\s*(?:\*\s*(.+?)\s*\*|_\s*(.+?)\s*_)\s+(.+)$""".toRegex()
    private val parenRegex = """[（(]([^（）()]+)[）)]""".toRegex()
    private val openParen = """[（(][^（）()\n]*$""".toRegex()
    private val tags = listOf("动作", "场景", "action", "scene", "stage direction")

    /** Hold an ambiguous suffix until we know whether it is dialogue or a stage direction. */
    fun parseStream(content: String): ParsedMessageContent {
        val bracket = content.lastIndexOf('[')
        val suffix = if (bracket >= 0 && content.length - bracket <= 16) content.substring(bracket + 1) else null
        val pendingTag = suffix != null && tags.any { it.startsWith(suffix, ignoreCase = true) }
        val end = if (pendingTag) bracket else content.length
        return parse(content.substring(0, end).replace(openParen, ""))
    }

    private val actionCueRegex = """(笑|挥|抬|低头|点头|摇头|看了|看向|望着|望向|握|靠|伸|放下|放回|拿起|走|坐下|站起|轻轻|皱|眨|叹|捏|推|起身|转身|靠近|后退|眯|歪|贴|抱|摸|拍|递|喝|咬|沉默|呼吸|垂|耸|挠|摊手|托腮|揉|挑眉|摆手|扶额|眸|瞥|掏出|掩嘴|撇嘴|嘟嘴|脸红)""".toRegex()

    fun parse(content: String): ParsedMessageContent {
        val actions = mutableListOf<String>()
        val parsedScene = sceneRegex.findAll(content).lastOrNull()?.groupValues?.get(1)?.let(::parseScene)
        actionRegex.findAll(content).forEach { match ->
            match.groupValues[1].trim().takeIf { it.isNotBlank() }?.let(actions::add)
        }
        var dialogue = content.replace(actionRegex, "")
            .replace(incompleteActionRegex, "")
            .replace(sceneRegex, "")
            .replace(incompleteSceneRegex, "")

        // A complete italic line is a common roleplay convention. Only accept
        // a whole line so emphasis inside ordinary dialogue stays untouched.
        dialogue = dialogue.lines().mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("*") && trimmed.indexOf('*', startIndex = 1) < 0 ||
                trimmed.startsWith("_") && trimmed.indexOf('_', startIndex = 1) < 0) {
                return@mapNotNull null
            }
            val markdown = markdownActionRegex.matchEntire(trimmed)
            if (markdown != null) {
                val action = (markdown.groupValues[1].ifBlank { markdown.groupValues[2] }).trim()
                if (action.isActionLike()) {
                    actions.add(action)
                    null
                } else line
            } else {
                val leadingMarkdown = leadingMarkdownActionRegex.matchEntire(trimmed)
                if (leadingMarkdown != null) {
                    val action = leadingMarkdown.groupValues[1]
                        .ifBlank { leadingMarkdown.groupValues[2] }
                        .trim()
                    if (action.isActionLike()) {
                        actions.add(action)
                        leadingMarkdown.groupValues[3].trim()
                    } else {
                        line
                    }
                } else {
                    if ('（' !in line && '(' !in line) return@mapNotNull line
                    parenRegex.replace(line) { match ->
                        if (line.getOrNull(match.range.first - 1) == ']') return@replace match.value
                        val body = match.groupValues[1].trim()
                        val action = body.removePrefix("动作：").removePrefix("动作:").trim()
                        if (action.isNotBlank() && (action != body || action.isActionLike())) {
                            actions.add(action)
                            ""
                        } else match.value
                    }.trimEnd().ifBlank { null }
                }
            }
        }.joinToString("\n")

        dialogue = dialogue.trim()
        val normalizedActions = actions.map { it.removeSurrounding("（", "）").removeSurrounding("(", ")")
            .replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
            .distinct()
        return ParsedMessageContent(
            dialogue = dialogue.ifBlank { if (normalizedActions.isNotEmpty()) "……" else "" },
            action = normalizedActions.takeIf { it.isNotEmpty() }?.joinToString("，"),
            scene = parsedScene
        )
    }

    private fun parseScene(raw: String): SceneState? {
        val fields = raw.split(';', '；', ',', '，').mapNotNull { part ->
            val pair = part.split('=', '：', ':', limit = 2)
            if (pair.size != 2) null else pair[0].trim().lowercase() to cleanSceneValue(pair[1])
        }.toMap()
        fun value(vararg names: String): String = names.firstNotNullOfOrNull { fields[it] } ?: ""
        val scene = SceneState(
            location = value("地点", "location"),
            room = value("房间", "room"),
            posture = value("姿态", "posture"),
            clothing = value("穿着", "clothing", "衣着"),
            heldItem = value("手持", "held", "helditem", "物品"),
            activity = value("活动", "activity", "正在做")
        )
        return scene.takeUnless { it.isEmpty() }
    }

    private fun cleanSceneValue(raw: String): String = raw.trim()
        .takeUnless { it.equals("无", true) || it.equals("none", true) || it == "-" }
        .orEmpty()

    private fun String.isActionLike(): Boolean {
        val text = trim()
        return text.isNotBlank() &&
            !text.endsWith("？") && !text.endsWith("?") &&
            !text.endsWith("！") && !text.endsWith("!") &&
            actionCueRegex.containsMatchIn(text)
    }
}
