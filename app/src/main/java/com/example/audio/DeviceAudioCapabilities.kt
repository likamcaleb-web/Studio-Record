package com.example.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.example.data.model.DeviceCapabilities
import com.example.data.model.MicDeviceInfo

object DeviceAudioCapabilities {

    private val CANDIDATE_SAMPLE_RATES = listOf(16000, 22050, 44100, 48000, 96000)

    fun probe(context: Context): DeviceCapabilities {
        val supportedRates = CANDIDATE_SAMPLE_RATES.filter { rate ->
            runCatching {
                AudioRecord.getMinBufferSize(
                    rate,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_16BIT
                ) > 0
            }.getOrDefault(false)
        }.ifEmpty { listOf(44100) }

        val testRate = if (supportedRates.contains(44100)) 44100 else supportedRates.first()
        val supportsStereo = runCatching {
            AudioRecord.getMinBufferSize(
                testRate,
                AndroidAudioFormat.CHANNEL_IN_STEREO,
                AndroidAudioFormat.ENCODING_PCM_16BIT
            ) > 0
        }.getOrDefault(false)

        val bitDepths = mutableListOf(16)
        val supports8Bit = runCatching {
            AudioRecord.getMinBufferSize(
                testRate,
                AndroidAudioFormat.CHANNEL_IN_MONO,
                AndroidAudioFormat.ENCODING_PCM_8BIT
            ) > 0
        }.getOrDefault(false)
        if (supports8Bit) bitDepths.add(0, 8)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val supports24Bit = runCatching {
                AudioRecord.getMinBufferSize(
                    testRate,
                    AndroidAudioFormat.CHANNEL_IN_MONO,
                    AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED
                ) > 0
            }.getOrDefault(false)
            if (supports24Bit) bitDepths.add(24)
        }

        val supportsNs = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
        val supportsAgc = runCatching { AutomaticGainControl.isAvailable() }.getOrDefault(false)
        val supportsAec = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)
        val supportsUnprocessed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
                    .equals("true", ignoreCase = true)
            }.getOrDefault(false)
        } else false

        val codecInfo = probeEncoders()
        val inputs = probeInputDevices(context)

        val ffmpegAvailable = FfmpegAudioEngine.isAvailable()
        val rnnoiseAvailable = runCatching {
            Class.forName("cn.enaium.rnnoise.Rnnoise")
            true
        }.getOrDefault(false)

        return DeviceCapabilities(
            supportedSampleRates = supportedRates,
            supportsStereo = supportsStereo,
            supportedBitDepths = bitDepths.distinct().sorted(),
            supportsNoiseSuppressor = supportsNs,
            supportsAgc = supportsAgc,
            supportsAcousticEchoCanceler = supportsAec,
            supportsUnprocessedSource = supportsUnprocessed,
            supportsAacEncoder = codecInfo.hasAacEncoder || ffmpegAvailable,
            supportsMp3Encoder = codecInfo.hasMp3Encoder || ffmpegAvailable,
            supportsFfmpeg = ffmpegAvailable,
            supportsRnnoise = rnnoiseAvailable,
            maxAacBitrate = codecInfo.maxAacBitrate,
            inputDevices = inputs
        )
    }

    private data class EncoderProbe(
        val hasAacEncoder: Boolean,
        val hasMp3Encoder: Boolean,
        val maxAacBitrate: Int
    )

    private fun probeEncoders(): EncoderProbe {
        var hasAac = false
        var hasMp3 = false
        var maxAacBitrate = 192000

        runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    if (type.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)) {
                        hasAac = true
                        val caps = runCatching {
                            info.getCapabilitiesForType(type).audioCapabilities
                        }.getOrNull()
                        if (caps != null) {
                            maxAacBitrate = maxOf(
                                maxAacBitrate,
                                caps.bitrateRange.upper.coerceAtMost(320000)
                            )
                        }
                    } else if (type.equals(MediaFormat.MIMETYPE_AUDIO_MPEG, ignoreCase = true)) {
                        hasMp3 = true
                    }
                }
            }
        }
        return EncoderProbe(
            hasAacEncoder = hasAac,
            hasMp3Encoder = hasMp3,
            maxAacBitrate = maxAacBitrate
        )
    }

    fun probeInputDevices(context: Context): List<MicDeviceInfo> {
        val devices = mutableListOf(
            MicDeviceInfo(
                id = -1,
                label = "System Default",
                detail = "Automatically picks best active mic",
                type = -1
            )
        )
        runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val inputs = audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS).orEmpty()
            inputs.forEach { device ->
                val (label, detail) = describeDevice(device)
                if (label != null) {
                    devices.add(
                        MicDeviceInfo(
                            id = device.id,
                            label = label,
                            detail = detail,
                            type = device.type
                        )
                    )
                }
            }
        }
        return devices
    }

    private fun describeDevice(device: AudioDeviceInfo): Pair<String?, String> {
        val product = device.productName?.toString()?.takeIf { it.isNotBlank() }
        return when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> {
                val addr = device.address.takeIf { it.isNotBlank() }
                val suffix = when {
                    addr?.contains("back", true) == true -> " (Rear)"
                    addr?.contains("bottom", true) == true -> " (Bottom)"
                    addr?.contains("top", true) == true -> " (Top)"
                    else -> ""
                }
                "Built-in Mic$suffix" to (product ?: "Internal microphone")
            }
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                "Wired Headset Mic" to (product ?: "3.5mm headset microphone")
            }
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> {
                (product ?: "USB Audio Input") to "External USB microphone"
            }
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                (product ?: "Bluetooth Mic") to "Bluetooth SCO input"
            }
            AudioDeviceInfo.TYPE_BLE_HEADSET -> {
                (product ?: "BLE Headset Mic") to "Bluetooth LE Audio input"
            }
            else -> null to ""
        }
    }

    fun findAudioDeviceById(context: Context, deviceId: Int): AudioDeviceInfo? {
        if (deviceId < 0) return null
        return runCatching {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)
                ?.firstOrNull { it.id == deviceId }
        }.getOrNull()
    }

    fun aacProfileForBitrate(): Int = MediaCodecInfo.CodecProfileLevel.AACObjectLC
}
