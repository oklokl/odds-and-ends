package com.krdonon.microphone.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.krdonon.microphone.data.model.AppSettings
import com.krdonon.microphone.data.model.MicInputSelection
import com.krdonon.microphone.data.model.MicrophonePosition
import com.krdonon.microphone.data.model.WavBitDepth
import com.krdonon.microphone.data.model.WavSampleRate
import com.krdonon.microphone.service.ActiveRecordingAudioSpec
import com.krdonon.microphone.utils.StorageSpaceHelper
import com.krdonon.microphone.utils.UsbAudioDeviceInfo
import com.krdonon.microphone.utils.WavCapabilityReport
import com.krdonon.microphone.utils.WavSpecCalculator

@Composable
fun MicInputSelectorCard(
    settings: AppSettings,
    usbDevices: List<UsbAudioDeviceInfo>,
    usbDiagnosticMessage: String?,
    capabilityReport: WavCapabilityReport?,
    isRecording: Boolean,
    activeAudioSpec: ActiveRecordingAudioSpec?,
    onSelectInput: (MicInputSelection) -> Unit,
    onUpdateBuiltInPosition: (MicrophonePosition) -> Unit,
    onRefreshDevices: () -> Unit
) {
    val primaryUsb = usbDevices.firstOrNull()
    val effectiveTargetText = when {
        isRecording && activeAudioSpec != null -> activeAudioSpec.routedDeviceName
        capabilityReport != null -> capabilityReport.targetDeviceName
        primaryUsb != null && (settings.micInputSelection == MicInputSelection.AUTO || settings.micInputSelection == MicInputSelection.USB) ->
            primaryUsb.productName
        settings.micInputSelection == MicInputSelection.TOP -> "상단 내장 마이크"
        settings.micInputSelection == MicInputSelection.BOTTOM -> "하단 내장 마이크"
        settings.micInputSelection == MicInputSelection.BLUETOOTH -> "블루투스 마이크"
        settings.stereoRecording -> "스테레오 (상단+하단)"
        settings.microphonePosition == MicrophonePosition.TOP -> "상단 내장 마이크"
        else -> "하단 내장 마이크"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "마이크 입력 장치",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = onRefreshDevices,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "장치 다시 확인",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            MicInputSelection.entries.forEach { option ->
                val selected = settings.micInputSelection == option
                val subtitle = when (option) {
                    MicInputSelection.AUTO -> {
                        if (primaryUsb != null) {
                            "USB-C 마이크(${primaryUsb.productName}) 우선 적용 (스테레오 켜짐 시에도 내장 마이크 미사용)"
                        } else {
                            "USB-C 연결 시 자동 전환, 미연결 시 내장/블루투스 마이크 사용"
                        }
                    }
                    MicInputSelection.TOP -> "기기 상단 내장 마이크 사용"
                    MicInputSelection.BOTTOM -> "기기 하단 내장 마이크 사용"
                    MicInputSelection.USB -> {
                        if (primaryUsb != null) {
                            "연결됨: ${primaryUsb.productName} (내장 마이크 미사용)"
                        } else {
                            "연결된 USB-C 외장 마이크 없음"
                        }
                    }
                    MicInputSelection.BLUETOOTH -> "블루투스 헤드셋/마이크 사용"
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)
                    },
                    border = if (selected) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clickable { onSelectInput(option) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = option.label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = subtitle,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        RadioButton(
                            selected = selected,
                            onClick = { onSelectInput(option) }
                        )
                    }
                }
            }

            // 기존 상단 / 하단 내장 마이크 빠른 전환 스위치 (자동 감지 또는 내장 선택 시 활성)
            val showBuiltInQuickToggle = settings.micInputSelection == MicInputSelection.AUTO ||
                settings.micInputSelection == MicInputSelection.TOP ||
                settings.micInputSelection == MicInputSelection.BOTTOM
            val quickToggleEnabled = !settings.stereoRecording &&
                !(settings.micInputSelection == MicInputSelection.AUTO && primaryUsb != null)

            if (showBuiltInQuickToggle) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            text = "내장 마이크 기본 위치",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (quickToggleEnabled) 1f else 0.4f),
                            horizontalArrangement = Arrangement.SpaceAround,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable(enabled = quickToggleEnabled) {
                                    onUpdateBuiltInPosition(MicrophonePosition.TOP)
                                }
                            ) {
                                RadioButton(
                                    selected = settings.microphonePosition == MicrophonePosition.TOP,
                                    enabled = quickToggleEnabled,
                                    onClick = { onUpdateBuiltInPosition(MicrophonePosition.TOP) }
                                )
                                Text("상단", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }

                            Switch(
                                checked = settings.microphonePosition == MicrophonePosition.BOTTOM,
                                enabled = quickToggleEnabled,
                                onCheckedChange = { checked ->
                                    onUpdateBuiltInPosition(
                                        if (checked) MicrophonePosition.BOTTOM else MicrophonePosition.TOP
                                    )
                                }
                            )

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable(enabled = quickToggleEnabled) {
                                    onUpdateBuiltInPosition(MicrophonePosition.BOTTOM)
                                }
                            ) {
                                RadioButton(
                                    selected = settings.microphonePosition == MicrophonePosition.BOTTOM,
                                    enabled = quickToggleEnabled,
                                    onClick = { onUpdateBuiltInPosition(MicrophonePosition.BOTTOM) }
                                )
                                Text("하단", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                        }

                        if (settings.micInputSelection == MicInputSelection.AUTO && primaryUsb != null) {
                            Text(
                                text = "USB-C 외장 마이크가 연결되어 스테레오 설정 중에도 내장 마이크 대신 USB-C 마이크를 사용합니다.",
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (settings.stereoRecording) {
                            Text(
                                text = "스테레오 활성화: 내장 녹음 시 상단과 하단 마이크를 함께 녹음합니다.",
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // USB-C 외장 마이크 연결 상태 & 장치 정보 카드
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (primaryUsb != null) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Usb,
                                contentDescription = null,
                                tint = if (primaryUsb != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "USB-C 외장 마이크 정보",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (primaryUsb != null) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = if (primaryUsb != null) "연결됨" else "미연결",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (primaryUsb != null) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    DeviceSpecRow("연결된 마이크", primaryUsb?.productName ?: "없음")
                    if (primaryUsb != null) {
                        DeviceSpecRow("장치 유형", primaryUsb.typeLabel)
                        DeviceSpecRow("지원 샘플링 주파수", primaryUsb.formatSampleRatesSummary())
                        DeviceSpecRow("지원 비트 깊이", primaryUsb.formatBitDepthsSummary())
                        DeviceSpecRow("지원 채널 수", primaryUsb.formatChannelsSummary())
                    }
                    DeviceSpecRow("현재 선택된 설정", settings.micInputSelection.label)
                    DeviceSpecRow("실제 사용 장치", effectiveTargetText)

                    if (!usbDiagnosticMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = usbDiagnosticMessage,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WavHighResSettingsCard(
    settings: AppSettings,
    capabilityReport: WavCapabilityReport?,
    availableStorageBytes: Long,
    isRecording: Boolean,
    activeAudioSpec: ActiveRecordingAudioSpec?,
    onSelectSampleRate: (WavSampleRate) -> Unit,
    onSelectBitDepth: (WavBitDepth) -> Unit
) {
    val effectiveChannels = capabilityReport?.effectiveChannels ?: if (settings.stereoRecording) 2 else 1
    val estimate = remember(
        settings.wavSampleRate,
        settings.wavBitDepth,
        effectiveChannels,
        availableStorageBytes
    ) {
        WavSpecCalculator.calculate(
            sampleRate = settings.wavSampleRate,
            bitDepth = settings.wavBitDepth,
            channels = effectiveChannels,
            availableSpaceBytes = availableStorageBytes
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "WAV 고해상도 녹음 설정",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "대상 입력: ${capabilityReport?.targetDeviceName ?: "기본 마이크"} · ${if (effectiveChannels == 2) "스테레오(2ch)" else "모노(1ch)"}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            capabilityReport?.channelNote?.let { note ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = note,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 1. WAV 전용 샘플링 주파수 (3열 그리드)
            Text(
                text = "샘플링 주파수",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            val rows = remember { WavSampleRate.entries.chunked(3) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { rate ->
                            val isSelected = settings.wavSampleRate == rate
                            val status = capabilityReport?.sampleRateStatuses?.get(rate)
                            val isSupported = status?.isSupported ?: true

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.primary
                                    !isSupported -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                                },
                                border = when {
                                    isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                    !isSupported -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                                    .alpha(if (isSupported) 1f else 0.45f)
                                    .clickable(enabled = isSupported) {
                                        onSelectSampleRate(rate)
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = rate.shortLabel,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = when {
                                            isSelected -> MaterialTheme.colorScheme.onPrimary
                                            !isSupported -> MaterialTheme.colorScheme.onSurfaceVariant
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 미지원 샘플링 주파수 사유 표시
            val unsupportedRates = WavSampleRate.entries.mapNotNull { rate ->
                val st = capabilityReport?.sampleRateStatuses?.get(rate)
                if (st != null && !st.isSupported) rate else null
            }
            if (unsupportedRates.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                val disabledLabels = unsupportedRates.joinToString(", ") { it.shortLabel }
                val declaredList = capabilityReport?.declaredSampleRates ?: IntArray(0)
                val reasonText = if (declaredList.isNotEmpty()) {
                    val maxSupported = declaredList.maxOrNull() ?: 0
                    val maxLabel = if (maxSupported % 1000 == 0) "${maxSupported / 1000}kHz" else "${maxSupported}Hz"
                    "비활성 주파수($disabledLabels): 현재 마이크 지원 범위를 초과했습니다 (지원 최대: $maxLabel)."
                } else {
                    val firstReason = capabilityReport?.sampleRateStatuses?.get(unsupportedRates.first())?.reason
                        ?: "현재 장치/드라이버에서 지원하지 않습니다."
                    "비활성 주파수($disabledLabels): $firstReason"
                }
                Text(
                    text = reasonText,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(14.dp))

            // 2. WAV 전용 비트 깊이
            Text(
                text = "비트 깊이",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WavBitDepth.entries.forEach { depth ->
                    val isSelected = settings.wavBitDepth == depth
                    val status = capabilityReport?.bitDepthStatuses?.get(depth)
                    val isSupported = status?.isSupported ?: true
                    val desc = when {
                        !isSupported -> status.reason ?: "현재 장치에서 지원하지 않습니다."
                        depth == WavBitDepth.PCM_16 -> "표준 무손실 정수 PCM (기본값 · 최대 호환성)"
                        depth == WavBitDepth.PCM_24 -> status?.reason
                            ?: "고해상도 24bit 정수 PCM (3바이트 · ENCODING_PCM_24BIT_PACKED 우선)"
                        else -> status?.reason
                            ?: "IEEE 754 32bit 부동소수점 WAV (4바이트 · 넓은 다이내믹 레인지)"
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.primaryContainer
                            !isSupported -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (isSupported) 1f else 0.5f)
                            .clickable(enabled = isSupported) {
                                onSelectBitDepth(depth)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = depth.label,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                Text(
                                    text = desc,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    color = if (!isSupported) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            RadioButton(
                                selected = isSelected,
                                enabled = isSupported,
                                onClick = { onSelectBitDepth(depth) }
                            )
                        }
                    }
                }
            }

            // 설정 규격 vs 실제 오디오 입력 규격 / 호환성 안내
            Spacer(modifier = Modifier.height(14.dp))
            val comboStatus = capabilityReport?.selectedCombinationStatus
            val noticeText = when {
                isRecording && activeAudioSpec != null -> {
                    "설정 규격: ${activeAudioSpec.configuredSpecText}\n실제 입력 규격: ${activeAudioSpec.actualInputSpecText}" +
                        (activeAudioSpec.statusNote?.let { "\n$it" } ?: "")
                }
                comboStatus != null && !comboStatus.isSupported -> {
                    "미지원 규격 조합: ${comboStatus.reason ?: "하드웨어가 이 설정 조합을 지원하지 않습니다."}"
                }
                !capabilityReport?.hardwareSpecNotice.isNullOrBlank() -> {
                    capabilityReport.hardwareSpecNotice
                }
                else -> {
                    "설정된 규격(${settings.wavSampleRate.shortLabel} · ${settings.wavBitDepth.shortLabel} · ${if (effectiveChannels == 2) "스테레오" else "모노"})이 대상 장치 목록과 호환됩니다."
                }
            }

            if (noticeText.isNotBlank()) {
                val isWarning = (isRecording && activeAudioSpec?.isResampledOrConverted == true) ||
                    (comboStatus?.isSupported == false) ||
                    (capabilityReport?.isHardwareSpecExplicit == false)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isWarning) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (isWarning) Icons.Default.Info else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (isWarning) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = noticeText,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (isWarning) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(14.dp))

            // 3. 실시간 예상 녹음 용량 및 녹음 가능 시간 표시
            Text(
                text = "예상 녹음 용량 및 저장 가능 시간",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DeviceSpecRow("샘플링 주파수", "${settings.wavSampleRate.detailLabel} (${settings.wavSampleRate.shortLabel})")
                    DeviceSpecRow("비트 깊이", settings.wavBitDepth.label)
                    DeviceSpecRow("채널", if (effectiveChannels == 2) "스테레오 (2채널)" else "모노 (1채널)")
                    DeviceSpecRow("예상 비트레이트", WavSpecCalculator.formatBitrate(estimate.bitrateBps))
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    DeviceSpecRow("1분 예상 용량", WavSpecCalculator.formatByteSize(estimate.bytesPerMinute))
                    DeviceSpecRow("1시간 예상 용량", WavSpecCalculator.formatByteSize(estimate.bytesPerHour))
                    DeviceSpecRow("24시간 예상 용량", WavSpecCalculator.formatByteSize(estimate.bytesPer24Hours))
                    DeviceSpecRow(
                        "3.7GB 자동 파일 분할 주기",
                        "약 ${WavSpecCalculator.formatDurationKorean(estimate.splitIntervalSeconds)}"
                    )
                    DeviceSpecRow(
                        "현재 여유 공간 녹음 가능",
                        "${StorageSpaceHelper.formatBytes(estimate.availableSpaceBytes)} · 약 ${
                            WavSpecCalculator.formatDurationKorean(estimate.availableRecordableSeconds)
                        }"
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceSpecRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}
