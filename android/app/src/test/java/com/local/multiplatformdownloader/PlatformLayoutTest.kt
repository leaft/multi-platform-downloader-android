package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.model.DownloadMode
import com.local.multiplatformdownloader.core.model.MediaKind
import com.local.multiplatformdownloader.core.model.ParseResult
import com.local.multiplatformdownloader.core.model.SourcePlatform
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskOutput
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.model.withPlatformLayout
import com.local.multiplatformdownloader.core.settings.AppSettings
import com.local.multiplatformdownloader.feature.tasks.selectPreviewOutput
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlatformLayoutTest {
    private val published = Instant.parse("2026-12-18T16:07:53Z").toEpochMilli()
    private val post = ParseResult(
        ok = true, platform = SourcePlatform.DOUYIN, author = "小林",
        publishedAt = published, kind = MediaKind.IMAGE,
    )
    private val task = TaskSpec(
        taskId = "id", createdAt = published + 86_400_000, result = post, variantIndex = 0,
        mode = DownloadMode.MP4_ONLY, taskFolder = "独立作品/抖音/old",
    )

    @Test
    fun disabledByDefaultAndOldTasksRemainUnchanged() {
        assertFalse(AppSettings().groupByPlatform)
        assertEquals(task, listOf(task).withPlatformLayout(false).single())
        val old = TaskSpec.fromJson(task.toJson())
        assertNull(old.platformLayout)
        assertEquals("独立作品/抖音/old", old.taskFolder)
    }

    @Test
    fun galleryUsesPublishedTimeInShanghaiAndRestartsAtOnePerLink() {
        val saved = listOf(task).withPlatformLayout(true).single()
        val restored = TaskSpec.fromJson(saved.toJson())
        assertEquals("抖音", restored.taskFolder)
        val layout = requireNotNull(restored.platformLayout)
        assertEquals("小林-20261219-0007-01.webp", layout.fileName("image_1.webp", 0))
        assertEquals("小林-20261219-0007-02.jpg", layout.fileName("image_2.jpg", 1))
        assertEquals("小林-20261219-0007-03.mp4", layout.fileName("live_1_motion.mp4", 2))
        val other = listOf(task.copy(taskId = "next")).withPlatformLayout(true).single()
        assertEquals(1, other.platformLayout?.first)
    }

    @Test
    fun customRootAndCreatorMetadataSurviveFlattening() {
        val batch = task.copy(
            storageMode = StorageMode.SAF, storageRoot = "content://tree", authorKey = "author",
            taskFolder = "作者/小红书/昵称/post", creatorChild = true,
            result = post.copy(platform = SourcePlatform.XIAOHONGSHU, author = "", publishedAt = 0),
        )
        val saved = listOf(batch).withPlatformLayout(true, "甲/乙:丙", published).single()
        assertEquals("小红书", saved.taskFolder)
        assertEquals(batch.storageRoot, saved.storageRoot)
        assertEquals(batch.authorKey, saved.authorKey)
        assertEquals("甲_乙_丙-20261219-0007-01.jpg", saved.platformLayout?.fileName("image_1.jpg", 0))
    }

    @Test
    fun splitPartsAndExtraTracksDoNotReuseNumbers() {
        val part = task.copy(result = post.copy(kind = MediaKind.VIDEO, platform = SourcePlatform.BILIBILI))
        val parts = listOf(part, part.copy(taskId = "second")).withPlatformLayout(true)
        assertEquals(listOf("B站", "B站"), parts.map { it.taskFolder })
        val names = parts.flatMap { spec -> (0..2).map { requireNotNull(spec.platformLayout).fileName("video.mp4", it) } }
        assertEquals((1..6).map { "小林-20261219-0007-0$it.mp4" }, names.sorted())
    }

    @Test
    fun documentsKeepTheirRelativeLinksAndMissingPublicationIsNotDownloadTime() {
        val document = task.copy(result = post.copy(kind = MediaKind.DOCUMENT))
        assertEquals(document, listOf(document).withPlatformLayout(true).single())
        val unknown = task.copy(result = post.copy(author = "", publishedAt = 0))
        val saved = listOf(unknown).withPlatformLayout(true).single()
        assertEquals("未知作者-00000000-0000-01.png", saved.platformLayout?.fileName("image_1.png", 0))
    }

    @Test
    fun previewStillIdentifiesMergedVideoAfterRenaming() {
        val silent = TaskOutput("track", "小林-20261219-0007-01.mp4", "video/mp4", sourceName = "video_1_video.mp4")
        val full = TaskOutput("full", "小林-20261219-0007-03.mp4", "video/mp4", sourceName = "video_1.mp4")
        val outputs = listOf(silent, full).map { requireNotNull(TaskOutput.fromJson(it.toJson())) }
        assertEquals(full, selectPreviewOutput(outputs)?.output)
    }
}
