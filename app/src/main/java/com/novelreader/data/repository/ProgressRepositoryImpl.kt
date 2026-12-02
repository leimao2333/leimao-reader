package com.novelreader.data.repository

import com.novelreader.data.database.ProgressDao
import com.novelreader.data.model.ProgressEntity
import com.novelreader.domain.model.MediaItem
import com.novelreader.domain.model.RecentReading
import com.novelreader.domain.model.SourceType
import com.novelreader.domain.repository.ProgressRepository
import com.novelreader.domain.repository.ReadingProgress
import com.novelreader.domain.repository.TagBehaviorRecorder
import com.novelreader.domain.repository.TagSignal

/**
 * 阅读/播放进度仓库实现（Room 持久化）。
 *
 * v1.8.1.3：进度落盘成功后把「真的在读」回流到标签层（[TagBehaviorRecorder]）。
 * 阅读页会周期性保存进度，节流交给接收端做（同一部作品半小时只记一次）。
 */
class ProgressRepositoryImpl(
    private val progressDao: ProgressDao,
    private val behaviorRecorder: TagBehaviorRecorder? = null,
) : ProgressRepository {

    override suspend fun saveProgress(
        sourceId: String,
        itemId: String,
        chapterUrl: String,
        chapterTitle: String,
        chapterIndex: Int,
        textPosition: Int,
        playPositionMs: Long,
        durationMs: Long,
        itemType: String,
        itemTitle: String,
        itemCover: String?,
        itemAuthor: String?,
        pageIndex: Int,
        totalChapter: Int,
    ) {
        // v1.9.7.9：先按「已有行 → 只更新位置字段」写。
        // 为什么不再整行 REPLACE：那张表多了 `readSeconds`（本书累计阅读时长），
        // 整行覆盖会把它清零，而「读时长」与「存进度」是两条独立的写路径，
        // 靠先读后写保不住（读和写之间夹一次累加就丢）。UPDATE 不碰该列，天然安全。
        val updated = progressDao.updatePosition(
            sourceId = sourceId,
            itemId = itemId,
            // 统一存小写：与 books.type、历史迁移里的数据保持一致。
            // 调用方传的是 SourceType.name（大写），此前直接落库导致
            // 「按类型查最近阅读」因大小写不匹配而恒为空。
            itemType = itemType.lowercase(),
            itemTitle = itemTitle,
            itemCover = itemCover,
            itemAuthor = itemAuthor,
            chapterUrl = chapterUrl,
            chapterTitle = chapterTitle,
            chapterIndex = chapterIndex,
            totalChapter = totalChapter,
            textPosition = textPosition,
            pageIndex = pageIndex,
            playPositionMs = playPositionMs,
            durationMs = durationMs,
        )
        if (updated == 0) {
            runCatching {
                progressDao.insert(
                    ProgressEntity(
                        sourceId = sourceId,
                        itemId = itemId,
                        itemType = itemType.lowercase(),
                        itemTitle = itemTitle,
                        itemCover = itemCover,
                        itemAuthor = itemAuthor,
                        chapterUrl = chapterUrl,
                        chapterTitle = chapterTitle,
                        chapterIndex = chapterIndex,
                        totalChapter = totalChapter,
                        textPosition = textPosition,
                        pageIndex = pageIndex,
                        playPositionMs = playPositionMs,
                        durationMs = durationMs,
                    )
                )
            }.onFailure {
                // 并发插入撞唯一索引：对方已经建好行，退回去更新一次即可
                progressDao.updatePosition(
                    sourceId, itemId, itemType.lowercase(), itemTitle, itemCover, itemAuthor,
                    chapterUrl, chapterTitle, chapterIndex, totalChapter,
                    textPosition, pageIndex, playPositionMs, durationMs,
                )
            }
        }
        // 中信号：真的读到了这一章，说明这部作品有吸引力
        runCatching {
            val parsedType = runCatching { SourceType.valueOf(itemType.uppercase()) }
                .getOrDefault(SourceType.NOVEL)
            behaviorRecorder?.onBehavior(
                MediaItem(
                    id = itemId,
                    title = itemTitle,
                    cover = itemCover,
                    author = itemAuthor,
                    type = parsedType,
                    sourceId = sourceId,
                ),
                TagSignal.READ,
            )
        }
    }

    override suspend fun getProgress(sourceId: String, itemId: String): ReadingProgress? {
        val entity = progressDao.get(sourceId, itemId) ?: return null
        return ReadingProgress(
            chapterUrl = entity.chapterUrl,
            chapterTitle = entity.chapterTitle,
            chapterIndex = entity.chapterIndex,
            textPosition = entity.textPosition,
            playPositionMs = entity.playPositionMs,
            durationMs = entity.durationMs,
            pageIndex = entity.pageIndex,
            updatedAt = entity.updatedAt,
            totalChapter = entity.totalChapter,
            readSeconds = entity.readSeconds,
        )
    }

    /**
     * 累加本书阅读时长（秒，v1.9.7.9）。
     *
     * 阅读页在「离开页面 / 切后台」时结算一次停留时长；这里用原子 UPDATE 累加，
     * 不走读改写，避免和同时保存的章节位置互相覆盖。
     */
    override suspend fun addReadingSeconds(sourceId: String, itemId: String, seconds: Long) {
        if (seconds <= 0) return
        progressDao.addReadSeconds(sourceId, itemId, seconds)
    }

    override suspend fun removeProgress(sourceId: String, itemId: String) {
        progressDao.delete(sourceId, itemId)
    }

    override suspend fun clearAllProgress() {
        progressDao.clearAll()
    }

    override suspend fun clearProgressByType(type: String) {
        progressDao.clearByType(type)
    }

    override suspend fun recentReadings(type: SourceType?): List<RecentReading> {
        val typeKey = when (type) {
            SourceType.NOVEL -> "novel"
            SourceType.COMIC -> "comic"
            SourceType.VIDEO -> "video"
            null -> ""
        }
        return progressDao.recentReadings(typeKey).map { row ->
            RecentReading(
                sourceId = row.sourceId,
                itemId = row.itemId,
                title = row.title ?: row.chapterTitle,
                cover = row.cover,
                author = row.author,
                type = SourceType.fromString(row.type ?: "") ?: SourceType.NOVEL,
                detailUrl = row.detailUrl ?: row.itemId,
                chapterTitle = row.chapterTitle,
                chapterUrl = row.chapterUrl,
                chapterIndex = row.chapterIndex,
                totalChapter = row.totalChapter,
                playPositionMs = row.playPositionMs,
                durationMs = row.durationMs,
                updatedAt = row.updatedAt,
            )
        }
    }
}
