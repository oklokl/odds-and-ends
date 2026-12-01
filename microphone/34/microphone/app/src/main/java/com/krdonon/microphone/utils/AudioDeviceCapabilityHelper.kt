package com.krdonon.microphone.utils

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.data.model.WavSampleRate
import java.util.concurrent.ConcurrentHashMap

data class UsbAudioDeviceInfo(
    val deviceId: Int,
    val productName: String,
    val type: Int,
    val typeLabel: String,
    val sampleRates: IntArray,
    val encodings: IntArray,
    val channelCounts: IntArray,
    val profilesSummary: String?,
    val supportsStereo: Boolean?,
    val isConnected: Boolean = true
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UsbAudioDeviceInfo) return false
        return deviceId == other.deviceId &&
            productName == other.productName &&
            type == other.type &&
            typeLabel == other.typeLabel &&
            sampleRates.contentEquals(other.sampleRates) &&
            encodings.contentEquals(other.encodings) &&
            channelCounts.contentEquals(other.channelCounts) &&
            profilesSummary == other.profilesSummary &&
            supportsStereo == other.supportsStereo &&
            isConnected == other.isConnected
    }

    override fun hashCode(): Int {
        var result = deviceId
        result = 31 * result + productName.hashCode()
        result = 31 * result + type
        result = 31 * result + typeLabel.hashCode()
        result = 31 * result + sampleRates.contentHashCode()
        result = 31 * result + encodings.contentHashCode()
        result = 31 * result + channelCounts.contentHashCode()
        result = 31 * result + (profilesSummary?.hashCode() ?: 0)
        result = 31 * result + (supportsStereo?.hashCode() ?: 0)
        result = 31 * result + isConnected.hashCode()
        return result
    }

    fun formatSampleRatesSummary(): String {
        if (sampleRates.isEmpty()) return "기기 미공개 (표준/시스템 협상)"
        return sampleRates.sorted().joinToString(", ") { rate ->
            if (rate % 1000 == 0) "${rate / 1000}kHz"
            else String.format("%.2fkHz", rate / 1000.0).replace(".00", "")
        }
    }

    fun formatBitDepthsSummary(): String {
        if (encodings.isEmpty()) return "기기 미공개 (표준 PCM 협상)"
        val labels = AudioDeviceCapabilityHelper.describeEncodings(encodings)
        return if (labels.isEmpty()) "기기 미공개" else labels.joinToString(", ")
    }

    fun formatChannelsSummary(): String {
        if (channelCounts.isEmpty()) return "기기 미공개 (모노/스테레오 협상)"
        return channelCounts.sorted().joinToString(", ") { count ->
            when (count) {
                1 -> "모노(1ch)"
                2 -> "스테레오(2ch)"
                else -> "${count}ch"
            }
        }
    }
}

data class CapabilityStatus(
    val isSupported: Boolean,
    val isConfirmedByHardware: Boolean,
    val reason: String? = null
)

