package com.brycewg.pinme.extract

import org.json.JSONObject

data class ExtractParsed(
    val title: String,
    val content: String,
    val emoji: String? = null,
    val category: String = "card",
    val shortTitle: String? = null,
    val summary: String? = null
)

object ExtractParsing {
    fun parseModelOutput(modelOutput: String): ExtractParsed {
        // 1. 尝试提取 JSON 字符串（处理 Markdown 包裹的情况）
        val jsonContent = extractFirstJsonObject(modelOutput) ?: modelOutput.trim()
        
        // 2. 修复 JSON 格式（去除末尾逗号）
        val fixedJson = fixJsonFormat(jsonContent)
        
        val json = tryParseJsonObject(fixedJson)
        if (json != null) {
            val title = json.optString("title", "").trim()
            val content = json.optString("content", "").trim()
            val emoji = json.optString("emoji", "").trim().takeIf { it.isNotBlank() }
            val category = json.optString("category", "card").trim().lowercase().takeIf { it.isNotBlank() } ?: "card"
            val shortTitle = json.optString("short_title", "").trim().takeIf { it.isNotBlank() }
            val summary = json.optString("summary", "").trim().takeIf { it.isNotBlank() }
            
            if (title.isNotBlank()) { // 只要有标题就认为是有效的
                return ExtractParsed(
                    title = title, 
                    content = content, 
                    emoji = emoji, 
                    category = category,
                    shortTitle = shortTitle,
                    summary = summary
                )
            }
        }

        return ExtractParsed(
            title = "识别结果",
            content = modelOutput.trim(), // 失败时保留原始输出以便调试
            category = "memo"
        )
    }

    private fun tryParseJsonObject(input: String?): JSONObject? {
        if (input.isNullOrBlank()) return null
        return try {
            JSONObject(input)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 修复 JSON 格式问题
     * 主要处理 LLM 常犯的错误：末尾逗号
     */
    private fun fixJsonFormat(json: String): String {
        // 移除对象末尾的逗号: , } -> }
        var fixed = json.replace(Regex(",\\s*\\}"), "}")
        // 移除数组末尾的逗号: , ] -> ]
        fixed = fixed.replace(Regex(",\\s*\\]"), "]")
        return fixed
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1)
        }
        return null
    }
}
