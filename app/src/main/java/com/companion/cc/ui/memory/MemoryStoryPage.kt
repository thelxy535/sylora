package com.companion.cc.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.companion.cc.domain.character.CompanionLifeSummary
import com.companion.cc.domain.memory.MemoryStory
import com.companion.cc.domain.memory.StoryDay
import com.companion.cc.domain.memory.StoryMemory
import com.companion.cc.domain.memory.StoryMessage
import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.ui.theme.CompactGlassSurface
import com.companion.cc.ui.theme.LocalVisualTheme
import com.companion.cc.ui.theme.tactileClickable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class StorySection(val title: String, val icon: ImageVector) {
    TIMELINE("我们的故事", Icons.Outlined.AutoStories),
    CHARACTER("关于你", Icons.Outlined.Face),
    USER("关于我", Icons.Outlined.PersonOutline),
    AGREEMENTS("共同约定", Icons.Outlined.Handshake),
    DATES("纪念日", Icons.Outlined.Event),
    ALBUM("时光相册", Icons.Outlined.PhotoLibrary),
    WEEKLY("每周回忆", Icons.Outlined.History),
    MANAGEMENT("高级记忆管理", Icons.Outlined.Tune)
}

private val sections = StorySection.entries.filterNot { it == StorySection.TIMELINE || it == StorySection.MANAGEMENT }
private val dayFormat = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
private val timeFormat = DateTimeFormatter.ofPattern("M 月 d 日 HH:mm")
private fun Long.localTime() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(timeFormat)

@Composable
internal fun MemoryStoryCards(
    story: MemoryStory?, open: ((StorySection) -> Unit)?, inbox: @Composable () -> Unit = {}
) {
    val tokens = LocalVisualTheme.current.tokens
    val timeline = StorySection.TIMELINE
    CompactGlassSurface(Modifier.fillMaxWidth(), onClick = open?.let { navigate -> { navigate(timeline) } }) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(timeline.icon, null, tint = tokens.accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(timeline.title, style = MaterialTheme.typography.titleLarge, color = tokens.contentPrimary)
                Caption(when {
                    open == null -> "正在读取角色…"
                    story == null -> "按日期回看聊天和回忆"
                    story.days.isEmpty() -> "从第一句聊天开始"
                    else -> "聊过 ${story.chatDays} 天  ·  记住了 ${story.memories.size} 件事"
                })
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = tokens.contentSecondary)
        }
    }
    inbox()
    Spacer(Modifier.height(12.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth.value / LocalDensity.current.fontScale
        val columns = when { available >= 264 -> 3; available >= 176 -> 2; else -> 1 }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sections.chunked(columns).forEach { group ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    group.forEach { page ->
                        CompactGlassSurface(Modifier.weight(1f), onClick = open?.let { navigate -> { navigate(page) } }) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(page.icon, null, Modifier.size(22.dp), tint = tokens.accent)
                                Text(page.title, color = tokens.contentPrimary, style = MaterialTheme.typography.bodyMedium,
                                    textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemoryStoryMenu(
    story: MemoryStory?, pendingCount: Int, review: () -> Unit, favorites: () -> Unit, open: (StorySection) -> Unit
) {
    MemoryStoryCards(story, open) {
        if (pendingCount > 0) {
            Spacer(Modifier.height(12.dp))
            val colors = MaterialTheme.colorScheme
            CompactGlassSurface(Modifier.fillMaxWidth(), fillOverride = colors.primaryContainer, onClick = review) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.Inbox, null, tint = colors.onPrimaryContainer)
                    Column(Modifier.weight(1f)) {
                        Text("要记住吗？", style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
                        Text("$pendingCount 条待确认", style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = colors.onPrimaryContainer)
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    if (pendingCount == 0) MemoryLink("记忆偏好与稍后确认", Icons.Outlined.Inbox, onClick = review)
    MemoryDisclosure("更多选项") {
        MemoryLink("收藏", Icons.Outlined.BookmarkBorder, onClick = favorites)
        val management = StorySection.MANAGEMENT
        MemoryLink(management.title, management.icon) { open(management) }
    }
}

@Composable
internal fun MemoryDisclosure(label: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val tokens = LocalVisualTheme.current.tokens
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
        .tactileClickable(role = Role.Button) { expanded = !expanded }
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = tokens.contentSecondary)
        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            null, tint = tokens.contentSecondary)
    }
    if (expanded) content()
}

@Composable
internal fun MemoryStoryPage(
    section: StorySection, character: ChatCharacter, story: MemoryStory?, failed: Boolean,
    life: CompanionLifeSummary?,
    back: () -> Unit, retry: () -> Unit, detail: (String) -> Unit, original: (String) -> Unit,
    management: @Composable () -> Unit
) {
    BackHandler(onBack = back)
    val tokens = LocalVisualTheme.current.tokens
    Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 68.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.Outlined.ArrowBack, "返回记忆", tint = tokens.contentPrimary) }
            Column(Modifier.weight(1f)) {
                Text(section.title, Modifier.semantics { heading() }, color = tokens.contentPrimary,
                    style = MaterialTheme.typography.headlineSmall)
                Caption(character.name)
            }
        }
        var week by rememberSaveable { mutableStateOf<Long?>(null) }
        val index = story?.weekStarts?.indexOfFirst { it.toEpochDay() == week }?.coerceAtLeast(0) ?: 0
        key(week) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    section == StorySection.MANAGEMENT -> item { management() }
                    failed -> item { StoryFailure(retry) }
                    story == null -> item { Caption("正在整理本机记录…") }
                    section == StorySection.WEEKLY -> {
                        val start = story.weekStarts[index]
                        val days = story.weeks[start].orEmpty()
                        item { WeekHeader(story.weekStarts, index, days) { week = it.toEpochDay() } }
                        if (days.isEmpty()) item { Caption("这一周还没有可回顾的记录。") }
                        timeline(days, detail, original)
                    }
                    section == StorySection.TIMELINE -> {
                        item { Caption(if (story.days.isEmpty()) "还没有故事。和${character.name}聊聊吧。"
                            else "最近的故事排在前面。只在本机回顾，不会新增记忆。") }
                        timeline(story.days, detail, original)
                    }
                    section == StorySection.ALBUM -> {
                        val album = story.days.flatMap { it.album }
                        if (album.isEmpty()) item { Caption("还没有照片或收藏。聊天中发送图片，或长按消息收藏。") }
                        items(album, key = { it.id }) { AlbumItem(it, original) }
                    }
                    else -> category(section, character, story, life, detail, original)
                }
            }
        }
    }
}

