package com.local.multiplatformdownloader.core.storage

import com.local.multiplatformdownloader.core.download.mediaMimeType
import com.local.multiplatformdownloader.core.model.StorageMode
import com.local.multiplatformdownloader.core.model.TaskOutput
import com.local.multiplatformdownloader.core.model.TaskSpec
import com.local.multiplatformdownloader.core.network.values

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.local.multiplatformdownloader.core.compat.ProductIdentity
import java.io.File

object PublicStorage {
    // Parts of one post may start at the same time and share a single SAF directory.
    @Synchronized
    fun ensureDestination(context: Context, spec: TaskSpec) {
        val mode = effectiveMode(spec)
        if (mode == StorageMode.SAF) {
            val root = DocumentFile.fromTreeUri(context, Uri.parse(effectiveRoot(spec)))
                ?.takeIf { it.exists() && it.canWrite() }
                ?: error("自定义保存目录授权已经失效")
            root.findRelativeDirectory(spec.taskFolder, create = true)
                ?: error("无法创建任务目录 ${spec.taskFolder}")
        } else if (StorageInspector.hasAllFilesAccess()) {
            val directory = StorageInspector.newDefaultTaskDirectory(spec.taskFolder)
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                error("无法创建默认下载目录")
            }
        }
    }

    fun publish(
        context: Context,
        source: File,
        spec: TaskSpec,
        displayName: String,
        relativeDirectory: String = "",
    ): TaskOutput {
        val safeDirectory = validatedRelativeDirectory(relativeDirectory)
        fun output(uri: Uri): TaskOutput {
            // A storage provider may suffix a duplicate during a transactional re-download.
            val actualName = if (spec.platformLayout == null) displayName else runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: displayName
            val path = listOf(safeDirectory, actualName).filter(String::isNotBlank).joinToString("/")
            return TaskOutput(uri.toString(), actualName, mediaMimeType(displayName), source.length(), path)
        }
        if (effectiveMode(spec) == StorageMode.SAF) {
            val uri = publishToTree(
                context,
                Uri.parse(effectiveRoot(spec)),
                source,
                spec.taskFolder,
                displayName,
                safeDirectory,
                replaceExisting = spec.platformLayout == null,
            )
            return output(uri)
        }
        val mime = mediaMimeType(displayName)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(
                MediaStore.Downloads.RELATIVE_PATH,
                "${Environment.DIRECTORY_DOWNLOADS}/${ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY}/${spec.taskFolder}" +
                    safeDirectory.takeIf(String::isNotBlank)?.let { "/$it" }.orEmpty(),
            )
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法在公共下载目录创建 $displayName")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("无法写入 $displayName")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return output(uri)
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    private fun publishToTree(
        context: Context,
        treeUri: Uri,
        source: File,
        relativeFolder: String,
        displayName: String,
        relativeDirectory: String,
        replaceExisting: Boolean,
    ): Uri {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("自定义保存目录授权已经失效")
        val taskFolder = root.findRelativeDirectory(relativeFolder, create = true)
            ?: error("无法创建任务目录 $relativeFolder")
        val destination = relativeDirectory.split('/').filter(String::isNotBlank).fold(taskFolder) { parent, name ->
            parent.findFile(name)?.takeIf(DocumentFile::isDirectory)
                ?: parent.createDirectory(name)
                ?: error("无法创建子目录 $relativeDirectory")
        }
        if (replaceExisting) destination.findFile(displayName)?.delete()
        val mime = mediaMimeType(displayName)
        val target = destination.createFile(mime, displayName)
            ?: error("无法在自定义目录创建 $displayName")
        context.contentResolver.openOutputStream(target.uri, "w")?.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        } ?: error("无法写入 $displayName")
        return target.uri
    }

    private fun effectiveMode(spec: TaskSpec): StorageMode =
        if (spec.storageMode != StorageMode.LEGACY) spec.storageMode
        else if (effectiveRoot(spec).isNotBlank()) StorageMode.SAF else StorageMode.DEFAULT

    private fun effectiveRoot(spec: TaskSpec): String = spec.storageRoot

    private fun validatedRelativeDirectory(value: String): String {
        val normalized = value.trim().trim('/').replace('\\', '/')
        if (normalized.isBlank()) return ""
        require(normalized.split('/').all { segment ->
            segment.isNotBlank() && segment != "." && segment != ".." && '\u0000' !in segment
        }) { "保存子目录不合法" }
        return normalized
    }
}

internal fun DocumentFile.findRelativeDirectory(path: String, create: Boolean): DocumentFile? {
    val segments = path.trim('/').split('/').filter(String::isNotBlank)
    if (segments.isEmpty() || segments.any { it == "." || it == ".." }) return null
    return segments.fold(this as DocumentFile?) { parent, name ->
        parent?.findFile(name)?.takeIf(DocumentFile::isDirectory)
            ?: if (create) parent?.createDirectory(name) else null
    }
}
