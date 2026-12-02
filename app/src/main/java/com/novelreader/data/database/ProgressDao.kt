package com.novelreader.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.novelreader.data.model.ProgressEntity

/**
 * 阅读/播放进度 DAO。
 */
@Dao
interface ProgressDao {

    @Query("SELECT * FROM progress")
    suspend fun getAll(): List<com.novelreader.data.model.ProgressEntity>

    @Query("SELECT * FROM progress WHERE sourceId = :sourceId AND itemId = :itemId LIMIT 1")
    suspend fun get(sourceId: String, itemId: String): ProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(progress: ProgressEntity)

    /**
     * 只更新「阅读位置」相关字段（v1.9.7.9），返回受影响行数（0 = 还没有这一行）。
     *
     * 为什么不整行 REPLACE：表里还有 `readSeconds`（本书累计阅读时长），它由另一条
     * 独立的 UPDATE 累加。整行覆盖会把它清零，靠「先读后写」也保不住（中间夹一次
     * 累加就丢）。这条 SQL 不碰该列，两条写路径互不干扰。
     *
     * 同时把 `updatedAt` 刷成当前时间 —— 书架按最近阅读排序就靠它。
     */
    @Query(
        """
        UPDATE progress SET
            itemType = :itemType,
            itemTitle = :itemTitle,
            itemCover = :itemCover,
            itemAuthor = :itemAuthor,
            chapterUrl = :chapterUrl,
            chapterTitle = :chapterTitle,
            chapterIndex = :chapterIndex,
            totalChapter = :totalChapter,
            textPosition = :textPosition,
            pageIndex = :pageIndex,
            playPositionMs = :playPositionMs,
            durationMs = :durationMs,
            updatedAt = :updatedAt
        WHERE sourceId = :sourceId AND itemId = :itemId
        """
    )
    suspend fun updatePosition(
        sourceId: String,
        itemId: String,
        itemType: String,
        itemTitle: String,
        itemCover: String?,
        itemAuthor: String?,
        chapterUrl: String,
        chapterTitle: String,
        chapterIndex: Int,
        totalChapter: Int,
        textPosition: Int,
        pageIndex: Int,
        playPositionMs: Long,
        durationMs: Long,
        updatedAt: Long = System.currentTimeMillis(),
    ): Int

    @Query("DELETE FROM progress WHERE sourceId = :sourceId AND itemId = :itemId")
    suspend fun delete(sourceId: String, itemId: String)

    /**
     * 清空全部进度记录（阅读历史「清空全部」用）。
     *
     * 批量删除指定条目在仓库层循环调用 [delete] 即可，无需额外 SQL。
     */
    @Query("DELETE FROM progress")
    suspend fun clearAll()

    /**
     * 按内容类型清空进度（v1.8.1.2）。
     *
     * 视频首页「继续观看」的一键清空用它：只删视频记录，
     * 小说 / 漫画的阅读进度原样保留。
     *
     * 大小写必须归一：保存路径（[ProgressRepositoryImpl.saveProgress]）统一写小写
     * `video`，而调用方传的是 `SourceType.name`（大写 `VIDEO`）。SQL 的 `=` 对 TEXT
     * 是 BINARY 比较，此前直接等值比较会删掉 0 行 —— 表现为「点了清空，列表纹丝不动」
     * （v1.9.6.3 修复）。这里用 UPPER 兼容历史数据里的大写记录。
     */
    @Query("DELETE FROM progress WHERE UPPER(IFNULL(itemType, '')) = UPPER(:type)")
    suspend fun clearByType(type: String)

    /**
     * 最近阅读列表：progress 表按更新时间倒序，左连接 books 表补充封面等字段。
     * 返回 [RecentReadingRow]（POJO 投影，非实体表）。
     *
     * 用子查询按 sourceId+itemId 去重（progress 表无该联合唯一约束，可能有多行，
     * 取每本书最新的一条 updatedAt），避免列表 key 重复。
     *
     * 标题/类型优先取 progress 表自有的 itemTitle/itemType（v4 起记录），
     * 回退到 books 表，最后回退章节标题。
     *
     * @param type 类型过滤；空字符串 = 不过滤（全部类型）
     */
    /**
     * 累加「本书累计阅读时长」（秒，v1.9.7.9）。
     *
     * 用 UPDATE 原地加，而不是先读再整行 REPLACE 写回：阅读页每翻几页就会结算一次，
     * 整行覆盖会把同时进行的其它字段写入（章节 / 位置）冲掉。
     * 没有该书的进度行时是空操作（进度行在开始阅读时就会创建）。
     */
    @Query("UPDATE progress SET readSeconds = readSeconds + :seconds WHERE sourceId = :sourceId AND itemId = :itemId")
    suspend fun addReadSeconds(sourceId: String, itemId: String, seconds: Long)

    @Query(
        """
        SELECT p.sourceId, p.itemId, p.chapterTitle, p.chapterUrl, p.chapterIndex, p.totalChapter,
               p.updatedAt, p.playPositionMs, p.durationMs,
               IFNULL(NULLIF(p.itemTitle, ''), b.title) AS title,
               IFNULL(NULLIF(p.itemCover, ''), b.cover) AS cover,
               IFNULL(NULLIF(p.itemAuthor, ''), b.author) AS author,
               IFNULL(NULLIF(p.itemType, ''), b.type) AS type, b.detailUrl
        FROM (
            SELECT sourceId, itemId, chapterTitle, chapterUrl, chapterIndex, totalChapter,
                   itemType, itemTitle, itemCover, itemAuthor, playPositionMs, durationMs,
                   MAX(updatedAt) AS updatedAt
            FROM progress
            GROUP BY sourceId, itemId
        ) p
        LEFT JOIN books b ON b.sourceId = p.sourceId AND b.itemId = p.itemId
        WHERE :type = ''
              -- 大小写必须归一：progress.itemType 由保存路径写成 "VIDEO"（SourceType.name），
              -- 而 books.type 与历史迁移里的数据是小写 "video"。直接等值比较会永远匹配不上，
              -- 导致按类型取「最近观看 / 最近阅读」恒为空（v1.3.4.0 修复）。
              OR UPPER(IFNULL(NULLIF(p.itemType, ''), b.type)) = UPPER(:type)
        ORDER BY p.updatedAt DESC
        """
    )
    suspend fun recentReadings(type: String = ""): List<RecentReadingRow>
}

/**
 * 最近阅读查询投影（progress join books）。
 *
 * book 相关字段（title/cover/author/type/detailUrl）可能为 null（进度存在但已从书架移除）。
 */
data class RecentReadingRow(
    val sourceId: String,
    val itemId: String,
    val chapterTitle: String,
    val chapterIndex: Int,
    val totalChapter: Int,
    val updatedAt: Long,
    val title: String?,
    val cover: String?,
    val author: String?,
    val type: String?,
    val detailUrl: String?,
    /** 最后阅读的章节地址（视频续播定位用） */
    val chapterUrl: String = "",
    /** 视频：上次播放位置（毫秒）——「继续观看」进度条用 */
    val playPositionMs: Long = 0,
    /** 视频：总时长（毫秒，0 = 未知）——「继续观看」进度条分母 */
    val durationMs: Long = 0,
)
