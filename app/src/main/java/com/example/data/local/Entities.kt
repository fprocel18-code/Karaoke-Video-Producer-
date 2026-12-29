package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.ExportRecord
import com.example.model.KaraokeProject
import com.example.model.RecordingTake

@Entity(tableName = "projects")
data class KaraokeProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val audioPath: String?,
    val audioDisplayName: String?,
    val durationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val globalLyricOffsetMs: Long,
    val youtubeUrl: String?,
    val coverArtworkPath: String?,
    val activeRecordingId: String?,
    val lyricsJson: String,
    val vocalEffectsJson: String,
    val mixerJson: String,
    val playerStyleJson: String,
    val videoConfigJson: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val name: String,
    val filePath: String,
    val durationMs: Long,
    val songOffsetMs: Long,
    val createdAt: Long
)

@Entity(tableName = "exports")
data class ExportEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val projectTitle: String,
    val formatLabel: String,
    val mimeType: String,
    val filePath: String,
    val sizeBytes: Long,
    val createdAt: Long
)

fun KaraokeProjectEntity.toDomain(): KaraokeProject = KaraokeProject(
    id = id,
    name = name,
    artist = artist,
    album = album,
    audioPath = audioPath,
    audioDisplayName = audioDisplayName,
    durationMs = durationMs,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    globalLyricOffsetMs = globalLyricOffsetMs,
    youtubeUrl = youtubeUrl,
    coverArtworkPath = coverArtworkPath,
    activeRecordingId = activeRecordingId,
    lyrics = ProjectJsonSerializer.jsonToLyrics(lyricsJson),
    vocalEffects = ProjectJsonSerializer.jsonToVocalEffects(vocalEffectsJson),
    mixer = ProjectJsonSerializer.jsonToMixer(mixerJson),
    playerStyle = ProjectJsonSerializer.jsonToPlayerStyle(playerStyleJson),
    videoConfig = ProjectJsonSerializer.jsonToVideoConfig(videoConfigJson),
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun KaraokeProject.toEntity(): KaraokeProjectEntity = KaraokeProjectEntity(
    id = id,
    name = name,
    artist = artist,
    album = album,
    audioPath = audioPath,
    audioDisplayName = audioDisplayName,
    durationMs = durationMs,
    trimStartMs = trimStartMs,
    trimEndMs = trimEndMs,
    globalLyricOffsetMs = globalLyricOffsetMs,
    youtubeUrl = youtubeUrl,
    coverArtworkPath = coverArtworkPath,
    activeRecordingId = activeRecordingId,
    lyricsJson = ProjectJsonSerializer.lyricsToJson(lyrics),
    vocalEffectsJson = ProjectJsonSerializer.vocalEffectsToJson(vocalEffects),
    mixerJson = ProjectJsonSerializer.mixerToJson(mixer),
    playerStyleJson = ProjectJsonSerializer.playerStyleToJson(playerStyle),
    videoConfigJson = ProjectJsonSerializer.videoConfigToJson(videoConfig),
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun RecordingEntity.toDomain(): RecordingTake = RecordingTake(
    id = id,
    projectId = projectId,
    name = name,
    filePath = filePath,
    durationMs = durationMs,
    songOffsetMs = songOffsetMs,
    createdAt = createdAt
)

fun RecordingTake.toEntity(): RecordingEntity = RecordingEntity(
    id = id,
    projectId = projectId,
    name = name,
    filePath = filePath,
    durationMs = durationMs,
    songOffsetMs = songOffsetMs,
    createdAt = createdAt
)

fun ExportEntity.toDomain(): ExportRecord = ExportRecord(
    id = id,
    projectId = projectId,
    projectTitle = projectTitle,
    formatLabel = formatLabel,
    mimeType = mimeType,
    filePath = filePath,
    sizeBytes = sizeBytes,
    createdAt = createdAt
)

fun ExportRecord.toEntity(): ExportEntity = ExportEntity(
    id = id,
    projectId = projectId,
    projectTitle = projectTitle,
    formatLabel = formatLabel,
    mimeType = mimeType,
    filePath = filePath,
    sizeBytes = sizeBytes,
    createdAt = createdAt
)
