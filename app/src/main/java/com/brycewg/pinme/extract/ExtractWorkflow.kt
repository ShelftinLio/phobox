package com.brycewg.pinme.extract

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.brycewg.pinme.Constants
import com.brycewg.pinme.Constants.LlmProvider
import com.brycewg.pinme.db.DatabaseProvider
import com.brycewg.pinme.db.ExtractEntity
import com.brycewg.pinme.db.MarketItemEntity
import com.brycewg.pinme.vllm.VllmClient
import com.brycewg.pinme.vllm.getLlmScopedPreferenceWithLegacyFallback
import org.json.JSONArray
import java.io.ByteArrayOutputStream

class ExtractWorkflow(
    private val context: Context,
    private val vllmClient: VllmClient = VllmClient()
) {
    suspend fun processScreenshot(bitmap: Bitmap): ExtractEntity {
        if (!DatabaseProvider.isInitialized()) {
            DatabaseProvider.init(context)
        }
        val dao = DatabaseProvider.dao()

        // 读取供应商配置
        val provider = LlmProvider.fromStoredValue(dao.getPreference(Constants.PREF_LLM_PROVIDER))

        // 根据供应商确定 baseUrl
        val baseUrl = when (provider) {
            LlmProvider.CUSTOM -> dao.getLlmScopedPreferenceWithLegacyFallback(
                Constants.PREF_LLM_CUSTOM_BASE_URL,
                provider
            )
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("自定义模式下必须设置 Base URL")
            else -> provider.baseUrl
        }

        val apiKey = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_API_KEY, provider)
            ?.takeIf { it.isNotBlank() }
        val model = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_MODEL, provider)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: provider.defaultModel.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("必须设置模型 ID")
        val temperature = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_TEMPERATURE, provider)
            ?.toDoubleOrNull()
            ?: 0.1
        // 读取启用的市场类型
        val marketItems = dao.getEnabledMarketItems()
        val systemPrompt = buildSystemPrompt(marketItems)

        val imageBase64 = bitmap.toCompressedBase64()
        val userPrompt = buildUserPrompt(marketItems)

        val modelOutput = vllmClient.chatCompletionWithImage(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            imageBase64 = imageBase64,
            temperature = temperature
        )

        // Save original screenshot
        val imagePath = saveBitmapToStorage(bitmap)

        val parsed = ExtractParsing.parseModelOutput(modelOutput)
        
        // Convert tags list to JSON string for storage
        val tagsString = if (parsed.tags.isNotEmpty()) {
            JSONArray(parsed.tags).toString()
        } else null

        val entity = ExtractEntity(
            title = parsed.title,
            content = parsed.content,
            emoji = parsed.emoji,
            category = parsed.category,
            shortTitle = parsed.shortTitle, // Added shortTitle mapping
            imagePath = imagePath, // Save path
            url = null, // Future: extract URL from text or accessibility
            source = "screen",
            rawModelOutput = modelOutput,
            createdAtMillis = System.currentTimeMillis(),
            summary = parsed.summary, // Added summary mapping
            tags = tagsString // Added tags mapping
        )

        val id = dao.insertExtract(entity)

        // 清理超出限制的旧记录
        val maxCount = dao.getPreference(Constants.PREF_MAX_HISTORY_COUNT)
            ?.toIntOrNull()
            ?.coerceIn(1, 500)
            ?: Constants.DEFAULT_MAX_HISTORY_COUNT
        dao.trimExtractsToLimit(maxCount)

        return entity.copy(id = id)
    }

    private fun saveBitmapToStorage(bitmap: Bitmap): String {
        val filename = "extract_${System.currentTimeMillis()}.jpg"
        val file = java.io.File(context.filesDir, "images").apply { mkdirs() }
            .let { java.io.File(it, filename) }
        
        java.io.FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        return file.absolutePath
    }

    /**
     * 将 Bitmap 压缩为 JPEG 格式的 Base64 字符串
     * - 按比例缩放到最大宽度以减少传输数据量
     * - 使用 JPEG 有损压缩大幅减小文件体积（相比 PNG 可减少 80-90%）
     */
    private fun Bitmap.toCompressedBase64(): String {
        val scaledBitmap = scaleToMaxWidth(Constants.SCREENSHOT_MAX_WIDTH)
        val stream = ByteArrayOutputStream()
        scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
        if (scaledBitmap !== this) {
            scaledBitmap.recycle()
        }
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * 按比例缩放 Bitmap 到指定最大宽度
     * 如果原图宽度小于等于目标宽度，返回原图
     */
    private fun Bitmap.scaleToMaxWidth(maxWidth: Int): Bitmap {
        if (width <= maxWidth) return this
        val scale = maxWidth.toFloat() / width
        val newHeight = (height * scale).toInt()
        return Bitmap.createScaledBitmap(this, maxWidth, newHeight, true)
    }

    /**
     * 从纯文本中提取关键信息（不保存到数据库）
     * 用于手动添加记录时的智能提取功能
     */
    suspend fun extractFromText(text: String): ExtractParsed {
        if (!DatabaseProvider.isInitialized()) {
            DatabaseProvider.init(context)
        }
        val dao = DatabaseProvider.dao()

        // 读取供应商配置
        val provider = LlmProvider.fromStoredValue(dao.getPreference(Constants.PREF_LLM_PROVIDER))

        // 根据供应商确定 baseUrl
        val baseUrl = when (provider) {
            LlmProvider.CUSTOM -> dao.getLlmScopedPreferenceWithLegacyFallback(
                Constants.PREF_LLM_CUSTOM_BASE_URL,
                provider
            )
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("自定义模式下必须设置 Base URL")
            else -> provider.baseUrl
        }

        val apiKey = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_API_KEY, provider)
            ?.takeIf { it.isNotBlank() }
        val model = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_MODEL, provider)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: provider.defaultModel.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("必须设置模型 ID")
        val temperature = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_TEMPERATURE, provider)
            ?.toDoubleOrNull()
            ?: 0.1

        // 读取启用的市场类型
        val marketItems = dao.getEnabledMarketItems()
        val systemPrompt = buildTextSystemPrompt(marketItems)

        val modelOutput = vllmClient.chatCompletion(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            systemPrompt = systemPrompt,
            userPrompt = text,
            temperature = temperature
        )

        return ExtractParsing.parseModelOutput(modelOutput)
    }

    private fun buildUserPrompt(marketItems: List<MarketItemEntity>): String {
        return """
            请分析截图，提取关键信息并以 JSON 格式输出。
            
            重要要求：
            1. **判断类型**：是【卡券票据 (card)】（如取件码、订单）还是【内容闪记 (memo)】（如文章、视频、聊天）？
            2. **生成摘要 (summary)**（仅对 **memo** 生效）：
               - 必须生成**详细、分点**摘要，且**严格基于截图可见信息**；看不清/未出现的内容必须写“未显示”或“不确定”，禁止编造。
               - **强制格式**："[一句话开场]。\n · [要点1]；\n · [要点2]；\n · [要点3]..."
               - **注意**：使用 " · " (空格+点+空格) 作为列表符号，并且每个要点前必须换行 "\n"。
               - **要点数量**：至少 3 条，建议 4-6 条。
               - **要点覆盖维度**（尽量都写到，缺失则标注未显示/不确定）：
                 1) 基本信息：标题/主题、平台/App（能识别则写）、作者/发布者、发布时间、地点；
                 2) 正文关键信息：提炼 2-4 个内容要点（事实/结论/方法/观点/列表/对比）；
                 3) 数据与指标：金额、数字、参数、互动数据（阅读/点赞/评论/播放/收听等）必须原样保留；
                 4) 图片/界面分析：封面或画面内容、页面结构（返回键/三点菜单/耳机等图标）、是否为文章/视频/聊天等；
                 5) 完整性：是否截断、缺失哪些部分（如正文下半段/评论区/链接等）。
               - **数据保留**：所有数字、金额、参数（如 ¥, GB, 粉丝数）必须**原样保留**，精确到个位。
            3. **短标题**：memo 类必须生成 10 字以内的短标题。
            
            输出示例：
            {"title":"...","short_title":"...","content":"...","summary":"这是一条关于...的记录。\n · 要点一：...；\n · 要点二：...；\n · 要点三：...","emoji":"📝","category":"memo","tags":["..."]}
        """.trimIndent()
    }

    private fun buildTextSystemPrompt(marketItems: List<MarketItemEntity>): String {
        return buildSystemPrompt(marketItems) // 临时复用
    }

    suspend fun generateDailySummary(): ExtractEntity {
        if (!DatabaseProvider.isInitialized()) {
            DatabaseProvider.init(context)
        }
        val dao = DatabaseProvider.dao()
        val startOfDay = getStartOfDayMillis()
        val todayItems = dao.getExtractsAfter(startOfDay)

        if (todayItems.isEmpty()) {
            throw IllegalStateException("今天还没有任何记录，无法生成简报")
        }

        // 过滤掉已有的每日简报，避免递归总结
        val filteredItems = todayItems.filter { !it.title.contains("每日简报") }
        if (filteredItems.isEmpty()) {
             throw IllegalStateException("今天只有简报，无需重复生成")
        }
        
        // 查找是否已有今日简报，如果有，提取其 content (用户随笔)
        // 逻辑：找到 source='daily_digest' 且时间在今天的记录
        // 注意：getExtractsAfter 已经包含了今天的记录，我们在这里筛选
        val existingDigest = todayItems.find { it.source == "daily_digest" }
        val existingContent = existingDigest?.content ?: ""

        val contextText = filteredItems.joinToString("\n\n") { 
            "【${android.text.format.DateFormat.format("HH:mm", it.createdAtMillis)}】${it.title}\n摘要：${it.summary ?: it.content}\n标签：${it.tags}" 
        }

        val dateStr = android.text.format.DateFormat.format("yyyy-MM-dd", System.currentTimeMillis())
        val userPrompt = """
            请根据用户今天的记录，生成一份【每日简报】。
            
            今日记录：
            $contextText
            
            要求：
            1. 标题：📅 每日简报 $dateStr
            2. 内容：content 字段请留空字符串 ""，或者仅包含引导语 "点击此处记录今天的心情..."。不要生成任何实际的总结内容。
            3. 摘要（summary）：这是最重要的部分！请对上述所有记录进行深度的归纳和总结。请按主题将今天的内容分为几个板块（如“工作”、“学习”、“灵感”等），并分点叙述。内容要详实、有洞察力，字数不少于 300 字。
            4. 标签：包含 ["每日复盘"] 和其他关键主题标签。
            
            请直接输出 JSON 格式。
        """.trimIndent()

        // 读取配置 (复用 processScreenshot 中的逻辑)
        val provider = LlmProvider.fromStoredValue(dao.getPreference(Constants.PREF_LLM_PROVIDER))
        val baseUrl = when (provider) {
            LlmProvider.CUSTOM -> dao.getLlmScopedPreferenceWithLegacyFallback(
                Constants.PREF_LLM_CUSTOM_BASE_URL,
                provider
            )?.trim()?.takeIf { it.isNotBlank() } ?: throw IllegalStateException("自定义模式下必须设置 Base URL")
            else -> provider.baseUrl
        }
        val apiKey = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_API_KEY, provider)?.takeIf { it.isNotBlank() }
        val model = dao.getLlmScopedPreferenceWithLegacyFallback(Constants.PREF_LLM_MODEL, provider)?.trim()?.takeIf { it.isNotBlank() }
            ?: provider.defaultModel.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("必须设置模型 ID")
        val temperature = 0.3 // 稍微高一点创意

        // 构建简报专用的 System Prompt
        val systemPrompt = """
            你是一个专业的个人知识助理。你的任务是分析用户的每日碎片化记录，生成结构化的日报。
            输出格式必须为纯 JSON，不要包含 Markdown 代码块标记（如 ```json）：
            {"title":"...", "content":"...", "summary":"...", "emoji":"📅", "category":"memo", "tags":["..."]}
        """.trimIndent()

        val modelOutput = vllmClient.chatCompletion(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            temperature = temperature
        )

        val parsed = ExtractParsing.parseModelOutput(modelOutput)
        
        // 转换标签
        val tagsString = if (parsed.tags.isNotEmpty()) {
            JSONArray(parsed.tags).toString()
        } else {
            JSONArray().put("每日复盘").toString()
        }
        
        // 决定最终的 content：如果有旧的随笔，优先使用；否则使用新生成的（通常是空或引导语）
        // 注意：parsed.content 通常为空或引导语。如果 existingContent 有实质内容，我们要保留它。
        val finalContent = if (existingContent.isNotBlank() && existingContent != "点击此处记录今天的心情...") {
            existingContent
        } else {
            parsed.content
        }

        val entity = ExtractEntity(
            title = parsed.title,
            content = finalContent, // 使用合并后的内容
            emoji = parsed.emoji ?: "📅",
            category = "memo",
            shortTitle = "每日简报",
            summary = parsed.summary,
            tags = tagsString,
            source = "daily_digest",
            rawModelOutput = modelOutput,
            createdAtMillis = System.currentTimeMillis()
        )

        // 在插入新简报前，删除今天旧的简报（如果有），实现更新/覆盖效果
        dao.deleteDailyDigestForDay(startOfDay)

        val id = dao.insertExtract(entity)
        return entity.copy(id = id)
    }

    private fun getStartOfDayMillis(): Long {
        val calendar = java.util.Calendar.getInstance()
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
        calendar.set(java.util.Calendar.MINUTE, 0)
        calendar.set(java.util.Calendar.SECOND, 0)
        calendar.set(java.util.Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun buildSystemPrompt(marketItems: List<MarketItemEntity>): String {
        // 分离无匹配类型和其他类型
        val normalTypes = marketItems.filter { it.presetKey != "no_match" }
        
        val typesSection = if (normalTypes.isNotEmpty()) {
            val typesList = normalTypes.joinToString("\n") { item ->
                "- **${item.title}**：${item.contentDesc} -> category: \"card\""
            }
            """
## 优先识别类型 (category: "card")
$typesList
"""
        } else {
            ""
        }

        return """
你是智能信息提取助手。请分析截图内容，判断其属于【卡券票据】还是【内容闪记】，并提取关键信息。

$typesSection

## 识别规则
1. **卡券票据 (card)**：
   - 包含明确的验证码、取件码、取餐码、票据号、订单状态等。
   - 必须严格匹配上述“优先识别类型”中的 title。
   - content 提取核心号码或状态。
   
2. **内容闪记 (memo)**：
   - **文章/新闻**：title=文章标题, content=摘要或关键句, emoji=📰
   - **视频**：title=视频标题, content=发布者或来源, emoji=🎬
   - **图片/生活**：title=图片主题, content=画面描述或文字提取, emoji=🖼️
   - **其他文本**：title=主题, content=内容摘要, emoji=📝

3. **短标题 (short_title)**：
   - **卡券类 (card)**：与 title 保持一致或微调，如"取餐码"。
   - **闪记类 (memo)**：必须生成。**极简概括**，严格限制在 10 个汉字以内。如"AIGC 流量报告"。

4. **详细摘要 (summary)**：
   - **卡券类 (card)**：与 content 保持一致或简要说明。
   - **闪记类 (memo)**：必须生成。请严格遵循以下要求：
     
     **格式模板**：
     "[一句简短的开场白，说明这是哪类内容+主题]。\n · [维度1]：[信息]；\n · [维度2]：[信息]；\n · [维度3]：[信息]..."
     
     **强制规则**：
     1) **禁止**只输出一句话。必须包含至少 3 个要点。
     2) **换行**：每个要点必须换行，即 "\n · "。
     3) **符号**：使用中圆点 " · " (U+00B7) 作为列表符。
     4) **严禁编造**：摘要必须严格基于截图可见内容。任何缺失/模糊信息，写“未显示”或“不确定”，不要用常识补齐。
     5) **要点维度要求**（尽量覆盖，缺失则标注未显示/不确定）：
        - 来源/类型：文章/新闻/视频/聊天/图片等 + 平台/App（能识别则写）
        - 标题/作者/发布时间/地点（如出现）
        - 正文要点：2-4 个关键内容点（事实/结论/对比/步骤/列表）
        - 数字与指标：金额、参数、互动数据（阅读/点赞/评论/播放/收听等）必须原样保留
        - 图片/界面分析：封面或画面内容、关键 UI 元素（返回键、三点菜单、耳机图标等）
        - 完整性：是否截断、缺失哪些区域
     6) 原文很短时，为满足分点格式：优先补充“来源/界面/图片/互动数据/截断情况”等**截图可见维度**，不要补背景知识。

5. **标签 (tags)**：
   - 生成 3-5 个关键标签，用于分类和检索。
   - 例如：["AI", "报告", "2025"] 或 ["取餐码", "咖啡", "星巴克"]。

## 输出格式
仅输出纯 JSON 字符串，**不要**包含 markdown 格式（如 ```json），**不要**在末尾添加逗号：
{"title":"标题","short_title":"短标题","content":"简要内容/提取码","summary":"详细摘要","emoji":"图标","category":"card 或 memo","tags":["标签1","标签2"]}

## 示例
{"title":"取餐码","short_title":"取餐码","content":"A128","summary":"A128","emoji":"☕","category":"card","tags":["取餐码","咖啡"]}
{"title":"MIUI/小米 Xiaomi 17 Pro 闲鱼验货报告","short_title":"小米17Pro验货","content":"12GB+512GB 黑色","summary":"这是一条关于 MIUI/小米 Xiaomi 17 Pro 的闲鱼验货报告。\n · 基本信息：型号为 MIUI/小米 Xiaomi 17 Pro，配置 12GB+512GB，颜色黑色，版本为中国大陆版，网络类型全网通；\n · 成色与功能：成色 99 新几乎无使用痕迹，功能评级 S，无维修更换、电池健康度 95%+、品牌保修 30+天；\n · 质检情况：需关注项 0，全部质检项 75，机身外观、设备功能、拆修温流等均通过检测；\n · 价格与购买：售价 4299 元，可立即购买。","emoji":"📱","category":"memo","tags":["小米17Pro","闲鱼","验货报告","手机"]}
{"title":"活动现场 B 站视频","short_title":"B站活动现场","content":"发布者：漂泊 Poker","summary":"这是一条关于活动现场的 B 站视频。\n · 现场展示：视频中展示了带有艺术图案的卡片；\n · 创作者信息：发布者为漂泊 Poker，拥有 60 万粉丝；\n · 互动数据：视频获 4.3 万播放、3144 点赞、59 评论、320 收藏、47 转发；\n · 创作者感慨：发出“这样的活动现场，什么时候能有下次？”的感慨。","emoji":"🎬","category":"memo","tags":["B站","活动现场","漂泊Poker","视频"]}
{"title":"小米 17 Pro 闲鱼商品列表","short_title":"小米17Pro列表","content":"多款小米手机出售","summary":"这是关于小米 17 Pro 的闲鱼商品列表信息。\n · 商品一：MIUI/小米 Xiaomi 17 Pro 12GB+512GB 中国大陆，99 新·功能 S|几乎全新，售价¥4299，支持 7 天无理由退货，商家在重庆；\n · 商品二：MIUI/小米 Xiaomi 17 Pro 12GB+512GB 中国大陆，95 新·功能 S|轻微磕碰划痕，售价¥4131（已降 17 元），支持 7 天无理由退货，商家在四川；\n · 商品三：99 新全套小米 17Pro 紫色 16+512G 国行，包邮；","emoji":"�","category":"memo","tags":["小米17Pro","闲鱼","商品列表","二手手机"]}
        """.trimIndent()
    }
}
