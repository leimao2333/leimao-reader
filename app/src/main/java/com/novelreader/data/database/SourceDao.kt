package com.novelreader.data.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.novelreader.data.model.SourceEntity
import com.novelreader.data.model.SourceSummary
import kotlinx.coroutines.flow.Flow

/**
 * 源 DAO。
 */
@Dao
interface SourceDao {

    /**
     * 观察全部源（**不含** rawContent）。
     *
     * v1.9.7.0：这里原来是 `SELECT *`。`rawContent` 是整份源配置，几百个源时单次查询
     * 结果超过 CursorWindow 的 2MB 上限，SQLite 截断后抛
     * `Couldn't read row N, col M from CursorWindow`，且在 Room 的 Flow 协程里没人接，
     * 直接崩掉进程。改为只取元信息 + `LENGTH(rawContent)`。
     */
    @Query(
        "SELECT id, name, type, version, author, desc, baseUrl, format, enabled, " +
            "createdAt, category, groupName, sortOrder, LENGTH(rawContent) AS rawLength " +
            "FROM sources ORDER BY createdAt DESC"
    )
    fun observeSummaries(): Flow<List<SourceSummary>>

    /** 全量源摘要（一次性查询，同上不取 rawContent） */
    @Query(
        "SELECT id, name, type, version, author, desc, baseUrl, format, enabled, " +
            "createdAt, category, groupName, sortOrder, LENGTH(rawContent) AS rawLength " +
            "FROM sources ORDER BY createdAt DESC"
    )
    suspend fun summaries(): List<SourceSummary>

    @Query(
        "SELECT id, name, type, version, author, desc, baseUrl, format, enabled, " +
            "createdAt, category, groupName, sortOrder, LENGTH(rawContent) AS rawLength " +
            "FROM sources WHERE type = :type ORDER BY createdAt DESC"
    )
    suspend fun summariesByType(type: String): List<SourceSummary>

    /**
     * 分页读取完整实体（含 rawContent）。
     *
     * v1.9.7.0：启动恢复源时**不能**一次 `SELECT *` 读全表 —— 几百个源的配置加起来
     * 超过 CursorWindow 的 2MB，SQLite 截断后抛 `Couldn't read row ... from CursorWindow`，
     * 而且这条查询跑在启动路径上，一崩就是「打开就闪退 / 源全没了播放不了」。
     * 现在按页取，每页只保证小于窗口上限。
     */
    @Query("SELECT * FROM sources ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun pageAll(limit: Int, offset: Int): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: SourceEntity)

    @Query("UPDATE sources SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    /**
     * 更新单个源的手动排序序号（v1.5.8.0）。
     */
    @Query("UPDATE sources SET sortOrder = :sortOrder WHERE id = :id")
    suspend fun setSortOrder(id: String, sortOrder: Int)

    // ===== 用户自定义分组（v1.9.3.0）=====

    /** 设置单个源的分组（空串 = 移出分组） */
    @Query("UPDATE sources SET groupName = :group WHERE id = :id")
    suspend fun setGroup(id: String, group: String)

    /** 批量把若干源挪进同一个分组（单条 SQL，只触发一次 invalidation） */
    @Query("UPDATE sources SET groupName = :group WHERE id IN (:ids)")
    suspend fun setGroupByIds(ids: List<String>, group: String)

    /** 分组改名：库里属于旧名字的源一并改掉 */
    @Query("UPDATE sources SET groupName = :newName WHERE groupName = :oldName")
    suspend fun renameGroup(oldName: String, newName: String)

    /** 删除分组：只把源移回「未分组」，绝不删源 */
    @Query("UPDATE sources SET groupName = '' WHERE groupName = :name")
    suspend fun clearGroup(name: String)

    /** 库里已经出现过的分组名（备份恢复等场景下补齐分组清单用） */
    @Query("SELECT DISTINCT groupName FROM sources WHERE groupName != '' ORDER BY groupName")
    suspend fun groupNames(): List<String>

    @Delete
    suspend fun delete(source: SourceEntity)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun deleteById(id: String)

    /**
     * 批量删除源（单条 SQL，只触发一次 invalidation）。
     *
     * v1.5.5.2 起用于「一键删除失效源」：循环 deleteById 会触发 N 次 Room invalidation，
     * 与 observeAll() 的 Flow 重新查询并发，导致 Cursor 读失效（Couldn't read row from
     * CursorWindow）闪退。改为单条 DELETE ... WHERE id IN (...) 只触发一次。
     */
    @Query("DELETE FROM sources WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}
