package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.example.service.VocalRecordingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

data class InputDeviceOption(
    val id: Int,
    val label: String,
    val isBluetooth: Boolean = false
)

data class RecorderState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val recordedMs: Long = 0L,
    val micLevel: Float = 0f,
    val selectedDeviceId: Int? = null,
    val isBluetoothMicSelected: Boolean = false,
    val availableDevices: List<InputDeviceOption> = emptyList(),
    val lastOutputFile: File? = null
)

class VoiceRecorderEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null

    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    @Volatile private var isPausedFlag = false
    @Volatile private var isRecordingFlag = false
    private var currentOutputFile: File? = null

    fun refreshInputDevices() {
        val am = context.getSystemService(AudioManager::class.java)
        val devices = am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.map { info ->
            val isBt = info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            val typeLabel = when {
                info.type == AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Micrófono integrado"
                info.type == AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Auriculares con cable"
                info.type == AudioDeviceInfo.TYPE_USB_DEVICE || info.type == AudioDeviceInfo.TYPE_USB_HEADSET -> "Micrófono USB"
                isBt -> "Bluetooth (mayor latencia)"
                else -> "Entrada de audio"
            }
            val product = info.productName?.toString()?.takeIf { it.isNotBlank() } ?: typeLabel
            InputDeviceOption(info.id, "$typeLabel ($product)", isBluetooth = isBt)
        } ?: emptyList()

        val selected = _state.value.selectedDeviceId
            ?.takeIf { id -> devices.any { it.id == id } }
            ?: devices.firstOrNull()?.id
        val isBtSelected = devices.firstOrNull { it.id == selected }?.isBluetooth == true

        _state.value = _state.value.copy(
            availableDevices = devices,
            selectedDeviceId = selected,
            isBluetoothMicSelected = isBtSelected
        )
    }

    fun selectDevice(deviceId: Int) {
        val isBt = _state.value.availableDevices.firstOrNull { it.id == deviceId }?.isBluetooth == true
        _state.value = _state.value.copy(selectedDeviceId = deviceId, isBluetoothMicSelected = isBt)
    }

    private fun preferredStudioAudioSource(): Int {
        val am = context.getSystemService(AudioManager::class.java)
        val supportsUnprocessed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)?.equals("true", true) == true
        return if (supportsUnprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
    }

    @SuppressLint("MissingPermission")
    fun startRecording(outputWavFile: File, onError: (String) -> Unit) {
        if (isRecordingFlag) return
        currentOutputFile = outputWavFile
        isPausedFlag = false
        isRecordingFlag = true

        _state.value = _state.value.copy(
            isRecording = true,
            isPaused = false,
            recordedMs = 0L,
            micLevel = 0f,
            lastOutputFile = null
        )

        runCatching { VocalRecordingService.start(context) }

        recordJob = scope.launch {
            val sampleRate = AudioDecoder.TARGET_SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            var recorder: AudioRecord? = null
            var pcmBytesWritten = 0
            try {
                // Use studio MIC/UNPROCESSED source to avoid aggressive VoIP AEC/NS/AGC vocal distortion
                recorder = AudioRecord(
                    preferredStudioAudioSource(),
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    recorder = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw IllegalStateException("No se pudo inicializar el micrófono del dispositivo")
                }

                val desiredId = _state.value.selectedDeviceId
                if (desiredId != null) {
                    val am = context.getSystemService(AudioManager::class.java)
                    val targetDevice = am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                        ?.firstOrNull { it.id == desiredId }
                    if (targetDevice != null) {
                        recorder.preferredDevice = targetDevice
                    }
                }

                outputWavFile.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(outputWavFile), 32 * 1024).use { out ->
                    AudioDecoder.writeWavHeader(out, 0, sampleRate, 1, 16)
                    val shortBuf = ShortArray(1024)
                    val byteBuf = ByteArray(2048)

                    recorder.startRecording()
                    while (isRecordingFlag) {
                        val readShorts = recorder.read(shortBuf, 0, shortBuf.size)
                        if (readShorts > 0 && !isPausedFlag) {
                            var peak = 0
                            for (i in 0 until readShorts) {
                                val s = shortBuf[i].toInt()
                                val a = abs(s)
                                if (a > peak) peak = a
                                byteBuf[i * 2] = (s and 0xFF).toByte()
                                byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                            }
                            out.write(byteBuf, 0, readShorts * 2)
                            pcmBytesWritten += readShorts * 2
                            val durMs = ((pcmBytesWritten / 2L) * 1000L) / sampleRate
                            _state.value = _state.value.copy(
                                recordedMs = durMs,
                                micLevel = (peak / 32768f).coerceIn(0f, 1f)
                            )
                        } else if (isPausedFlag) {
                            _state.value = _state.value.copy(micLevel = 0f)
                            Thread.sleep(40)
                        }
                    }
                }

                patchWavHeader(outputWavFile, pcmBytesWritten)
                val finalMs = ((pcmBytesWritten / 2L) * 1000L) / sampleRate
                _state.value = _state.value.copy(
                    isRecording = false,
                    isPaused = false,
                    recordedMs = finalMs,
                    micLevel = 0f,
                    lastOutputFile = outputWavFile
                )
            } catch (e: Exception) {
                isRecordingFlag = false
                _state.value = _state.value.copy(isRecording = false, isPaused = false, micLevel = 0f)
                onError(e.message ?: "Error al grabar audio")
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { VocalRecordingService.stop(context) }
            }
        }
    }

    fun togglePause() {
        if (!isRecordingFlag) return
        isPausedFlag = !isPausedFlag
        _state.value = _state.value.copy(isPaused = isPausedFlag, micLevel = 0f)
    }

    suspend fun stopRecordingAndAwait(): File? {
        isRecordingFlag = false
        recordJob?.join()
        recordJob = null
        runCatching { VocalRecordingService.stop(context) }
        return currentOutputFile?.takeIf { it.exists() && it.length() > 44 }
    }

    private fun patchWavHeader(wavFile: File, pcmDataBytes: Int) {
        RandomAccessFile(wavFile, "rw").use { raf ->
            val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(36 + pcmDataBytes)
            raf.seek(4)
            raf.write(bb.array())

            bb.clear()
            bb.putInt(pcmDataBytes)
            raf.seek(40)
            raf.write(bb.array())
        }
    }
}
