package com.brycewg.pinme.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "preference")
data class PreferenceEntity(
    @PrimaryKey val prefKey: String,
    val value: String
)

@Entity(tableName = "extract")
data class ExtractEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val emoji: String? = null,
    val qrCodeBase64: String? = null,
    val category: String = "card",
    val imagePath: String? = null, // 原图本地路径
    val url: String? = null,       // 原文链接
    val shortTitle: String? = null,// 简短标题，用于实况通知 (max 6-8 chars)
    val summary: String? = null,   // AI 生成的详细摘要
    val tags: String? = null,      // AI 生成的标签列表 (JSON String)
    val source: String = "screen",
    val rawModelOutput: String = "",
    val createdAtMillis: Long
)

@Entity(tableName = "market_item")
data class MarketItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,           // 标题，如"取件码"
    val contentDesc: String,     // 内容描述，如"取件码号"
    val emoji: String,           // 显示的emoji，如"📦"
    val capsuleColor: String,    // 胶囊颜色，如"#FFC107"
    val durationMinutes: Int,    // 显示时长（分钟）
    val isEnabled: Boolean = true,
    val isPreset: Boolean = false,  // 是否为预置类型（预置类型不可删除）
    val presetKey: String? = null,  // 预置类型的唯一标识，用于避免重复插入
    val createdAtMillis: Long = System.currentTimeMillis()
)

