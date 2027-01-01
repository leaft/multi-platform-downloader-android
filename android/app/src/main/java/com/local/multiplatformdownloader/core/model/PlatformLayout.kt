package com.local.multiplatformdownloader.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val publicationFormat = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)
    .withZone(ZoneId.of("Asia/Shanghai"))
private val invalidFileCharacters = Regex("""[\p{Cc}/\\:*?"<>|]""")

/** Called once per link, after splitting a multi-part video into independent workers. */
internal fun List<TaskSpec>.withPlatformLayout(
    enabled: Boolean,
    fallbackAuthor: String = "",
    fallbackPublishedAt: Long = 0L,
): List<TaskSpec> {
    if (!enabled || isEmpty() || first().result.kind == MediaKind.DOCUMENT) return this
    val result = first().result
    val author = result.author.ifBlank { fallbackAuthor }.ifBlank { result.authorAccountId }
        .replace(invalidFileCharacters, "_").trim().trim('.').trim()
        .take(60).trimEnd { it.isHighSurrogate() }.ifBlank { "未知作者" }
    val publishedAt = result.publishedAt.takeIf { it > 0 } ?: fallbackPublishedAt
    val timestamp = if (publishedAt > 0) {
        publicationFormat.format(Instant.ofEpochMilli(publishedAt))
    } else {
        "00000000-0000"
    }
    return mapIndexed { index, spec ->
        spec.copy(
            taskFolder = result.platform.displayName,
            platformLayout = PlatformLayout("$author-$timestamp", index + 1, size),
        )
    }
}

/** Each part owns a separate arithmetic progression, even when multiple workers save tracks. */
data class PlatformLayout(val prefix: String, val first: Int, val step: Int) {
    fun fileName(original: String, outputIndex: Int): String {
        val sequence = (first + outputIndex * step).toString().padStart(2, '0')
        val extension = original.substringAfterLast('.', "")
        return "$prefix-$sequence" + if (extension.isEmpty()) "" else ".$extension"
    }
}