data class WavCapabilityReport(
    val targetDeviceName: String,
    val targetDeviceTypeLabel: String,
    val targetDeviceId: Int?,
    val isUsbTarget: Boolean,
    val isBluetoothTarget: Boolean,
    val effectiveChannels: Int,
    val channelNote: String?,
    val isHardwareSpecExplicit: Boolean,
    val hardwareSpecNotice: String?,
    val declaredSampleRates: IntArray,
    val sampleRateStatuses: Map<WavSampleRate, CapabilityStatus>,
    val bitDepthStatuses: Map<WavBitDepth, CapabilityStatus>,
    val stereoStatus: CapabilityStatus,
    val selectedCombinationStatus: CapabilityStatus
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WavCapabilityReport) return false
        return targetDeviceName == other.targetDeviceName &&
            targetDeviceTypeLabel == other.targetDeviceTypeLabel &&
            targetDeviceId == other.targetDeviceId &&
            isUsbTarget == other.isUsbTarget &&
            isBluetoothTarget == other.isBluetoothTarget &&
            effectiveChannels == other.effectiveChannels &&
            channelNote == other.channelNote &&
            isHardwareSpecExplicit == other.isHardwareSpecExplicit &&
            hardwareSpecNotice == other.hardwareSpecNotice &&
            declaredSampleRates.contentEquals(other.declaredSampleRates) &&
            sampleRateStatuses == other.sampleRateStatuses &&
            bitDepthStatuses == other.bitDepthStatuses &&
            stereoStatus == other.stereoStatus &&
            selectedCombinationStatus == other.selectedCombinationStatus
    }

    override fun hashCode(): Int {
        var result = targetDeviceName.hashCode()
        result = 31 * result + targetDeviceTypeLabel.hashCode()
        result = 31 * result + (targetDeviceId ?: 0)
        result = 31 * result + isUsbTarget.hashCode()
        result = 31 * result + isBluetoothTarget.hashCode()
        result = 31 * result + effectiveChannels
        result = 31 * result + (channelNote?.hashCode() ?: 0)
        result = 31 * result + isHardwareSpecExplicit.hashCode()
        result = 31 * result + (hardwareSpecNotice?.hashCode() ?: 0)
        result = 31 * result + declaredSampleRates.contentHashCode()
        result = 31 * result + sampleRateStatuses.hashCode()
        result = 31 * result + bitDepthStatuses.hashCode()
        result = 31 * result + stereoStatus.hashCode()
        result = 31 * result + selectedCombinationStatus.hashCode()
        return result
    }
}

object AudioDeviceCapabilityHelper {

    private const val TAG = "AudioCapabilityHelper"
    const val ACTION_USB_PERMISSION = "com.krdonon.microphone.USB_PERMISSION"

    private val USB_INPUT_TYPES = setOf(
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_ACCESSORY
    )

    private data class ProbeCacheKey(
        val deviceId: Int,
        val sampleRate: Int,
        val channels: Int,
        val encoding: Int
    )

    private val initProbeCache = ConcurrentHashMap<ProbeCacheKey, Boolean>()

    fun clearProbeCache() {
        initProbeCache.clear()
    }

    fun isUsbInputType(type: Int): Boolean = type in USB_INPUT_TYPES

