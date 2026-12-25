package com.companion.cc.data.privacy

/**
 * Decides what a notification may show. Hidden mode never includes companion
 * names, message text or counts; the OS should also hide it on the lockscreen.
 */
enum class NotificationKind { PROACTIVE_MESSAGE, INCOMING_REPLY, MEMORY_REVIEW, MEMORY_INBOX }

data class NotificationText(
    val title: String,
    val text: String,
    val hideSensitive: Boolean
)

object NotificationContentPolicy {
    const val HIDDEN_TITLE = "弦曜"
    const val HIDDEN_MESSAGE_TEXT = "有新消息，点击查看"
    const val HIDDEN_REVIEW_TEXT = "有新的记忆回顾"
    const val HIDDEN_INBOX_TEXT = "有新的记忆待确认"

    fun proactive(companionName: String, content: String, hideSensitive: Boolean): NotificationText =
        if (hideSensitive) {
            NotificationText(HIDDEN_TITLE, HIDDEN_MESSAGE_TEXT, true)
        } else {
            NotificationText(companionName, content, false)
        }

    fun incomingReply(companionName: String, content: String, hideSensitive: Boolean): NotificationText =
        if (hideSensitive) {
            NotificationText(HIDDEN_TITLE, HIDDEN_MESSAGE_TEXT, true)
        } else {
            NotificationText(companionName, content, false)
        }

    fun memoryReview(memoryCount: Int, daysAgo: Int, hideSensitive: Boolean): NotificationText =
        if (hideSensitive) {
            NotificationText(HIDDEN_TITLE, HIDDEN_REVIEW_TEXT, true)
        } else {
            NotificationText(
                title = "记忆回顾 📖",
                text = "${daysAgo}天前你和小璨聊了 $memoryCount 条消息",
                hideSensitive = false
            )
        }

    fun memoryInbox(pendingCount: Int, hideSensitive: Boolean): NotificationText =
        if (hideSensitive) {
            NotificationText(HIDDEN_TITLE, HIDDEN_INBOX_TEXT, true)
        } else {
            NotificationText(
                title = "记忆收件箱",
                text = "有 $pendingCount 条记忆待确认，方便时再看",
                hideSensitive = false
            )
        }
}