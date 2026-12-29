package com.example.data.local

import com.example.model.ExportRecord
import com.example.model.KaraokeProject
import com.example.model.RecordingTake
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class KaraokeRepository(
    private val projectDao: ProjectDao,
    private val recordingDao: RecordingDao,
    private val exportDao: ExportDao,
    val fileStorage: ProjectFileStorage
) {

    val allProjects: Flow<List<KaraokeProject>> = projectDao.observeAllProjects()
        .map { list -> list.map { it.toDomain() } }

    val allRecordings: Flow<List<RecordingTake>> = recordingDao.observeAllRecordings()
        .map { list -> list.map { it.toDomain() } }

    val allExports: Flow<List<ExportRecord>> = exportDao.observeAllExports()
        .map { list -> list.map { it.toDomain() } }

    fun observeProjectRecordings(projectId: String): Flow<List<RecordingTake>> =
        recordingDao.observeProjectRecordings(projectId).map { list -> list.map { it.toDomain() } }

    suspend fun getProject(id: String): KaraokeProject? =
        projectDao.getProjectById(id)?.toDomain()

    suspend fun saveProject(project: KaraokeProject) {
        projectDao.upsertProject(project.copy(updatedAt = System.currentTimeMillis()).toEntity())
    }

    suspend fun createProject(name: String, artist: String = ""): KaraokeProject {
        val project = KaraokeProject(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "Proyecto Karaoke" },
            artist = artist
        )
        projectDao.upsertProject(project.toEntity())
        return project
    }

    suspend fun duplicateProject(source: KaraokeProject): KaraokeProject {
        val newId = UUID.randomUUID().toString()
        val copy = source.copy(
            id = newId,
            name = "${source.name} (Copia)",
            activeRecordingId = null,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        projectDao.upsertProject(copy.toEntity())
        return copy
    }

    suspend fun deleteProject(projectId: String) {
        recordingDao.deleteRecordingsForProject(projectId)
        projectDao.deleteProjectById(projectId)
        fileStorage.deleteProjectFiles(projectId)
    }

    suspend fun saveRecording(take: RecordingTake) {
        recordingDao.upsertRecording(take.toEntity())
    }

    suspend fun deleteRecording(take: RecordingTake) {
        runCatching { File(take.filePath).delete() }
        recordingDao.deleteRecordingById(take.id)
    }

    suspend fun recordExport(record: ExportRecord) {
        exportDao.insertExport(record.toEntity())
    }

    suspend fun deleteExport(record: ExportRecord) {
        runCatching { File(record.filePath).delete() }
        exportDao.deleteExportById(record.id)
    }
}
