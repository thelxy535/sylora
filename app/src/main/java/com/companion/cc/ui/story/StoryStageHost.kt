package com.companion.cc.ui.story

import com.companion.cc.domain.model.ChatCharacter
import com.companion.cc.domain.story.StoryScene
import com.companion.cc.domain.story.StoryIntent
import com.companion.cc.domain.story.StoryPace
import com.companion.cc.domain.story.StoryPov

/**
 * 阅读页的外部动作集合。UI 只声明「能做什么」，具体由 ViewModel 实现，
 * 这样界面可以在测试里独立渲染，不需要构造整条依赖链。
 */
internal class StoryStageHost(
    val submit: (StoryIntent, String, String?) -> Unit = { _, _, _ -> },
    val retry: () -> Unit = {},
    val stop: () -> Unit = {},
    val undoLastTurn: () -> Unit = {},
    val rewindBefore: (String) -> Unit = {},
    val switchRole: (String) -> Unit = {},
    val discardPending: () -> Unit = {},
    val reviseAndRetry: (String) -> Unit = {},
    val deleteWorld: (String) -> Unit = {},
    val saveDetails: (String, String, String) -> Unit = { _, _, _ -> },
    val transcript: () -> String? = { null },
    val markExported: () -> Unit = {},
    val consumeDraftAction: () -> Unit = {},
    val saveDirective: (StoryPov, StoryPace, String, Boolean) -> Unit = { _, _, _, _ -> },
    val addLore: (String, String) -> Unit = { _, _ -> },
    val removeLore: (String) -> Unit = {},
    val toggleLore: (String) -> Unit = {},
    val branch: (String?) -> Unit = {},
    val saveScene: (StoryScene) -> Unit,
    val addExisting: (ChatCharacter) -> Unit,
    val addOriginal: (String, String) -> Unit
)

internal fun StoryWorldViewModel.stageHost() = StoryStageHost(
    submit = { intent, text, target -> submit(intent, text, target) }, retry = ::retry, stop = ::stop,
    undoLastTurn = ::undoLastTurn, rewindBefore = ::rewindBefore, switchRole = ::switchRole,
    discardPending = ::discardPending, reviseAndRetry = ::reviseAndRetry, deleteWorld = ::deleteWorld,
    saveDetails = ::saveDetails, transcript = ::transcript, markExported = ::markExported,
    consumeDraftAction = ::consumeDraftAction, saveDirective = ::saveDirective, addLore = ::addLore,
    removeLore = ::removeLore, toggleLore = ::toggleLore, branch = ::branchFrom,
    saveScene = ::saveScene, addExisting = ::addExisting, addOriginal = ::addOriginal
)