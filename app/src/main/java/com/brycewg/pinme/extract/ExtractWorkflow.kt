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
        val entity = ExtractEntity(
            title = parsed.title,
            content = parsed.content,
            emoji = parsed.emoji,
            category = parsed.category,
            imagePath = imagePath, // Save path
            url = null, // Future: extract URL from text or accessibility
            source = "screen",
            rawModelOutput = modelOutput,
            createdAtMillis = System.currentTimeMillis()
        )

        val id = dao.insertExtract(entity)

        // 清理超出限制的旧记录
        val maxCount = dao.getPreference(Constants.PREF_MAX_HISTORY_COUNT)
            ?.toIntOrNull()
            ?.coerceIn(1, 20)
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
        return "从截图中提取最重要的信息。判断是卡券类（如取件码、取餐码、火车票）还是内容类（如文章、视频、图片）。输出 JSON。"
    }

    private fun buildTextSystemPrompt(marketItems: List<MarketItemEntity>): String {
        // ... (省略部分，为了简单，我们可以复用 buildSystemPrompt 的大部分逻辑，或者单独优化)
        // 这里为了快速实现，我将只修改 buildSystemPrompt，因为 buildTextSystemPrompt 用于纯文本，不太涉及截图的复杂分类
        // 但最好也保持一致。
        return buildSystemPrompt(marketItems) // 临时复用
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
   - **视频**：title=视频标题, content=发布者或来源, emoji=�
   - **图片/生活**：title=图片主题, content=画面描述或文字提取, emoji=�️
   - **其他文本**：title=主题, content=内容摘要, emoji=�

## 输出格式
仅输出 JSON：
{"title":"标题","content":"内容","emoji":"图标","category":"card 或 memo"}

## 示例
{"title":"取餐码","content":"A128","emoji":"☕","category":"card"}
{"title":"深度学习入门","content":"本文介绍了神经网络的基础原理...","emoji":"📰","category":"memo"}
{"title":"搞笑猫咪合集","content":"发布者：萌宠TV","emoji":"🎬","category":"memo"}
{"title":"风景","content":"日落时的海边沙滩","emoji":"🖼️","category":"memo"}
        """.trimIndent()
    }
}
