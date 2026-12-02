package com.krdonon.microphone.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.krdonon.microphone.service.FileOperationProgressState
import com.krdonon.microphone.service.FileOperationResult
import com.krdonon.microphone.service.FileOperationStatus
import com.krdonon.microphone.service.FileOperationType
import com.krdonon.microphone.service.ProgressDisplayMode
import com.krdonon.microphone.ui.theme.MicrophoneTheme
import com.krdonon.microphone.utils.StorageSpaceHelper
import java.util.Locale

/**
 * MP3 변환 진행률 팝업과 파일 작업 진행률 팝업이 공통으로 재사용하는
 * Material 3 둥근 모서리 다이얼로그 셸.
 */
@Composable
fun OperationProgressDialogShell(
    title: String,
    canCancel: Boolean = true,
    onCancel: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = { /* 작업 진행 중 임의 닫기 방지 */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        ),
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                content = content
            )
        },
        confirmButton = {},
        dismissButton = {
            if (canCancel) {
                TextButton(onClick = onCancel) {
                    Text(
                        text = "작업 취소",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    )
}

/**
 * 보라색 Material 3 가로형 진행률 게이지 (라이트/다크 테마 자동 대응).
 */
@Composable
fun OperationLinearProgressBar(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    LinearProgressIndicator(
        progress = { clamped },
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(5.dp)),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
        strokeCap = StrokeCap.Round
    )
}

@Composable
fun FileOperationProgressDialog(
    state: FileOperationProgressState,
    onCancel: () -> Unit
) {
    OperationProgressDialogShell(
        title = state.title,
        canCancel = state.canCancel,
        onCancel = onCancel
    ) {
        if (state.totalFileCount > 1) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                Text(
                    text = "처리 순서 ${state.currentFileIndex} / ${state.totalFileCount}개",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        if (state.currentFileName.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.AudioFile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = state.currentFileName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        when (state.displayMode) {
            ProgressDisplayMode.DETERMINATE_BYTES -> {
                OperationLinearProgressBar(progress = state.progressFraction)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${StorageSpaceHelper.formatBytes(state.processedBytes)} / ${StorageSpaceHelper.formatBytes(state.totalBytes)}",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "${state.progressPercent}%",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "전송 속도",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatTransferSpeed(state.speedBytesPerSec),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "예상 남은 시간",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatRemainingTime(state.estimatedRemainingMs),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                        )
                    }
                }

                if (state.totalFileCount > 1 && state.currentFileTotalBytes > 0L) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "현재 파일: ${StorageSpaceHelper.formatBytes(state.currentFileProcessedBytes)} / ${StorageSpaceHelper.formatBytes(state.currentFileTotalBytes)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                    )
                }
            }

            ProgressDisplayMode.INDETERMINATE -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        strokeWidth = 4.dp,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = state.statusMessage,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun FileOperationResultErrorDialog(
    result: FileOperationResult,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(
                text = result.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = result.message,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (result.failureDetails.isNotEmpty() &&
                    (result.status == FileOperationStatus.PARTIAL_SUCCESS || result.failureDetails.size > 1)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            result.failureDetails.take(3).forEach { detail ->
                                Text(
                                    text = "• $detail",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            if (result.failureDetails.size > 3) {
                                Text(
                                    text = "외 ${result.failureDetails.size - 3}건",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("확인")
            }
        }
    )
}

internal fun formatTransferSpeed(bytesPerSec: Double): String {
    if (!bytesPerSec.isFinite() || bytesPerSec <= 0.0) {
        return "측정 중..."
    }
    val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
    return if (mbPerSec >= 1.0) {
        String.format(Locale.US, "%.1f MB/s", mbPerSec)
    } else {
        String.format(Locale.US, "%.2f MB/s", mbPerSec)
    }
}

internal fun formatRemainingTime(remainingMs: Long?): String {
    if (remainingMs == null || remainingMs < 0L) {
        return "계산 중..."
    }
    val totalSeconds = (remainingMs + 500L) / 1000L
    if (totalSeconds <= 0L) {
        return "곧 완료"
    }
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> String.format(Locale.KOREAN, "약 %d시간 %d분", hours, minutes)
        minutes > 0L && seconds > 0L -> String.format(Locale.KOREAN, "약 %d분 %d초", minutes, seconds)
        minutes > 0L -> String.format(Locale.KOREAN, "약 %d분", minutes)
        else -> String.format(Locale.KOREAN, "약 %d초", seconds)
    }
}

@Preview(name = "Determinate Copy Light")
@Composable
private fun FileOperationProgressDeterminateLightPreview() {
    MicrophoneTheme(darkTheme = false) {
        FileOperationProgressDialog(
            state = FileOperationProgressState(
                operationId = "preview-1",
                type = FileOperationType.EXPORT_TO_DOWNLOADS,
                title = FileOperationType.EXPORT_TO_DOWNLOADS.defaultTitle,
                statusMessage = FileOperationType.EXPORT_TO_DOWNLOADS.defaultTitle,
                displayMode = ProgressDisplayMode.DETERMINATE_BYTES,
                currentFileName = "음성 261202_091333.wav",
                currentFileIndex = 2,
                totalFileCount = 4,
                processedBytes = 1_536L * 1024L * 1024L,
                totalBytes = 3_528L * 1024L * 1024L,
                currentFileProcessedBytes = 858L * 1024L * 1024L,
                currentFileTotalBytes = 2_000L * 1024L * 1024L,
                progressFraction = 0.435f,
                progressPercent = 43,
                speedBytesPerSec = 52.4 * 1024.0 * 1024.0,
                estimatedRemainingMs = 38_000L
            ),
            onCancel = {}
        )
    }
}

@Preview(name = "Determinate Copy Dark")
@Composable
private fun FileOperationProgressDeterminateDarkPreview() {
    MicrophoneTheme(darkTheme = true) {
        FileOperationProgressDialog(
            state = FileOperationProgressState(
                operationId = "preview-2",
                type = FileOperationType.MOVE_TO_MUSIC,
                title = FileOperationType.MOVE_TO_MUSIC.defaultTitle,
                statusMessage = FileOperationType.MOVE_TO_MUSIC.defaultTitle,
                displayMode = ProgressDisplayMode.DETERMINATE_BYTES,
                currentFileName = "음성 261202_091333_3.wav",
                currentFileIndex = 1,
                totalFileCount = 1,
                processedBytes = 512L * 1024L * 1024L,
                totalBytes = 858L * 1024L * 1024L,
                currentFileProcessedBytes = 512L * 1024L * 1024L,
                currentFileTotalBytes = 858L * 1024L * 1024L,
                progressFraction = 0.60f,
                progressPercent = 60,
                speedBytesPerSec = 41.2 * 1024.0 * 1024.0,
                estimatedRemainingMs = 8_000L
            ),
            onCancel = {}
        )
    }
}

@Preview(name = "Indeterminate Trash Light")
@Composable
private fun FileOperationProgressIndeterminatePreview() {
    MicrophoneTheme(darkTheme = false) {
        FileOperationProgressDialog(
            state = FileOperationProgressState(
                operationId = "preview-3",
                type = FileOperationType.EMPTY_TRASH,
                title = FileOperationType.EMPTY_TRASH.defaultTitle,
                statusMessage = "휴지통을 비우는 중입니다...",
                displayMode = ProgressDisplayMode.INDETERMINATE,
                currentFileName = "음성 261202_091333.wav",
                currentFileIndex = 3,
                totalFileCount = 7
            ),
            onCancel = {}
        )
    }
}
