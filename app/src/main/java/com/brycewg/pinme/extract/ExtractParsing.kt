package com.brycewg.pinme.extract

import org.json.JSONObject

data class ExtractParsed(
    val title: String,
    val content: String,
    val emoji: String? = null,
    val category: String = "card",
    val shortTitle: String? = null,
    val summary: String? = null,
    val tags: List<String> = emptyList()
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
            
            val tags = mutableListOf<String>()
            val tagsJson = json.optJSONArray("tags")
            if (tagsJson != null) {
                for (i in 0 until tagsJson.length()) {
                    val tag = tagsJson.optString(i, "").trim()
                    if (tag.isNotBlank()) {
                        tags.add(tag)
                    }
                }
            }
            
            if (title.isNotBlank()) { // 只要有标题就认为是有效的
                return ExtractParsed(
                    title = title, 
                    content = content, 
                    emoji = emoji, 
                    category = category,
                    shortTitle = shortTitle,
                    summary = summary,
                    tags = tags
                )
            }
        }

        // 3. Fallback: 如果 JSON 解析失败（可能是截断或格式错误），尝试用正则提取
        // 这是一个兜底方案，确保即使 JSON 坏了，也能展示部分内容
        return tryParseWithRegex(modelOutput) ?: ExtractParsed(
            title = "识别结果",
            content = modelOutput.trim(), // 失败时保留原始输出以便调试
            category = "memo"
        )
    }

    private fun tryParseWithRegex(text: String): ExtractParsed? {
        try {
            val titleRegex = Regex("\"title\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            val summaryRegex = Regex("\"summary\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            val contentRegex = Regex("\"content\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            
            val title = titleRegex.find(text)?.groupValues?.get(1)
            val summary = summaryRegex.find(text)?.groupValues?.get(1)
            val content = contentRegex.find(text)?.groupValues?.get(1)
            
            if (!title.isNullOrBlank()) {
                // 解码 Unicode 转义字符（简单的反转义）
                fun unescape(s: String?): String {
                    if (s == null) return ""
                    return s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")
                }

                return ExtractParsed(
                    title = unescape(title),
                    content = unescape(content),
                    summary = unescape(summary),
                    category = "memo",
                    tags = emptyList() // 正则提取标签比较麻烦，暂时忽略
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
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
        // 1. 先尝试移除 markdown 标记
        var cleanText = text.replace("```json", "", ignoreCase = true)
        cleanText = cleanText.replace("```", "")
        
        // 2. 查找第一个 { 和最后一个 }
        val start = cleanText.indexOf('{')
        val end = cleanText.lastIndexOf('}')
        
        if (start >= 0 && end > start) {
            return cleanText.substring(start, end + 1)
        }
        
        // 3. 如果找不到，可能整个文本就是内容（极端情况），返回 null 让上层处理
        return null
    }
}