    fun getUsbInputAudioDeviceInfos(context: Context): List<AudioDeviceInfo> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in USB_INPUT_TYPES }
    }

    fun getBluetoothInputAudioDeviceInfos(context: Context): List<AudioDeviceInfo> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    fun getBuiltInInputAudioDeviceInfo(context: Context): AudioDeviceInfo? {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
    }

    fun findUsbInputDeviceById(context: Context, deviceId: Int): AudioDeviceInfo? {
        return getUsbInputAudioDeviceInfos(context).firstOrNull { it.id == deviceId }
    }

    fun getUsbAudioDeviceSummaries(context: Context): List<UsbAudioDeviceInfo> {
        return getUsbInputAudioDeviceInfos(context).map { toUsbSummary(it) }
    }

    fun toUsbSummary(device: AudioDeviceInfo): UsbAudioDeviceInfo {
        val name = device.productName?.toString()?.trim().takeUnless { it.isNullOrBlank() }
            ?: "USB-C 외장 마이크"
        val typeLabel = when (device.type) {
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB-C 헤드셋/마이크"
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB 오디오 액세서리"
            else -> "USB 오디오 장치"
        }

        val rates = mergeSampleRates(device)
        val encodings = mergeEncodings(device)
        val channels = mergeChannelCounts(device)
        val supportsStereo = when {
            channels.isEmpty() -> null
            channels.any { it >= 2 } -> true
            else -> false
        }

        val profileDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val profiles = device.audioProfiles
            if (profiles.isNotEmpty()) {
                profiles.joinToString(" | ") { p ->
                    val encLabel = describeEncodingSingle(p.format)
                    val srList = if (p.sampleRates.isEmpty()) "가변" else p.sampleRates.joinToString("/") { "${it / 1000}k" }
                    "$encLabel ($srList)"
                }
            } else null
        } else null

        return UsbAudioDeviceInfo(
            deviceId = device.id,
            productName = name,
            type = device.type,
            typeLabel = typeLabel,
            sampleRates = rates,
            encodings = encodings,
            channelCounts = channels,
            profilesSummary = profileDesc,
            supportsStereo = supportsStereo,
            isConnected = true
        )
    }

    /**
     * 표준 오디오 라우팅으로 인식되지 않은 USB 장치(전력 과다, 출력 전용 DAC, 미지원 드라이버 등)를
     * UsbManager.deviceList 수동 조회(권한 팝업 없음)로 진단합니다.
     */
    fun inspectUsbBusDiagnostic(context: Context): String? {
        val usbInputs = getUsbInputAudioDeviceInfos(context)
        if (usbInputs.isNotEmpty()) {
            return null
        }

        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val devices = try {
            usbManager.deviceList?.values.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to inspect UsbManager.deviceList", e)
            return null
        }
        if (devices.isEmpty()) return null

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val usbOutputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.filter { it.type in USB_INPUT_TYPES }
            .orEmpty()

        for (usbDevice in devices) {
            val isAudioClass = isUsbAudioClassDevice(usbDevice)
            val maxPowerMa = getMaxPowerMilliamps(usbDevice)
            val displayName = (usbDevice.productName ?: usbDevice.deviceName).ifBlank { "USB 장치" }

            if (maxPowerMa > 500) {
                return "$displayName 장치가 높은 전력(${maxPowerMa}mA)을 요구하여 스마트폰에서 전력이 부족하거나 입력이 차단되었을 수 있습니다. 유전원 USB 허브를 사용해 보세요."
            }

            if (isAudioClass) {
                if (usbOutputs.isNotEmpty()) {
                    return "$displayName 장치가 연결되었지만 음성 입력(마이크)이 없는 출력 전용 USB DAC이거나 마이크 입력 인터페이스가 비활성 상태입니다."
                }
                return "$displayName USB 오디오 장치가 감지되었으나 Android 오디오 입력 장치로 등록되지 않았습니다. (전력 부족 또는 기기 드라이버 미지원)"
            }
        }
        return null
    }

    private fun isUsbAudioClassDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_AUDIO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_AUDIO) {
                return true
            }
        }
        return false
    }

    private fun getMaxPowerMilliamps(device: UsbDevice): Int {
        var maxMa = 0
        for (i in 0 until device.configurationCount) {
            val cfgPower = device.getConfiguration(i).maxPower
            if (cfgPower > maxMa) maxMa = cfgPower
        }
        return maxMa
    }

    /**
     * 표준 오디오 API로 동작하지 않고 직접 USB 장치 접근이 반드시 필요한 예외적인 경우에만 사용합니다.
     * 일반 USB 마이크에는 호출하지 마세요.
     */
    fun requestDirectUsbPermissionIfNeeded(context: Context, device: UsbDevice): Boolean {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        if (usbManager.hasPermission(device)) return true
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val pi = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
        usbManager.requestPermission(device, pi)
        return false
    }

    fun resolveEffectiveTargetDevice(
        context: Context,
        settings: AppSettings
    ): Pair<AudioDeviceInfo?, String> {
        val usbDevices = getUsbInputAudioDeviceInfos(context)
        val btDevices = getBluetoothInputAudioDeviceInfos(context)
        val builtIn = getBuiltInInputAudioDeviceInfo(context)

        return when (settings.micInputSelection) {
            MicInputSelection.USB -> {
                val usb = usbDevices.firstOrNull()
                usb to (usb?.productName?.toString()?.ifBlank { "USB-C 외장 마이크" } ?: "USB-C 외장 마이크 (미연결)")
            }
            MicInputSelection.BLUETOOTH -> {
                val bt = btDevices.firstOrNull()
                bt to (bt?.productName?.toString()?.ifBlank { "블루투스 마이크" } ?: "블루투스 마이크 (미연결)")
            }
            MicInputSelection.TOP -> builtIn to "상단 내장 마이크"
            MicInputSelection.BOTTOM -> builtIn to "하단 내장 마이크"
            MicInputSelection.AUTO -> {
                val usb = usbDevices.firstOrNull()
                when {
                    usb != null -> usb to (usb.productName?.toString()?.ifBlank { "USB-C 외장 마이크" } ?: "USB-C 외장 마이크")
                    settings.useBluetoothMic && btDevices.isNotEmpty() -> {
                        val bt = btDevices.first()
                        bt to (bt.productName?.toString()?.ifBlank { "블루투스 마이크" } ?: "블루투스 마이크")
                    }
                    settings.stereoRecording -> builtIn to "스테레오 (상단+하단 내장)"
                    settings.microphonePosition == MicrophonePosition.TOP -> builtIn to "상단 내장 마이크"
                    else -> builtIn to "하단 내장 마이크"
                }
            }
        }
    }

    /**
     * 현재 선택된 녹음 장치와 설정을 기반으로 WAV 샘플링 주파수, 비트 깊이, 채널 조합의
     * 지원 가능 여부를 분석합니다.
     */
    fun evaluateWavCompatibility(
        context: Context,
        settings: AppSettings,
        allowAudioRecordProbe: Boolean = true
    ): WavCapabilityReport {
        val (targetDevice, targetLabel) = resolveEffectiveTargetDevice(context, settings)
        val isUsb = targetDevice?.type in USB_INPUT_TYPES
        val isBt = targetDevice != null && (
            targetDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && targetDevice.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            )

        val rates = targetDevice?.let { mergeSampleRates(it) } ?: IntArray(0)
        val encodings = targetDevice?.let { mergeEncodings(it) } ?: IntArray(0)
        val channelCounts = targetDevice?.let { mergeChannelCounts(it) } ?: IntArray(0)

        val hasExplicitRates = rates.isNotEmpty()
        val hasExplicitEncodings = encodings.isNotEmpty()
        val hasExplicitChannels = channelCounts.isNotEmpty()
        val isExplicit = hasExplicitRates || hasExplicitEncodings || hasExplicitChannels

        val stereoSupport: CapabilityStatus = when {
            isBt && targetDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ->
                CapabilityStatus(false, true, "클래식 블루투스(SCO)는 모노(1ch)만 지원합니다.")
            hasExplicitChannels && channelCounts.none { it >= 2 } ->
                CapabilityStatus(false, true, "${targetLabel} 장치가 모노(1ch)만 지원하여 자동으로 1ch로 동작합니다.")
            hasExplicitChannels && channelCounts.any { it >= 2 } ->
                CapabilityStatus(true, true, null)
            else ->
                CapabilityStatus(true, false, null)
        }

        val effectiveChannels = if (settings.stereoRecording && stereoSupport.isSupported) 2 else 1
        val channelNote = if (settings.stereoRecording && !stereoSupport.isSupported) {
            stereoSupport.reason
        } else if (isUsb && settings.stereoRecording) {
            "USB-C 외장 마이크 스테레오(2ch) 입력 (내장 마이크 미사용)"
        } else if (isUsb) {
            "USB-C 외장 마이크 단독 입력 (내장 마이크 미사용)"
        } else {
            null
        }

        val bitDepthStatuses = WavBitDepth.entries.associateWith { depth ->
            evaluateBitDepthStatus(
                context = context,
                device = targetDevice,
                encodings = encodings,
                bitDepth = depth,
                sampleRateHz = settings.wavSampleRate.sampleRateHz,
                channels = effectiveChannels,
                allowProbe = allowAudioRecordProbe
            )
        }

        val sampleRateStatuses = WavSampleRate.entries.associateWith { rate ->
            evaluateSampleRateStatus(
                context = context,
                device = targetDevice,
                declaredRates = rates,
                sampleRate = rate,
                bitDepth = settings.wavBitDepth,
                channels = effectiveChannels,
                allowProbe = allowAudioRecordProbe
            )
        }

        val rateStatus = sampleRateStatuses[settings.wavSampleRate]
            ?: CapabilityStatus(true, false)
        val depthStatus = bitDepthStatuses[settings.wavBitDepth]
            ?: CapabilityStatus(true, false)

        val selectedComboStatus = when {
            !depthStatus.isSupported -> depthStatus
            !rateStatus.isSupported -> rateStatus
            else -> {
                val confirmed = depthStatus.isConfirmedByHardware && rateStatus.isConfirmedByHardware
                CapabilityStatus(
                    isSupported = true,
                    isConfirmedByHardware = confirmed,
                    reason = if (!confirmed) {
                        "기기 오디오 드라이버가 세부 하드웨어 목록을 공개하지 않아 실제 녹음 시작 시 시스템 변환/리샘플링 여부를 최종 확인합니다."
                    } else null
                )
            }
        }

        val specNotice = when {
            targetDevice == null -> "대상 마이크 장치를 확인할 수 없습니다. 녹음 시작 시 실제 라우팅 장치를 확인합니다."
            !hasExplicitRates && !hasExplicitEncodings ->
                "이 장치는 지원 규격 목록을 비워 반환합니다(Android API상 제한 없음/미공개). 실제 하드웨어 규격은 녹음 시작 후 AudioRecordingConfiguration으로 재확인합니다."
            !hasExplicitEncodings ->
                "이 장치는 비트 깊이 목록을 공개하지 않아 OS가 PCM 변환을 수행할 수 있습니다."
            !hasExplicitRates ->
                "이 장치는 샘플링 주파수 목록을 공개하지 않아 OS가 리샘플링할 수 있습니다."
            else -> null
        }

        val typeLabel = when {
            isUsb -> toUsbSummary(targetDevice!!).typeLabel
            isBt -> "블루투스 마이크"
            targetDevice != null -> "내장 마이크"
            else -> "미연결"
        }

        return WavCapabilityReport(
            targetDeviceName = targetLabel,
            targetDeviceTypeLabel = typeLabel,
            targetDeviceId = targetDevice?.id,
            isUsbTarget = isUsb,
            isBluetoothTarget = isBt,
            effectiveChannels = effectiveChannels,
            channelNote = channelNote,
            isHardwareSpecExplicit = isExplicit,
            hardwareSpecNotice = specNotice,
            declaredSampleRates = rates.sorted().toIntArray(),
            sampleRateStatuses = sampleRateStatuses,
            bitDepthStatuses = bitDepthStatuses,
            stereoStatus = stereoSupport,
            selectedCombinationStatus = selectedComboStatus
        )
    }

    private fun evaluateBitDepthStatus(
        context: Context,
        device: AudioDeviceInfo?,
        encodings: IntArray,
        bitDepth: WavBitDepth,
        sampleRateHz: Int,
        channels: Int,
        allowProbe: Boolean
    ): CapabilityStatus {
        val supportsPacked24 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            encodings.contains(AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED)
        val supports32Int = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            encodings.contains(AndroidAudioFormat.ENCODING_PCM_32BIT)
        val supportsFloat = encodings.contains(AndroidAudioFormat.ENCODING_PCM_FLOAT)
        val supports16 = encodings.contains(AndroidAudioFormat.ENCODING_PCM_16BIT)

        return when (bitDepth) {
            WavBitDepth.PCM_16 -> {
                if (encodings.isNotEmpty() && !supports16 && !supportsPacked24 && !supportsFloat && !supports32Int) {
                    CapabilityStatus(false, true, "선택한 마이크가 16bit PCM을 지원하지 않습니다.")
                } else {
                    val ok = probeAudioRecordConfig(context, device, sampleRateHz, channels, AndroidAudioFormat.ENCODING_PCM_16BIT, allowProbe)
                    if (ok) CapabilityStatus(true, encodings.isEmpty() || supports16)
                    else CapabilityStatus(false, true, "16bit PCM 오디오 버퍼를 초기화할 수 없습니다.")
                }
            }
            WavBitDepth.PCM_24 -> {
                if (encodings.isNotEmpty() && !supportsPacked24 && !supports32Int && !supportsFloat) {
                    CapabilityStatus(
                        isSupported = false,
                        isConfirmedByHardware = true,
                        reason = "마이크가 16bit PCM만 지원합니다 (16bit를 24bit로 단순 확대하지 않음)."
                    )
                } else {
                    val packedOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        probeAudioRecordConfig(context, device, sampleRateHz, channels, AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED, allowProbe)
                    } else {
                        false
                    }
                    val floatFallbackOk = if (!packedOk) {
                        probeAudioRecordConfig(context, device, sampleRateHz, channels, AndroidAudioFormat.ENCODING_PCM_FLOAT, allowProbe)
                    } else {
                        false
                    }
                    when {
                        packedOk -> CapabilityStatus(true, supportsPacked24, if (!supportsPacked24) "하드웨어 목록 미공개 · 24bit Packed 초기화 가능" else null)
                        floatFallbackOk -> CapabilityStatus(true, supportsFloat || supports32Int, "Float 입력 기반 24bit 정밀 변환 (16bit 입력 시 녹음 정보에 표시됨)")
                        else -> CapabilityStatus(false, true, "이 기기/드라이버에서 24bit PCM 녹음을 초기화할 수 없습니다.")
                    }
                }
            }
            WavBitDepth.PCM_32_FLOAT -> {
                if (encodings.isNotEmpty() && !supportsFloat && !supports32Int && !supportsPacked24) {
                    CapabilityStatus(
                        isSupported = false,
                        isConfirmedByHardware = true,
                        reason = "마이크가 16bit PCM만 지원합니다 (16bit를 32bit로 단순 확대하지 않음)."
                    )
                } else {
                    val floatOk = probeAudioRecordConfig(context, device, sampleRateHz, channels, AndroidAudioFormat.ENCODING_PCM_FLOAT, allowProbe)
                    if (floatOk) {
                        CapabilityStatus(
                            isSupported = true,
                            isConfirmedByHardware = supportsFloat || supports32Int,
                            reason = if (!supportsFloat && !supports32Int) "드라이버 32bit Float 초기화 가능 (시스템 변환 가능성 있음)" else null
                        )
                    } else {
                        CapabilityStatus(false, true, "이 기기/드라이버에서 32bit Float PCM을 초기화할 수 없습니다.")
                    }
                }
            }
        }
    }

    private fun evaluateSampleRateStatus(
        context: Context,
        device: AudioDeviceInfo?,
        declaredRates: IntArray,
        sampleRate: WavSampleRate,
        bitDepth: WavBitDepth,
        channels: Int,
        allowProbe: Boolean
    ): CapabilityStatus {
        val hz = sampleRate.sampleRateHz
        if (declaredRates.isNotEmpty() && hz !in declaredRates) {
            return CapabilityStatus(
                isSupported = false,
                isConfirmedByHardware = true,
                reason = "연결된 마이크 지원 주파수 목록에 ${sampleRate.shortLabel}가 없습니다."
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device != null && device.audioProfiles.isNotEmpty()) {
            val profiles = device.audioProfiles
            val matchingProfile = profiles.any { p ->
                val rateOk = p.sampleRates.isEmpty() || hz in p.sampleRates
                val chOk = profileSupportsChannelCount(p.channelMasks, p.channelIndexMasks, channels)
                rateOk && chOk
            }
            if (!matchingProfile) {
                return CapabilityStatus(
                    isSupported = false,
                    isConfirmedByHardware = true,
                    reason = "AudioProfile 기준 ${sampleRate.shortLabel} (${channels}ch) 조합이 지원되지 않습니다."
                )
            }
        }

        val probeOk = if (bitDepth == WavBitDepth.PCM_24 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            probeAudioRecordConfig(context, device, hz, channels, AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED, allowProbe) ||
                probeAudioRecordConfig(context, device, hz, channels, AndroidAudioFormat.ENCODING_PCM_FLOAT, allowProbe)
        } else {
            val probeEncoding = resolveProbeEncodingForBitDepth(device, bitDepth)
            probeAudioRecordConfig(context, device, hz, channels, probeEncoding, allowProbe)
        }
        if (!probeOk) {
            return CapabilityStatus(
                isSupported = false,
                isConfirmedByHardware = true,
                reason = "${sampleRate.shortLabel} + ${bitDepth.shortLabel} (${channels}ch) 조합을 AudioRecord가 초기화하지 못했습니다."
            )
        }

        val confirmed = declaredRates.isNotEmpty() && hz in declaredRates
        return CapabilityStatus(
            isSupported = true,
            isConfirmedByHardware = confirmed,
            reason = if (!confirmed) "미공개 (시스템 리샘플링 가능성)" else null
        )
    }

    private fun resolveProbeEncodingForBitDepth(device: AudioDeviceInfo?, bitDepth: WavBitDepth): Int {
        return when (bitDepth) {
            WavBitDepth.PCM_16 -> AndroidAudioFormat.ENCODING_PCM_16BIT
            WavBitDepth.PCM_24 -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val encs = device?.let { mergeEncodings(it) } ?: IntArray(0)
                    if (encs.isEmpty() || AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED in encs) {
                        AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED
                    } else {
                        AndroidAudioFormat.ENCODING_PCM_FLOAT
                    }
                } else {
                    AndroidAudioFormat.ENCODING_PCM_FLOAT
                }
            }
            WavBitDepth.PCM_32_FLOAT -> AndroidAudioFormat.ENCODING_PCM_FLOAT
        }
    }

    @SuppressLint("MissingPermission")
    private fun probeAudioRecordConfig(
        context: Context,
        device: AudioDeviceInfo?,
        sampleRateHz: Int,
        channels: Int,
        encoding: Int,
        allowAudioRecordBuild: Boolean
    ): Boolean {
        val channelMask = if (channels >= 2) AndroidAudioFormat.CHANNEL_IN_STEREO else AndroidAudioFormat.CHANNEL_IN_MONO
        val minBuf = try {
            AudioRecord.getMinBufferSize(sampleRateHz, channelMask, encoding)
        } catch (_: Exception) {
            AudioRecord.ERROR_BAD_VALUE
        }
        if (minBuf <= 0) {
            // 24bit packed가 getMinBufferSize에서 거부되는 일부 기기를 위해 Float 폴백은 호출 측에서 별도 처리
            return false
        }

        if (!allowAudioRecordBuild) return true
        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) return true

        val key = ProbeCacheKey(device?.id ?: -1, sampleRateHz, channels, encoding)
        initProbeCache[key]?.let { return it }

        val frameBytes = channels * bytesPerEncoding(encoding)
        val alignedBuf = ((maxOf(minBuf, frameBytes * 256) + frameBytes - 1) / frameBytes) * frameBytes
        var record: AudioRecord? = null
        val ok = try {
            val format = AndroidAudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRateHz)
                .setChannelMask(channelMask)
                .build()
            record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(format)
                .setBufferSizeInBytes(alignedBuf)
                .build()
            val initialized = record.state == AudioRecord.STATE_INITIALIZED
            if (initialized && device != null) {
                record.preferredDevice = device
            }
            initialized
        } catch (_: Exception) {
            false
        } finally {
            try {
                record?.release()
            } catch (_: Exception) {}
        }
        initProbeCache[key] = ok
        return ok
    }

    private fun bytesPerEncoding(encoding: Int): Int {
        return when {
            encoding == AndroidAudioFormat.ENCODING_PCM_FLOAT -> 4
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && encoding == AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && encoding == AndroidAudioFormat.ENCODING_PCM_32BIT -> 4
            else -> 2
        }
    }

    private fun mergeSampleRates(device: AudioDeviceInfo): IntArray {
        val base = device.sampleRates.toMutableSet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            device.audioProfiles.forEach { profile ->
                profile.sampleRates.forEach { base.add(it) }
            }
        }
        return base.toIntArray()
    }

    private fun mergeEncodings(device: AudioDeviceInfo): IntArray {
        val base = device.encodings.toMutableSet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            device.audioProfiles.forEach { profile ->
                if (profile.format != AndroidAudioFormat.ENCODING_INVALID) {
                    base.add(profile.format)
                }
            }
        }
        return base.toIntArray()
    }

    private fun mergeChannelCounts(device: AudioDeviceInfo): IntArray {
        val base = device.channelCounts.toMutableSet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            device.audioProfiles.forEach { profile ->
                profile.channelMasks.forEach { mask ->
                    val count = countInputChannelsFromPositionMask(mask)
                    if (count > 0) base.add(count)
                }
                profile.channelIndexMasks.forEach { indexMask ->
                    val count = Integer.bitCount(indexMask)
                    if (count > 0) base.add(count)
                }
            }
        }
        return base.toIntArray()
    }

    private fun profileSupportsChannelCount(
        channelMasks: IntArray,
        channelIndexMasks: IntArray,
        targetChannels: Int
    ): Boolean {
        if (channelMasks.isEmpty() && channelIndexMasks.isEmpty()) return true
        val posMatch = channelMasks.any { countInputChannelsFromPositionMask(it) == targetChannels }
        val idxMatch = channelIndexMasks.any { Integer.bitCount(it) == targetChannels }
        return posMatch || idxMatch
    }

    private fun countInputChannelsFromPositionMask(mask: Int): Int {
        return when (mask) {
            AndroidAudioFormat.CHANNEL_IN_MONO -> 1
            AndroidAudioFormat.CHANNEL_IN_STEREO -> 2
            else -> {
                var count = 0
                if ((mask and AndroidAudioFormat.CHANNEL_IN_LEFT) != 0) count++
                if ((mask and AndroidAudioFormat.CHANNEL_IN_RIGHT) != 0) count++
                count.coerceAtLeast(if (mask != 0) 1 else 0)
            }
        }
    }

    fun describeEncodings(encodings: IntArray): List<String> {
        return encodings.distinct().mapNotNull { describeEncodingSingle(it).takeIf { s -> s.isNotBlank() } }
    }

    fun describeEncodingSingle(encoding: Int): String {
        return when {
            encoding == AndroidAudioFormat.ENCODING_PCM_16BIT -> "16bit PCM"
            encoding == AndroidAudioFormat.ENCODING_PCM_8BIT -> "8bit PCM"
            encoding == AndroidAudioFormat.ENCODING_PCM_FLOAT -> "32bit Float"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                encoding == AndroidAudioFormat.ENCODING_PCM_24BIT_PACKED -> "24bit PCM"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                encoding == AndroidAudioFormat.ENCODING_PCM_32BIT -> "32bit PCM"
            else -> ""
        }
    }

    fun registerAudioDeviceObserver(
        context: Context,
        onDevicesChanged: () -> Unit
    ): AudioDeviceCallback? {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                clearProbeCache()
                onDevicesChanged()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                clearProbeCache()
                onDevicesChanged()
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        return callback
    }

    fun unregisterAudioDeviceObserver(context: Context, callback: AudioDeviceCallback?) {
        if (callback == null) return
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            audioManager.unregisterAudioDeviceCallback(callback)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister AudioDeviceCallback", e)
        }
    }
}
