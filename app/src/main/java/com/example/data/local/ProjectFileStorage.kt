package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class ProjectFileStorage(private val context: Context) {

    val projectsDirRoot: File
        get() = projectsRoot

    private val projectsRoot: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    val exportsRoot: File
        get() = File(context.filesDir, "exports").apply { mkdirs() }

    val cachePcmRoot: File
        get() = File(context.filesDir, "pcm_cache").apply { mkdirs() }

    private val legacyCachePcmRoot: File
        get() = File(context.cacheDir, "pcm_cache")

    fun projectDir(projectId: String): File {
        return File(projectsRoot, projectId).apply { mkdirs() }
    }

    fun recordingsDir(projectId: String): File {
        return File(projectDir(projectId), "recordings").apply { mkdirs() }
    }

    suspend fun copyUriToProjectFile(
        uri: Uri,
        projectId: String,
        subNamePrefix: String,
        fallbackExtension: String
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "$subNamePrefix.$fallbackExtension"
        val ext = displayName.substringAfterLast('.', fallbackExtension)
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .ifBlank { fallbackExtension }
        val targetFile = File(projectDir(projectId), "${subNamePrefix}_${System.currentTimeMillis()}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(targetFile).use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        } ?: throw IllegalStateException("No se pudo abrir el archivo seleccionado")
        if (targetFile.length() <= 0L) {
            targetFile.delete()
            throw IllegalStateException("El archivo seleccionado está vacío")
        }
        targetFile to displayName
    }

    suspend fun readTextFromUri(uri: Uri, maxBytes: Int = 2 * 1024 * 1024): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(8192)
            val baos = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("El archivo de texto excede el tamaño máximo permitido (2 MB)")
                }
                baos.write(buf, 0, read)
            }
            baos.toString("UTF-8")
        } ?: throw IllegalStateException("No se pudo leer el archivo de texto")
    }

    suspend fun writeTextToUri(uri: Uri, content: String) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
            ?: throw IllegalStateException("No se pudo guardar en la ubicación seleccionada")
    }

    suspend fun copyFileToUri(source: File, destinationUri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(destinationUri)?.use { out ->
            source.inputStream().use { input ->
                input.copyTo(out, bufferSize = 32 * 1024)
            }
        } ?: throw IllegalStateException("No se pudo escribir el archivo exportado")
    }

    fun createRecordingFile(projectId: String): File {
        val id = UUID.randomUUID().toString().take(8)
        return File(recordingsDir(projectId), "take_${System.currentTimeMillis()}_$id.wav")
    }

    fun createExportFile(baseName: String, extension: String): File {
        val safeName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(48).ifBlank { "karaoke" }
        return File(exportsRoot, "${safeName}_${System.currentTimeMillis()}.$extension")
    }

    fun pcmCacheFileFor(sourcePath: String): File {
        val hash = sourcePath.hashCode().toUInt().toString(16)
        val fileName = "pcm_$hash.raw"
        val persistent = File(cachePcmRoot, fileName)
        if (!persistent.exists()) {
            val legacy = File(legacyCachePcmRoot, fileName)
            if (legacy.exists() && legacy.length() >= 4096L) {
                runCatching {
                    if (!legacy.renameTo(persistent)) {
                        legacy.copyTo(persistent, overwrite = true)
                        legacy.delete()
                    }
                }
            }
        }
        return persistent
    }

    fun deleteProjectFiles(projectId: String) {
        projectDir(projectId).deleteRecursively()
    }

    fun totalStorageBytes(): Long {
        fun dirSize(f: File): Long = if (!f.exists()) 0L else if (f.isFile) f.length() else f.listFiles()?.sumOf(::dirSize) ?: 0L
        return dirSize(projectsRoot) + dirSize(exportsRoot) + dirSize(cachePcmRoot)
    }

    fun clearPcmCache(excludePaths: Set<String> = emptySet()) {
        cachePcmRoot.listFiles()?.forEach { file ->
            if (file.absolutePath !in excludePaths) {
                file.delete()
            }
        }
        if (legacyCachePcmRoot.exists()) {
            legacyCachePcmRoot.listFiles()?.forEach { it.delete() }
        }
    }

    fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }
}
