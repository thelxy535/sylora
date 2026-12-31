package com.companion.cc.domain.story

/**
 * 开箱即用的故事模板：新手不必先想世界设定，点一下就能开写。
 * 模板只包含虚构文本，不读取已有角色，也不含任何用户数据。
 */
internal data class StoryTemplate(
    val id: String,
    val label: String,
    val title: String,
    val setting: String,
    val opening: String,
    val cast: List<StoryCastSeed>
)

internal data class StoryCastSeed(val name: String, val description: String)

internal object StoryTemplates {
    private val templates = listOf(
        StoryTemplate(
            id = "rain-cafe",
            label = "雨夜咖啡店",
            title = "凌晨两点的咖啡店",
            setting = "城市边缘一家只开到天亮的咖啡店。雨把玻璃糊成一片，店里的客人都带着不愿被人问起的事。",
            opening = "你推门进去，风把雨带进屋。店里只剩一盏灯亮着，柜台后的人抬起头。",
            cast = listOf(
                StoryCastSeed("阿栖", "咖啡店的店主，记得每个熟客的口味，也从不多问。"),
                StoryCastSeed("程野", "总在靠窗位置坐到天亮的客人，带着一台旧相机。")
            )
        ),
        StoryTemplate(
            id = "floating-city",
            label = "浮城落潮",
            title = "退潮之后",
            setting = "海退去后，只有在夜里才浮出水面的旧城。钟楼停在某个时刻，路灯还亮着，街上的水没过脚踝。",
            opening = "潮水正从石阶上退下去。远处钟楼敲了一声，安静得能听见水从屋檐滴下来。",
            cast = listOf(
                StoryCastSeed("念汐", "守钟人，知道这座城为什么沉下去。"),
                StoryCastSeed("找船的人", "来找一条三十年前失踪的船。")
            )
        ),
        StoryTemplate(
            id = "night-library",
            label = "深夜图书馆",
            title = "闭馆以后",
            setting = "有百年历史的大学图书馆，闭馆之后书会自己回到架上。留在这里的人把它当成避难所。",
            opening = "闭馆铃响过第三遍，你听见书架深处有人翻书。走廊的灯一盏一盏灭下来。",
            cast = listOf(
                StoryCastSeed("温岸", "夜班管理员，把每个来客都记在值班表上。"),
                StoryCastSeed("旁听生", "没有借书证，却总坐在同一个位置。")
            )
        ),
        StoryTemplate(
            id = "last-train",
            label = "末班地铁",
            title = "末班车会开到哪里",
            setting = "每晚最后一班地铁，从终点站发车后不再报站。车上的人各自要去一个不在时刻表上的地方。",
            opening = "车门关了。广播说本车不载客，可车厢里坐着几个人，谁也没有抬头。",
            cast = listOf(
                StoryCastSeed("抱收音机的人", "披着外套，怀里的旧收音机一直在响。"),
                StoryCastSeed("列车员", "只在两站之间出现，很在意有没有人下错站。")
            )
        )
    )

    fun all(): List<StoryTemplate> = templates

    fun byId(id: String): StoryTemplate? = templates.firstOrNull { it.id == id }

    /** 直接开写时用的故事名，避免新手卡在“起名”这一步。 */
    fun quickTitle(seed: Int): String {
        val names = listOf("我们没说出口的那件事", "天亮以前", "第三个夜晚", "把它留在旧城里")
        return names[Math.floorMod(seed, names.size)]
    }

    fun quickSetting(): String = templates[Math.floorMod(System.nanoTime().toInt(), templates.size)].setting
}
