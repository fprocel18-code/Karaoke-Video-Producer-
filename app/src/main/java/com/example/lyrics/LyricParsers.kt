package com.example.lyrics

import com.example.model.IntroTimingMode
import com.example.model.KaraokeProject
import com.example.model.LyricLine
import com.example.model.LyricWord
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object LyricParsers {

    private val lrcLineRegex = Regex("""^\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?](.*)$""")
    private val wordTagRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>\s*([^<]+)""")
    private val srtTimeRegex = Regex("""(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})""")

    fun formatLrcTime(ms: Long): String {
        val clamped = max(0L, ms)
        val totalSeconds = clamped / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val centis = (clamped % 1000L) / 10L
        return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, centis)
    }

    fun formatSrtTime(ms: Long): String {
        val clamped = max(0L, ms)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatTtmlTime(ms: Long): String {
        val clamped = max(0L, ms)
        val hours = clamped / 3_600_000L
        val minutes = (clamped % 3_600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1_000L
        val millis = clamped % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    fun formatShortDisplay(ms: Long): String {
        val clamped = max(0L, ms)
        val totalSeconds = clamped / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val tenths = (clamped % 1000L) / 100L
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    fun formatClock(ms: Long): String {
        val clamped = max(0L, ms)
        val totalSeconds = clamped / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    private fun parseTimestampParts(minStr: String, secStr: String, fracStr: String?): Long {
        val min = minStr.toLongOrNull() ?: 0L
        val sec = secStr.toLongOrNull() ?: 0L
        val ms = when {
            fracStr.isNullOrEmpty() -> 0L
            fracStr.length == 1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            fracStr.length == 2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (min * 60_000L) + (sec * 1_000L) + ms
    }

    fun parseAuto(rawText: String): List<LyricLine> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return emptyList()

        return when {
            srtTimeRegex.containsMatchIn(trimmed) -> parseSrt(trimmed)
            trimmed.lines().any { lrcLineRegex.containsMatchIn(it.trim()) } -> parseLrc(trimmed)
            else -> parsePlainText(trimmed)
        }
    }

    fun parseLrc(rawText: String): List<LyricLine> {
        val parsed = mutableListOf<LyricLine>()
        for (rawLine in rawText.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = lrcLineRegex.matchEntire(line) ?: continue
            val startMs = parseTimestampParts(
                match.groupValues[1],
                match.groupValues[2],
                match.groupValues[3]
            )
            val body = match.groupValues[4].trim()
            val words = parseEnhancedWords(body)
            val cleanText = if (words.isNotEmpty()) {
                words.joinToString(" ") { it.text }
            } else {
                body
            }
            if (cleanText.isNotBlank()) {
                parsed.add(
                    LyricLine(
                        text = cleanText,
                        startMs = startMs,
                        endMs = startMs + 3500L,
                        words = words
                    )
                )
            }
        }
        val sorted = parsed.sortedBy { it.startMs }
        return inferLineEndTimes(sorted)
    }

    private fun parseEnhancedWords(body: String): List<LyricWord> {
        val matches = wordTagRegex.findAll(body).toList()
        if (matches.isEmpty()) return emptyList()
        val rawWords = matches.map { m ->
            val tMs = parseTimestampParts(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            val token = m.groupValues[4].trim()
            tMs to token
        }.filter { it.second.isNotEmpty() }

        return rawWords.mapIndexed { index, (startMs, token) ->
            val nextStart = rawWords.getOrNull(index + 1)?.first ?: (startMs + 450L)
            LyricWord(
                text = token,
                startMs = startMs,
                endMs = max(startMs + 120L, nextStart)
            )
        }
    }

    fun parseSrt(rawText: String): List<LyricLine> {
        val blocks = rawText.replace("\r\n", "\n").split(Regex("""\n{2,}"""))
        val lines = mutableListOf<LyricLine>()
        for (block in blocks) {
            val blockLines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (blockLines.size < 2) continue
            val timeIdx = blockLines.indexOfFirst { srtTimeRegex.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val match = srtTimeRegex.find(blockLines[timeIdx]) ?: continue
            val startMs = hmsToMs(
                match.groupValues[1].toLong(),
                match.groupValues[2].toLong(),
                match.groupValues[3].toLong(),
                match.groupValues[4].toLong()
            )
            val endMs = hmsToMs(
                match.groupValues[5].toLong(),
                match.groupValues[6].toLong(),
                match.groupValues[7].toLong(),
                match.groupValues[8].toLong()
            )
            val text = blockLines.drop(timeIdx + 1).joinToString(" ").trim()
            if (text.isNotEmpty()) {
                lines.add(
                    LyricLine(
                        text = text,
                        startMs = startMs,
                        endMs = max(startMs + 300L, endMs)
                    )
                )
            }
        }
        return lines.sortedBy { it.startMs }
    }

    private fun hmsToMs(h: Long, m: Long, s: Long, ms: Long): Long {
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }

    fun parsePlainText(rawText: String, defaultStepMs: Long = 4000L): List<LyricLine> {
        val nonEmpty = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return nonEmpty.mapIndexed { idx, text ->
            val start = idx * defaultStepMs
            LyricLine(
                text = text,
                startMs = start,
                endMs = start + defaultStepMs - 200L,
                words = tokenizeUnsyncedWords(text)
            )
        }
    }

    fun tokenizeUnsyncedWords(text: String): List<LyricWord> {
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return tokens.map { token ->
            LyricWord(text = token, startMs = 0L, endMs = 0L, isSynced = false)
        }
    }

    fun inferLineEndTimes(lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return emptyList()
        return lines.mapIndexed { idx, line ->
            val nextStart = lines.getOrNull(idx + 1)?.startMs
            val computedEnd = if (nextStart != null && nextStart > line.startMs) {
                min(line.endMs.takeIf { it > line.startMs } ?: nextStart, nextStart)
            } else {
                max(line.endMs, line.startMs + 3500L)
            }
            val updatedWords = if (line.words.isNotEmpty()) {
                line.words.mapIndexed { wIdx, w ->
                    if (!w.isSynced) w
                    else {
                        val nextW = line.words.getOrNull(wIdx + 1)?.takeIf { it.isSynced }?.startMs ?: computedEnd
                        w.copy(endMs = max(w.startMs + 80L, min(w.endMs, nextW)))
                    }
                }
            } else {
                emptyList()
            }
            line.copy(endMs = computedEnd, words = updatedWords)
        }
    }

    fun splitLineIntoWords(line: LyricLine, markSynced: Boolean = true): List<LyricWord> {
        val tokens = line.text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        if (!markSynced) {
            return tokens.map { LyricWord(text = it, startMs = 0L, endMs = 0L, isSynced = false) }
        }
        val duration = max(500L, line.endMs - line.startMs)
        val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1)
        var cursor = line.startMs
        return tokens.mapIndexed { index, token ->
            val share = if (index == tokens.lastIndex) {
                max(100L, line.endMs - cursor)
            } else {
                max(100L, (duration * token.length) / totalChars)
            }
            val word = LyricWord(
                text = token,
                startMs = cursor,
                endMs = cursor + share,
                isSynced = true
            )
            cursor += share
            word
        }
    }

    /**
     * Computes word-by-word fill progress [0f..1f] strictly driven by current playback clock [positionMs].
     */
    fun computeWordProgress(line: LyricLine, wordIndex: Int, positionMs: Long, globalOffsetMs: Long): Float {
        val adjustedPos = positionMs - globalOffsetMs
        val words = if (line.words.isNotEmpty()) line.words else splitLineIntoWords(line)
        val word = words.getOrNull(wordIndex) ?: return 0f
        if (!word.isSynced || word.endMs <= word.startMs) return 0f
        if (adjustedPos <= word.startMs) return 0f
        if (adjustedPos >= word.endMs) return 1f
        val span = max(1L, word.endMs - word.startMs)
        return ((adjustedPos - word.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun computeLineProgress(line: LyricLine, positionMs: Long, globalOffsetMs: Long): Float {
        val adjustedPos = positionMs - globalOffsetMs
        if (adjustedPos <= line.startMs) return 0f
        if (adjustedPos >= line.endMs) return 1f
        val span = max(1L, line.endMs - line.startMs)
        return ((adjustedPos - line.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long, globalOffsetMs: Long): Int {
        if (lines.isEmpty()) return -1
        val adjustedPos = positionMs - globalOffsetMs
        val direct = lines.indexOfLast { adjustedPos >= it.startMs && adjustedPos <= it.endMs }
        if (direct >= 0) return direct
        return lines.indexOfLast { adjustedPos >= it.startMs }
    }

    data class IntroWindow(
        val shouldShowCover: Boolean,
        val coverEndMs: Long,
        val firstLyricStartMs: Long?,
        val preRollSecondsLeft: Int
    )

    fun resolveIntroWindow(project: KaraokeProject, songPositionMs: Long): IntroWindow {
        val cfg = project.videoConfig
        val syncedStarts = project.lyrics.mapNotNull { line ->
            val hasSync = line.startMs > 0L || line.endMs > 0L || line.words.any { it.isSynced }
            if (hasSync) max(0L, line.startMs + project.globalLyricOffsetMs) else null
        }
        val firstLyricStartMs = syncedStarts.minOrNull()
        val trimBase = project.trimStartMs.coerceAtLeast(0L)

        val coverEndMs = if (!cfg.showCoverIntro) {
            trimBase
        } else {
            when (cfg.introTimingMode) {
                IntroTimingMode.BEFORE_FIRST_LYRIC -> {
                    if (firstLyricStartMs != null) {
                        max(trimBase, firstLyricStartMs - cfg.introLeadBeforeLyricsMs.coerceAtLeast(0L))
                    } else {
                        trimBase + cfg.coverDurationMs.coerceAtLeast(0L)
                    }
                }
                IntroTimingMode.FIXED_DURATION -> {
                    val raw = trimBase + cfg.coverDurationMs.coerceAtLeast(0L)
                    if (firstLyricStartMs != null) minOf(raw, firstLyricStartMs) else raw
                }
            }
        }

        val shouldShowCover = cfg.showCoverIntro &&
            songPositionMs < coverEndMs &&
            (firstLyricStartMs == null || songPositionMs < firstLyricStartMs)

        val preRollSecondsLeft = if (!shouldShowCover && firstLyricStartMs != null && songPositionMs < firstLyricStartMs) {
            (((firstLyricStartMs - songPositionMs) + 999L) / 1000L).toInt().coerceAtLeast(1)
        } else {
            0
        }

        return IntroWindow(
            shouldShowCover = shouldShowCover,
            coverEndMs = coverEndMs,
            firstLyricStartMs = firstLyricStartMs,
            preRollSecondsLeft = preRollSecondsLeft
        )
    }

    // ---- EXPORTERS ----

    fun exportLrc(title: String, artist: String, lines: List<LyricLine>, globalOffsetMs: Long): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.append("[ti:").append(title).append("]\n")
        if (artist.isNotBlank()) sb.append("[ar:").append(artist).append("]\n")
        sb.append("[by:Karaoke Studio Pro]\n")
        lines.sortedBy { it.startMs }.forEach { line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            sb.append("[").append(formatLrcTime(start)).append("]").append(line.text).append("\n")
        }
        return sb.toString()
    }

    fun exportEnhancedLrc(title: String, artist: String, lines: List<LyricLine>, globalOffsetMs: Long): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.append("[ti:").append(title).append("]\n")
        if (artist.isNotBlank()) sb.append("[ar:").append(artist).append("]\n")
        sb.append("[by:Karaoke Studio Pro]\n")
        lines.sortedBy { it.startMs }.forEach { line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            val words = if (line.words.isNotEmpty()) line.words else splitLineIntoWords(line)
            sb.append("[").append(formatLrcTime(start)).append("]")
            words.forEachIndexed { idx, w ->
                val wStart = max(0L, w.startMs + globalOffsetMs)
                if (idx > 0) sb.append(" ")
                sb.append("<").append(formatLrcTime(wStart)).append(">").append(w.text)
            }
            sb.append("\n")
        }
        return sb.toString()
    }

    fun exportSrt(lines: List<LyricLine>, globalOffsetMs: Long): String {
        val sb = StringBuilder()
        lines.sortedBy { it.startMs }.forEachIndexed { idx, line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            val end = max(start + 200L, line.endMs + globalOffsetMs)
            sb.append(idx + 1).append("\n")
            sb.append(formatSrtTime(start)).append(" --> ").append(formatSrtTime(end)).append("\n")
            sb.append(line.text).append("\n\n")
        }
        return sb.toString()
    }

    fun exportCsv(lines: List<LyricLine>, globalOffsetMs: Long): String {
        val sb = StringBuilder("index,start_ms,end_ms,start_lrc,text,words_json\n")
        lines.sortedBy { it.startMs }.forEachIndexed { idx, line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            val end = max(start + 200L, line.endMs + globalOffsetMs)
            val escapedText = "\"" + line.text.replace("\"", "\"\"") + "\""
            val wordsArr = JSONArray().apply {
                val words = if (line.words.isNotEmpty()) line.words else splitLineIntoWords(line)
                words.forEach { w ->
                    put(JSONObject().apply {
                        put("t", w.text)
                        put("s", max(0L, w.startMs + globalOffsetMs))
                        put("e", max(0L, w.endMs + globalOffsetMs))
                    })
                }
            }.toString().replace("\"", "\"\"")
            sb.append(idx + 1).append(",")
                .append(start).append(",")
                .append(end).append(",")
                .append(formatLrcTime(start)).append(",")
                .append(escapedText).append(",")
                .append("\"").append(wordsArr).append("\"\n")
        }
        return sb.toString()
    }

    fun exportTtml(title: String, lines: List<LyricLine>, globalOffsetMs: Long): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append("\n")
        sb.append("""<tt xmlns="http://www.w3.org/ns/ttml" xml:lang="es">""").append("\n")
        sb.append("  <head><metadata><ttm:title xmlns:ttm=\"http://www.w3.org/ns/ttml#metadata\">")
            .append(escapeXml(title)).append("</ttm:title></metadata></head>\n")
        sb.append("  <body>\n    <div>\n")
        lines.sortedBy { it.startMs }.forEach { line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            val end = max(start + 200L, line.endMs + globalOffsetMs)
            sb.append("      <p begin=\"").append(formatTtmlTime(start))
                .append("\" end=\"").append(formatTtmlTime(end)).append("\">")
            val words = if (line.words.isNotEmpty()) line.words else splitLineIntoWords(line)
            if (words.isNotEmpty()) {
                words.forEachIndexed { idx, w ->
                    val ws = max(0L, w.startMs + globalOffsetMs)
                    val we = max(ws + 80L, w.endMs + globalOffsetMs)
                    if (idx > 0) sb.append(" ")
                    sb.append("<span begin=\"").append(formatTtmlTime(ws))
                        .append("\" end=\"").append(formatTtmlTime(we)).append("\">")
                        .append(escapeXml(w.text)).append("</span>")
                }
            } else {
                sb.append(escapeXml(line.text))
            }
            sb.append("</p>\n")
        }
        sb.append("    </div>\n  </body>\n</tt>\n")
        return sb.toString()
    }

    fun exportSmuleCompatible(title: String, artist: String, lines: List<LyricLine>, globalOffsetMs: Long): String {
        val root = JSONObject()
        root.put("format", "karaoke_studio_smule_compatible_v1")
        root.put("title", title)
        root.put("artist", artist)
        val segments = JSONArray()
        lines.sortedBy { it.startMs }.forEach { line ->
            val start = max(0L, line.startMs + globalOffsetMs)
            val end = max(start + 200L, line.endMs + globalOffsetMs)
            val words = if (line.words.isNotEmpty()) line.words else splitLineIntoWords(line)
            val syllables = JSONArray()
            words.forEach { w ->
                val ws = max(0L, w.startMs + globalOffsetMs)
                val we = max(ws + 80L, w.endMs + globalOffsetMs)
                syllables.put(JSONObject().apply {
                    put("text", w.text + " ")
                    put("startTime", ws / 1000.0)
                    put("endTime", we / 1000.0)
                })
            }
            segments.put(JSONObject().apply {
                put("part", 1)
                put("startTime", start / 1000.0)
                put("endTime", end / 1000.0)
                put("line", line.text)
                put("syllables", syllables)
            })
        }
        root.put("lyrics", segments)
        return root.toString(2)
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
