package com.krdonon.microphone.data.model

enum class AudioQuality(val bitrate: Int, val sampleRate: Int, val label: String) {
    HIGH(256000, 48000, "고음질 256kbps, 48kHz"),
    MEDIUM(128000, 48000, "중간 128kbps, 48kHz"),
    LOW(64000, 48000, "저음질 64kbps, 48kHz")
}

enum class MicrophonePosition {
    TOP,    // 상단 마이크
    BOTTOM  // 하단 마이크
}

enum class MicInputSelection(val label: String, val shortLabel: String) {
    AUTO("자동 감지", "자동"),
    TOP("상단 내장 마이크", "상단"),
    BOTTOM("하단 내장 마이크", "하단"),
    USB("USB-C 외장 마이크", "USB-C"),
    BLUETOOTH("블루투스 마이크", "블루투스")
}

enum class WavSampleRate(
    val sampleRateHz: Int,
    val shortLabel: String,
    val detailLabel: String
) {
    HZ_16000(16_000, "16kHz", "16,000Hz"),
    HZ_22050(22_050, "22.05kHz", "22,050Hz"),
    HZ_32000(32_000, "32kHz", "32,000Hz"),
    HZ_44100(44_100, "44.1kHz", "44,100Hz"),
    HZ_48000(48_000, "48kHz", "48,000Hz"),
    HZ_88200(88_200, "88.2kHz", "88,200Hz"),
    HZ_96000(96_000, "96kHz", "96,000Hz"),
    HZ_176400(176_400, "176.4kHz", "176,400Hz"),
    HZ_192000(192_000, "192kHz", "192,000Hz")
}

enum class WavBitDepth(
    val bitsPerSample: Int,
    val label: String,
    val shortLabel: String,
    val wavAudioFormatCode: Int
) {
    PCM_16(16, "16bit PCM", "16bit", 1),
    PCM_24(24, "24bit PCM", "24bit", 1),
    PCM_32_FLOAT(32, "32bit Float PCM", "32bit Float", 3);

    val bytesPerSample: Int
        get() = bitsPerSample / 8
}

enum class StorageLocation {
    INTERNAL,
    SD_CARD,
    OTG
}

enum class AudioFormat(val extension: String) {
    M4A("m4a"),
    MP3("mp3"),
    WAV("wav")
}

data class AppSettings(
    val audioQuality: AudioQuality = AudioQuality.MEDIUM,
    val stereoRecording: Boolean = false,
    val blockCallsWhileRecording: Boolean = false,
    val autoPlayNext: Boolean = false,
    val storageLocation: StorageLocation = StorageLocation.INTERNAL,
    val microphonePosition: MicrophonePosition = MicrophonePosition.BOTTOM,
    val micInputSelection: MicInputSelection = MicInputSelection.AUTO,
    val audioFormat: AudioFormat = AudioFormat.M4A,
    val wavSampleRate: WavSampleRate = WavSampleRate.HZ_48000,
    val wavBitDepth: WavBitDepth = WavBitDepth.PCM_16,
    val useBluetoothMic: Boolean = false,
    val autoCleanCacheOnIdle: Boolean = true,
    val autoSaveOnLowBattery: Boolean = true
)