private fun LazyListScope.category(
    section: StorySection, character: ChatCharacter, story: MemoryStory, life: CompanionLifeSummary?,
    detail: (String) -> Unit, original: (String) -> Unit
) {
    val records = when (section) {
        StorySection.CHARACTER -> {
            item {
                StoryCard {
                    Caption("虚构角色 · 以下是角色设定，不是你的经历")
                    Text(character.description.ifBlank { "还没有角色简介。" })
                }
            }
            if (life != null) item {
                StoryCard {
                    Caption("虚构角色生活 · 不计入你的故事或每周回忆")
                    Text(life.event)
                    Caption("兴趣 · ${life.interest}　心情 · ${life.mood}")
                    Text("接下来想${life.shortPlan}。")
                }
            }
            story.memories.filter { it.fictional }
        }
        StorySection.USER -> {
            item { Caption("你的个人记录 · 只展示仍有效的记忆，不从角色回复推测。") }
            story.memories.filter { it.personal }
        }
        StorySection.AGREEMENTS -> {
            item { Caption("来自已确认的约定，不会自动创建提醒。") }
            story.memories.filter { it.agreement && !it.fictional }
        }
        StorySection.DATES -> {
            story.firstChat?.let { first ->
                item {
                    StoryCard {
                        Caption("最早保留的聊天")
                        Text(first.date.format(dayFormat), style = MaterialTheme.typography.titleLarge)
                        first.firstMessageId?.let { id -> OriginalLink(id, original) }
                    }
                }
            }
            item { Caption("只列出明确提到的纪念日、周年或生日。记录更新时间不是纪念日。") }
            story.memories.filter { it.anniversary && !it.fictional }
        }
        else -> error("Not a story category: $section")
    }
    if (records.isEmpty()) item { Caption("这一栏暂无已确认的记忆。") }
    items(records, key = { it.node.id }) { MemoryItem(it, detail, original) }
}

