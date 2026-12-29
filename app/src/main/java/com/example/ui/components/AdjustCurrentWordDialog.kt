package com.example.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.lyrics.LyricParsers
import com.example.model.LyricWord
import com.example.sync.WordCursor
import com.example.ui.theme.*
import kotlin.math.max

@Composable
fun AdjustCurrentWordDialog(
    word: LyricWord,
    cursor: WordCursor,
    stepMs: Long,
    wordsBefore: Int,
    wordsAfter: Int,
    onStepChange: (Long) -> Unit,
    onPreviewWindowChange: (before: Int, after: Int) -> Unit,
    onApplyTiming: (startMs: Long, endMs: Long) -> Unit,
    onPlayContext: (loop: Boolean) -> Unit,
    onStopPreview: () -> Unit,
    onPrevWord: () -> Unit,
    onNextWord: () -> Unit,
    onDismiss: () -> Unit
) {
    var startInput by remember(cursor, word.startMs) { mutableStateOf(word.startMs.toString()) }
    var endInput by remember(cursor, word.endMs) {
        val defaultEnd = if (word.endMs > word.startMs) word.endMs else word.startMs + 380L
        mutableStateOf(defaultEnd.toString())
    }
    var loopWordActive by remember { mutableStateOf(false) }

    val parsedStart = startInput.toLongOrNull() ?: word.startMs
    val parsedEnd = max(parsedStart + 60L, endInput.toLongOrNull() ?: (parsedStart + 380L))

    AlertDialog(
        onDismissRequest = {
            onStopPreview()
            onDismiss()
        },
        containerColor = StudioSurface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Adjust Current Word", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                Text(
                    text = "Línea #${cursor.lineIndex + 1} • Palabra #${cursor.wordIndex + 1}: \"${word.text}\"",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Start / End milliseconds editor
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startInput,
                        onValueChange = { startInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Inicio (ms)") },
                        supportingText = { Text(LyricParsers.formatLrcTime(parsedStart)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adjust_word_start_input")
                    )
                    OutlinedTextField(
                        value = endInput,
                        onValueChange = { endInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Fin (ms)") },
                        supportingText = { Text(LyricParsers.formatLrcTime(parsedEnd)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adjust_word_end_input")
                    )
                }

                // Step configuration
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Paso de ajuste fino", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(10L, 25L, 50L, 100L).forEach { s ->
                            FilterChip(
                                selected = stepMs == s,
                                onClick = { onStepChange(s) },
                                label = { Text("${s}ms") },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }

                // Nudge Start / End / Whole Word
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StudioOutline, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Inicio", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val ns = max(0L, parsedStart - stepMs)
                                        startInput = ns.toString()
                                        onApplyTiming(ns, max(ns + 60L, parsedEnd))
                                    },
                                    modifier = Modifier.testTag("adjust_start_minus_btn")
                                ) { Text("-${stepMs}ms") }
                                OutlinedButton(
                                    onClick = {
                                        val ns = parsedStart + stepMs
                                        startInput = ns.toString()
                                        onApplyTiming(ns, max(ns + 60L, parsedEnd))
                                    },
                                    modifier = Modifier.testTag("adjust_start_plus_btn")
                                ) { Text("+${stepMs}ms") }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Fin", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val ne = max(parsedStart + 60L, parsedEnd - stepMs)
                                        endInput = ne.toString()
                                        onApplyTiming(parsedStart, ne)
                                    },
                                    modifier = Modifier.testTag("adjust_end_minus_btn")
                                ) { Text("-${stepMs}ms") }
                                OutlinedButton(
                                    onClick = {
                                        val ne = parsedEnd + stepMs
                                        endInput = ne.toString()
                                        onApplyTiming(parsedStart, ne)
                                    },
                                    modifier = Modifier.testTag("adjust_end_plus_btn")
                                ) { Text("+${stepMs}ms") }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Mover bloque", style = MaterialTheme.typography.labelLarge, color = StudioAmber)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        val dur = max(60L, parsedEnd - parsedStart)
                                        val ns = max(0L, parsedStart - stepMs)
                                        val ne = ns + dur
                                        startInput = ns.toString()
                                        endInput = ne.toString()
                                        onApplyTiming(ns, ne)
                                    }
                                ) { Text("← ${stepMs}ms") }
                                FilledTonalButton(
                                    onClick = {
                                        val dur = max(60L, parsedEnd - parsedStart)
                                        val ns = parsedStart + stepMs
                                        val ne = ns + dur
                                        startInput = ns.toString()
                                        endInput = ne.toString()
                                        onApplyTiming(ns, ne)
                                    }
                                ) { Text("${stepMs}ms →") }
                            }
                        }
                    }
                }

                // Preview context config (words before / after)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StudioOutline, RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ventana de contexto", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Palabras antes: $wordsBefore", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilledTonalButton(
                                    onClick = { onPreviewWindowChange((wordsBefore - 1).coerceAtLeast(0), wordsAfter) }
                                ) { Text("-") }
                                FilledTonalButton(
                                    onClick = { onPreviewWindowChange((wordsBefore + 1).coerceAtMost(6), wordsAfter) }
                                ) { Text("+") }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Palabras después: $wordsAfter", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilledTonalButton(
                                    onClick = { onPreviewWindowChange(wordsBefore, (wordsAfter - 1).coerceAtLeast(0)) }
                                ) { Text("-") }
                                FilledTonalButton(
                                    onClick = { onPreviewWindowChange(wordsBefore, (wordsAfter + 1).coerceAtMost(6)) }
                                ) { Text("+") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    loopWordActive = false
                                    onPlayContext(false)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("adjust_word_play_context_btn")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Contexto")
                            }
                            FilledTonalButton(
                                onClick = {
                                    loopWordActive = !loopWordActive
                                    if (loopWordActive) onPlayContext(true) else onStopPreview()
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = if (loopWordActive) ElectricBlue else StudioSurfaceHigh
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("adjust_word_loop_btn")
                            ) {
                                Icon(
                                    if (loopWordActive) Icons.Default.Stop else Icons.Default.Loop,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (loopWordActive) "Parar bucle" else "Bucle")
                            }
                        }
                    }
                }

                // Word navigation
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    OutlinedButton(
                        onClick = onPrevWord,
                        modifier = Modifier.testTag("adjust_word_prev_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = null)
                        Text("Anterior")
                    }
                    OutlinedButton(
                        onClick = onNextWord,
                        modifier = Modifier.testTag("adjust_word_next_btn")
                    ) {
                        Text("Siguiente")
                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = null)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApplyTiming(parsedStart, parsedEnd)
                    onStopPreview()
                    onDismiss()
                },
                modifier = Modifier.testTag("adjust_word_apply_btn")
            ) {
                Text("Aplicar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = {
                onStopPreview()
                onDismiss()
            }) {
                Text("Cerrar")
            }
        }
    )
}
