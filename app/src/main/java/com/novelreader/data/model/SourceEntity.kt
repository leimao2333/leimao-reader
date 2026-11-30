package com.novelreader.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 源持久化实体（Room）。
 *
 * 存储已导入源的元信息和原始内容，App 重启后可恢复。
 */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    /** 内容类型：novel / comic / video */
    val type: String,
    val version: String,
    val author: String,
    val desc: String,
    val baseUrl: String,
    /** 原始格式：json / js */
    val format: String,
    /** 源原始内容（用于重建适配器） */
    val rawContent: String,
    val enabled: Boolean = true,
    /** 导入时间戳 */
    val createdAt: Long = System.currentTimeMillis(),
    /** 智能分类 */
    val category: String = "",
    /** 用户自定义分组名（v1.9.3.0，空串 = 未分组） */
    val groupName: String = "",
    /** 手动排序序号（v1.5.8.0，0 = 未手动排序） */
    val sortOrder: Int = 0,
)

/**
 * 源列表的轻量投影（v1.9.7.0）。
 *
 * 为什么不能直接 `SELECT *`：`rawContent` 是整份源配置（JS / JSON，几 KB 到几百 KB），
 * 用户库里几百个源时一次查询的结果会超过 **CursorWindow 的 2MB 上限**，SQLite 会截断
 * 并抛 `IllegalStateException: Couldn't read row N, col M from CursorWindow` ——
 * 这条异常打在 Room 的 Flow 上，协程里没人接，直接把进程带走（表现为「用着用着闪退」）。
 *
 * 所以列表类查询一律只取元信息，大字段用 [rawLength] 代替（判重只需要长度）。
 * 需要完整内容时用 `getById()` 单条取。
 */
data class SourceSummary(
    val id: String,
    val name: String,
    val type: String,
    val version: String,
    val author: String,
    val desc: String,
    val baseUrl: String,
    val format: String,
    val enabled: Boolean,
    val createdAt: Long,
    val category: String,
    val groupName: String,
    val sortOrder: Int,
    /** `LENGTH(rawContent)`：判重时比「谁的内容更完整」用，不把内容本体读出来 */
    val rawLength: Int,
)