private fun LazyListScope.timeline(days: List<StoryDay>, detail: (String) -> Unit, original: (String) -> Unit) {
    days.forEach { day ->
        item("day:${day.date}") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Divider(color = LocalVisualTheme.current.tokens.glass.border)
                Text(day.date.format(dayFormat), Modifier.padding(top = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium, color = LocalVisualTheme.current.tokens.contentPrimary)
                day.firstMessageId?.let { id ->
                    TextButton(onClick = { original(id) }) { Text("${day.messages} 条聊天 · 回到当天原文") }
                }
            }
        }
        items(day.memories, key = { "memory:${it.node.id}" }) { MemoryItem(it, detail, original) }
        items(day.album, key = { "message:${it.id}" }) { AlbumItem(it, original) }
    }
}

@Composable
private fun WeekHeader(starts: List<LocalDate>, index: Int, days: List<StoryDay>, select: (LocalDate) -> Unit) {
    val start = starts[index]
    StoryCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ select(starts[index + 1]) }, enabled = index < starts.lastIndex) {
                Icon(Icons.Outlined.ChevronLeft, "较早一周有记录的回忆")
            }
            Text(if (index == 0) "本周" else "往期回忆", Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium)
            IconButton({ select(starts[index - 1]) }, enabled = index > 0) {
                Icon(Icons.Outlined.ChevronRight, "较新一周的回忆")
            }
        }
        Caption("$start 至 ${start.plusDays(6)} · 周一到周日")
        if (days.isNotEmpty()) {
            Text("这一周聊了 ${days.count { it.messages > 0 }} 天，留下 ${days.sumOf { it.messages }} 条聊天。")
            Caption("${days.sumOf { it.memories.size }} 条记忆更新  ·  ${days.sumOf { it.album.size }} 个相册片段")
        }
        Caption("仅在本机回顾，不会自动保存。")
    }
}

@Composable
private fun MemoryItem(record: StoryMemory, detail: (String) -> Unit, original: (String) -> Unit) {
    val node = record.node
    StoryCard {
        val subject = when {
            record.fictional -> "虚构角色生活"
            record.agreement -> "共同约定"
            record.personal -> "关于我"
            else -> "关系记录"
        }
        Caption("$subject · ${node.updatedAt.localTime()} 更新")
        Text(node.content)
        MemoryDisclosure("记忆详情与来源") {
            record.messageId?.let { OriginalLink(it, original) }
            TextButton(onClick = { detail(node.id) }) { Text("查看记忆详情") }
        }
    }
}

@Composable
private fun AlbumItem(message: StoryMessage, original: (String) -> Unit) {
    StoryCard {
        val speaker = if (message.role == "user") "我" else "虚构角色回复"
        val kind = if (message.favorite) "收藏" else "图片"
        Caption("$speaker · $kind · ${message.time.localTime()}")
        message.image?.takeIf { it.isNotBlank() }?.let { image ->
            if (image.startsWith("content://") || image.startsWith("file://")) {
                SubcomposeAsyncImage(model = image, contentDescription = "聊天原图",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp), contentScale = ContentScale.Fit,
                    error = { Caption("本机图片已不可用") })
            } else Caption("非本机图片，未加载")
        }
        if (message.favorite && message.text.isNotBlank()) Text(message.text)
        OriginalLink(message.id, original)
    }
}

@Composable
private fun OriginalLink(id: String, original: (String) -> Unit) {
    TextButton(onClick = { original(id) }) { Text("回到聊天原文") }
}

@Composable
internal fun StoryFailure(retry: () -> Unit) {
    Column {
        Caption("本机记录暂时无法读取。")
        TextButton(onClick = retry) { Text("重新读取") }
    }
}

@Composable
private fun StoryCard(content: @Composable ColumnScope.() -> Unit) {
    CompactGlassSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, color = LocalVisualTheme.current.tokens.contentSecondary, style = MaterialTheme.typography.bodyMedium)
}
