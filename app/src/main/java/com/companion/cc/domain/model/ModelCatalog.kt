package com.companion.cc.domain.model

/** Only single-file GGUFs. A mirror may resume another source only for the exact same digest. */
class CatalogModel internal constructor(
    val name: String,
    val use: String,
    val reason: String,
    val license: String,
    val repo: String,
    val fileName: String,
    val bytes: Long,
    val sha256: String,
    mirrored: Boolean = false,
    hfMirror: Boolean = false
) {
    val page = "https://huggingface.co/$repo"
    val sources = buildMap {
        if (mirrored) put("魔搭", "https://www.modelscope.cn/models/$repo/resolve/master/$fileName")
        if (hfMirror) put("HF-Mirror（第三方）", "https://hf-mirror.com/$repo/resolve/main/$fileName?download=true")
        put("Hugging Face", "$page/resolve/main/$fileName?download=true")
    }
}

private fun qwen(scale: String, use: String, reason: String, bytes: Long, sha: String) = CatalogModel(
    "Qwen2.5 $scale", use, reason, if (scale == "3B") "Qwen Research（研究用途，使用前请确认条款）" else "Apache 2.0",
    "Qwen/Qwen2.5-$scale-Instruct-GGUF", "qwen2.5-${scale.lowercase()}-instruct-q4_k_m.gguf", bytes, sha, mirrored = true
)

internal val dailyModel = qwen("1.5B", "日常陪伴", "适合中文闲聊和简短角色互动。比 0.5B 更能兼顾语气和细节，负担低于 3B。",
    1_117_320_736, "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e")
internal val lightModel = qwen("0.5B", "入门试跑", "适合中文问候和短对话，内存占用低。复杂人设和长剧情容易遗漏。",
    491_400_032, "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db")
internal val compactModel = CatalogModel(
    "MiniCPM4 0.5B", "节省空间", "这里体积最小，适合在手机上尝试中文短问答。复杂角色扮演建议换更大的模型。",
    "Apache 2.0", "mradermacher/MiniCPM4-0.5B-GGUF", "MiniCPM4-0.5B.Q4_K_M.gguf",
    278_689_216, "c77c0e149683e2d29c5537128b7679fa7e3c6205c91021dc11f465b9424ac231", hfMirror = true
)
internal val modelCatalog = listOf(
    dailyModel, lightModel,
    qwen("3B", "多轮剧情", "适合中文多轮剧情和细致人设。内存需求较高，回复可能更慢。",
        2_104_932_768, "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d"),
    CatalogModel(
        "Qwen3 4B Instruct 2507", "细致人设", "非思考版，适合中文长指令和复杂角色设定。文件较大，建议内存充足时使用。",
        "Apache 2.0", "unsloth/Qwen3-4B-Instruct-2507-GGUF", "Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
        2_497_281_120, "3605803b982cb64aead44f6c1b2ae36e3acdb41d8e46c8a94c6533bc4c67e597", mirrored = true
    ),
    compactModel,
    CatalogModel(
        "Gemma 3 1B IT", "多语言交流", "适合短句练习和多语言闲聊。仅支持文字，中文角色细节建议与千问对比。",
        "Gemma 使用条款", "ggml-org/gemma-3-1b-it-GGUF", "gemma-3-1b-it-Q4_K_M.gguf",
        806_058_240, "8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135", mirrored = true
    ),
    CatalogModel(
        "Llama 3.2 1B Instruct", "英语陪练", "适合轻量英语对话和场景扮演。中文不在官方支持语言之列，中文聊天优先选千问。",
        "Llama 3.2 社区许可", "bartowski/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
        807_694_464, "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83", mirrored = true
    ),
    CatalogModel(
        "DeepSeek R1 蒸馏 1.5B", "推理问答", "适合需要分步分析的中文问题。可能输出思考过程、占用更多词元，不适合追求即时回应的角色对话。",
        "原模型 MIT · 量化仓库 Apache 2.0", "unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
        "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", 1_117_321_312,
        "f3bdf9cf31dee4b57ae4e455a1cb0d01b5c2c1b50d72d3112141c195506c2840", mirrored = true
    )
)
