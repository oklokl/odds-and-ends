package com.krdonon.microphone.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.krdonon.microphone.data.model.RecordingFile
import com.krdonon.microphone.ui.theme.MicrophoneTheme
import com.krdonon.microphone.utils.CleanupSizeComparison
import com.krdonon.microphone.utils.CleanupSizeUnit
import com.krdonon.microphone.utils.RecordingCleanupFilter
import com.krdonon.microphone.utils.RecordingCleanupHelper
import com.krdonon.microphone.utils.StorageSpaceHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

fun LazyListScope.recordingCleanupSectionItems(
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    customSizeInput: String,
    onCustomSizeInputChange: (String) -> Unit,
    selectedSizeUnit: CleanupSizeUnit,
    onSizeUnitChange: (CleanupSizeUnit) -> Unit,
    selectedSizeComparison: CleanupSizeComparison,
    onSizeComparisonChange: (CleanupSizeComparison) -> Unit,
    sizeInputError: String?,
    shortDurationMinutes: Int,
    onOpenDurationDial: () -> Unit,
    onScanCustomSize: () -> Unit,
    onScanLargeFiles: () -> Unit,
    onScanOldFiles: () -> Unit,
    onScanShortDuration: () -> Unit,
    hasExecutedScan: Boolean,
    activeFilter: RecordingCleanupFilter?,
    activeFilterLabel: String?,
    matchedRecordings: List<RecordingFile>,
    selectedIds: Set<String>,
    isBusy: Boolean,
    actionMessage: String?,
    onDismissActionMessage: () -> Unit,
    onClearResults: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onToggleItem: (String) -> Unit,
    onRequestDelete: () -> Unit,
    onRequestMove: () -> Unit,
    onRequestExportDownloads: () -> Unit
) {
    item(key = "recording_cleanup_header_card") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleExpand() },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderDelete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "녹음 파일 정리",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "용량·기간·길이 조건으로 녹음 파일을 찾아 선택 삭제·이동·다운로드",
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "접기" else "펼치기"
                    )
                }

                AnimatedVisibility(
                    visible = isExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column {
                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 1) 파일 용량 직접 입력 검사
                        Text(
                            text = "파일 용량으로 검사",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customSizeInput,
                                onValueChange = onCustomSizeInputChange,
                                label = {
                                    Text(
                                        text = "용량 입력",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                placeholder = { Text("예: 500") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            TactileActionPillButton(
                                text = "용량 찾기",
                                icon = Icons.Default.Search,
                                isSelected = activeFilter is RecordingCleanupFilter.CustomSize,
                                enabled = !isBusy,
                                onClick = onScanCustomSize,
                                modifier = Modifier.heightIn(min = 54.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CleanupSizeUnit.entries.forEach { unit ->
                                FilterChip(
                                    selected = selectedSizeUnit == unit,
                                    onClick = { onSizeUnitChange(unit) },
                                    label = { Text(unit.label, maxLines = 1) }
                                )
                            }
                            CleanupSizeComparison.entries.forEach { comp ->
                                FilterChip(
                                    selected = selectedSizeComparison == comp,
                                    onClick = { onSizeComparisonChange(comp) },
                                    label = { Text(comp.label, maxLines = 1) }
                                )
                            }
                        }

                        if (!sizeInputError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = sizeInputError,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(16.dp))

                        // 2) 대용량(2GB 이상) / 오래된 파일(한 달 이상)
                        Text(
                            text = "빠른 조건 검사",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TactileCleanupConditionButton(
                                title = "대용량 파일",
                                subtitle = "2GB 이상",
                                icon = Icons.Default.SdStorage,
                                isSelected = activeFilter is RecordingCleanupFilter.LargeFiles2Gb,
                                enabled = !isBusy,
                                onClick = onScanLargeFiles,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )

                            TactileCleanupConditionButton(
                                title = "오래된 파일",
                                subtitle = "한 달 이상",
                                icon = Icons.Default.History,
                                isSelected = activeFilter is RecordingCleanupFilter.OldFilesOneMonth,
                                enabled = !isBusy,
                                onClick = onScanOldFiles,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 3) 시간 기준 저용량(짧은 녹음) 파일 검사 + 다이얼 설정
                        val durationLabel = RecordingCleanupHelper.formatMinutesLabel(shortDurationMinutes)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TactileCleanupConditionButton(
                                title = "$durationLabel 저용량 파일",
                                subtitle = "$durationLabel 아래 파일 검사",
                                icon = Icons.Default.Timer,
                                isSelected = activeFilter is RecordingCleanupFilter.ShortDuration,
                                enabled = !isBusy,
                                onClick = onScanShortDuration,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )

                            TactileCleanupConditionButton(
                                title = "시간 설정",
                                subtitle = null,
                                icon = Icons.Default.Tune,
                                isSelected = false,
                                isOutlinedAction = true,
                                enabled = !isBusy,
                                onClick = onOpenDurationDial,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }

                        if (!actionMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = actionMessage,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = onDismissActionMessage,
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "닫기",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isExpanded && hasExecutedScan) {
        item(key = "recording_cleanup_results_toolbar") {
            val selectedCount = matchedRecordings.count { it.id in selectedIds }
            val allSelected = matchedRecordings.isNotEmpty() && selectedCount == matchedRecordings.size
            val selectedTotalBytes = matchedRecordings
                .filter { it.id in selectedIds }
                .sumOf { it.fileSize }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeFilterLabel ?: "검사 결과",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "검색된 파일 ${matchedRecordings.size}개",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = onClearResults) {
                            Text("결과 닫기")
                        }
                    }

                    if (matchedRecordings.isEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "조건에 해당하는 저장된 녹음 파일이 없습니다.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                        // 맨 위 전체 선택 체크박스
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleSelectAll() }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = allSelected,
                                onCheckedChange = { onToggleSelectAll() }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = "전체 선택 ($selectedCount / ${matchedRecordings.size}개)",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "선택된 용량: ${StorageSpaceHelper.formatBytes(selectedTotalBytes)}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 일괄 작업 버튼들 (선택 삭제 / 이동 / 다운로드)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = onRequestDelete,
                                enabled = selectedCount > 0 && !isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("삭제", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            FilledTonalButton(
                                onClick = onRequestMove,
                                enabled = selectedCount > 0 && !isBusy,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.DriveFileMove,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("이동", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            OutlinedButton(
                                onClick = onRequestExportDownloads,
                                enabled = selectedCount > 0 && !isBusy,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("다운로드", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        if (isBusy) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }

        items(
            items = matchedRecordings,
            key = { "cleanup_${it.id}" }
        ) { recording ->
            val checked = recording.id in selectedIds
            CleanupRecordingRow(
                recording = recording,
                checked = checked,
                onToggle = { onToggleItem(recording.id) }
            )
        }
    }
}

@Composable
private fun CleanupRecordingRow(
    recording: RecordingFile,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("yy.M.d a h:mm", Locale.KOREAN) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            .clickable { onToggle() },
        colors = CardDefaults.cardColors(
            containerColor = if (checked) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle() }
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = recording.fileName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${dateFormat.format(Date(recording.dateCreated))} · ${recording.category}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = recording.durationFormatted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = recording.fileSizeFormatted,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * 1분 ~ 24시간(1440분)까지 다이얼 회전 + 빠른 프리셋으로 선택할 수 있는 시간 설정 다이얼로그
 */
@Composable
fun DurationDialDialog(
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val presets = remember {
        listOf(10, 20, 60, 180, 360, 720, 1440)
    }

    // 다이얼 각도(0f..1f)와 분(1..1440)을 로그/구간 기반으로 매핑해 짧은 시간(10~60분)과 긴 시간(24시간) 모두 정밀하게 선택 가능
    fun minutesToFraction(minutes: Int): Float {
        val m = minutes.coerceIn(1, 1440)
        return if (m <= 60) {
            (m - 1) / 59f * 0.5f
        } else {
            0.5f + ((m - 60) / 1380f) * 0.5f
        }
    }

    fun fractionToMinutes(fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        return if (f <= 0.5f) {
            (1 + (f / 0.5f) * 59f).roundToInt().coerceIn(1, 60)
        } else {
            val raw = 60 + (((f - 0.5f) / 0.5f) * 1380f).roundToInt()
            // 60분 이상 구간에서는 10분 단위로 깔끔하게 스냅 (1440 포함)
            (((raw + 5) / 10) * 10).coerceIn(60, 1440)
        }
    }

    var selectedMinutes by remember { mutableIntStateOf(initialMinutes.coerceIn(1, 1440)) }
    val dialFraction = minutesToFraction(selectedMinutes)

    val primaryColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val thumbBorderColor = MaterialTheme.colorScheme.surface

    fun updateFromOffset(offset: Offset, size: Size) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val dx = offset.x - center.x
        val dy = offset.y - center.y
        // 12시 방향(top)을 0도로, 시계 방향 0..360도 계산
        var angleDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI) + 90.0
        if (angleDeg < 0.0) angleDeg += 360.0
        val fraction = (angleDeg / 360.0).toFloat().coerceIn(0f, 1f)
        selectedMinutes = fractionToMinutes(fraction)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("저용량 파일 시간 기준 설정") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "설정한 시간 이하의 짧은 녹음 파일을 검사합니다",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))

                // 원형 회전 다이얼
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(190.dp)
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    updateFromOffset(
                                        offset,
                                        Size(size.width.toFloat(), size.height.toFloat())
                                    )
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    updateFromOffset(
                                        change.position,
                                        Size(size.width.toFloat(), size.height.toFloat())
                                    )
                                }
                            }
                    ) {
                        val strokeWidth = 18.dp.toPx()
                        val radius = (size.minDimension - strokeWidth * 2f) / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val topLeft = Offset(center.x - radius, center.y - radius)
                        val arcSize = Size(radius * 2f, radius * 2f)

                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )

                        val sweep = (dialFraction * 360f).coerceAtLeast(4f)
                        drawArc(
                            color = primaryColor,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )

                        val theta = ((-90.0 + dialFraction * 360.0) * PI / 180.0)
                        val knobX = center.x + (radius * cos(theta)).toFloat()
                        val knobY = center.y + (radius * sin(theta)).toFloat()

                        drawCircle(
                            color = thumbBorderColor,
                            radius = 13.dp.toPx(),
                            center = Offset(knobX, knobY)
                        )
                        drawCircle(
                            color = primaryColor,
                            radius = 9.dp.toPx(),
                            center = Offset(knobX, knobY)
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = RecordingCleanupHelper.formatMinutesLabel(selectedMinutes),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "이하 검사",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 미세 조절 버튼
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            val step = if (selectedMinutes <= 60) 1 else 30
                            selectedMinutes = (selectedMinutes - step).coerceAtLeast(1)
                        }
                    ) {
                        Text(if (selectedMinutes <= 60) "-1분" else "-30분")
                    }
                    OutlinedButton(
                        onClick = {
                            val step = if (selectedMinutes < 60) 1 else 30
                            selectedMinutes = (selectedMinutes + step).coerceAtMost(1440)
                        }
                    ) {
                        Text(if (selectedMinutes < 60) "+1분" else "+30분")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 자주 쓰는 프리셋 칩
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    presets.forEach { presetMin ->
                        FilterChip(
                            selected = selectedMinutes == presetMin,
                            onClick = { selectedMinutes = presetMin },
                            label = { Text(RecordingCleanupHelper.formatMinutesLabel(presetMin), fontSize = 12.sp) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedMinutes) }) {
                Text("적용")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Composable
private fun TactileCleanupConditionButton(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    isSelected: Boolean = false,
    isOutlinedAction: Boolean = false,
    enabled: Boolean = true
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "conditionBtnScale"
    )
    val translateY by animateDpAsState(
        targetValue = if (isPressed) 1.5.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "conditionBtnOffset"
    )
    val elevation by animateDpAsState(
        targetValue = when {
            !enabled -> 0.dp
            isPressed -> 0.dp
            isSelected -> 5.dp
            else -> 2.dp
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "conditionBtnElevation"
    )

    val baseCardSurface = MaterialTheme.colorScheme.surfaceContainerLowest
    val softTintSurface = lerp(
        baseCardSurface,
        MaterialTheme.colorScheme.primaryContainer,
        0.22f
    )
    val pressedTintSurface = lerp(
        baseCardSurface,
        MaterialTheme.colorScheme.primaryContainer,
        0.48f
    )
    val selectedSurface = lerp(
        baseCardSurface,
        MaterialTheme.colorScheme.primaryContainer,
        0.65f
    )
    val disabledSurface = MaterialTheme.colorScheme.surfaceVariant

    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> disabledSurface
            isOutlinedAction && isPressed -> pressedTintSurface
            isOutlinedAction -> baseCardSurface
            isPressed && isSelected -> lerp(selectedSurface, MaterialTheme.colorScheme.primary, 0.10f)
            isPressed -> pressedTintSurface
            isSelected -> selectedSurface
            else -> softTintSurface
        },
        label = "conditionBtnContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            isOutlinedAction && isPressed -> MaterialTheme.colorScheme.primary
            isOutlinedAction -> MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
            isSelected -> MaterialTheme.colorScheme.primary
            isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        },
        label = "conditionBtnBorder"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            isOutlinedAction -> MaterialTheme.colorScheme.primary
            isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        },
        label = "conditionBtnContent"
    )
    val iconBadgeColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        },
        label = "conditionBtnIconBadge"
    )

    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = translateY.toPx()
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                onClick = onClick
            ),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = elevation,
        border = BorderStroke(
            width = if (isSelected || isOutlinedAction) 1.5.dp else 1.dp,
            color = borderColor
        )
    ) {
        val isCompact = LocalConfiguration.current.screenWidthDp < 360
        val badgeSize = if (isCompact) 30.dp else 36.dp
        val iconSize = if (isCompact) 17.dp else 20.dp
        val horizontalPadding = if (isCompact) 8.dp else 10.dp
        val badgeGap = if (isCompact) 7.dp else 10.dp
        val titleSize = if (isCompact) 12.sp else 13.sp
        val subtitleSize = if (isCompact) 10.5.sp else 11.5.sp
        val subtitleColor = if (isSelected) {
            contentColor.copy(alpha = 0.92f)
        } else {
            lerp(
                MaterialTheme.colorScheme.onSurface,
                MaterialTheme.colorScheme.onSurfaceVariant,
                0.45f
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 68.dp)
                .padding(horizontal = horizontalPadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start
        ) {
            Box(
                modifier = Modifier
                    .size(badgeSize)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBadgeColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        contentColor
                    },
                    modifier = Modifier.size(iconSize)
                )
            }
            Spacer(modifier = Modifier.width(badgeGap))
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = title,
                    fontSize = titleSize,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = subtitle,
                        fontSize = subtitleSize,
                        lineHeight = 14.sp,
                        color = subtitleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TactileActionPillButton(
    text: String,
    icon: ImageVector,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOutlined: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "pillBtnScale"
    )
    val translateY by animateDpAsState(
        targetValue = if (isPressed) 1.5.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "pillBtnOffset"
    )
    val elevation by animateDpAsState(
        targetValue = when {
            !enabled -> 0.dp
            isPressed -> 0.dp
            isOutlined -> 1.dp
            else -> 3.dp
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "pillBtnElevation"
    )
    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            isOutlined && isPressed -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            isOutlined -> MaterialTheme.colorScheme.surface
            isPressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
            isSelected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.primary
        },
        label = "pillBtnContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            isOutlined -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onPrimary
        },
        label = "pillBtnContent"
    )

    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = translateY.toPx()
            }
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                enabled = enabled,
                onClick = onClick
            ),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = elevation,
        border = if (isOutlined) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Preview(name = "Quick Condition Grid Light", widthDp = 412)
@Composable
private fun QuickConditionGridLightPreview() {
    MicrophoneTheme(darkTheme = false) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "빠른 조건 검사",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "대용량 파일",
                        subtitle = "2GB 이상",
                        icon = Icons.Default.SdStorage,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "오래된 파일",
                        subtitle = "한 달 이상",
                        icon = Icons.Default.History,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "10분 저용량 파일",
                        subtitle = "10분 아래 파일 검사",
                        icon = Icons.Default.Timer,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "시간 설정",
                        subtitle = null,
                        icon = Icons.Default.Tune,
                        isSelected = false,
                        isOutlinedAction = true,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Preview(name = "Quick Condition Grid Zoomed", widthDp = 320, fontScale = 1.8f)
@Composable
private fun QuickConditionGridZoomedPreview() {
    MicrophoneTheme(darkTheme = false) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "빠른 조건 검사",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "대용량 파일",
                        subtitle = "2GB 이상",
                        icon = Icons.Default.SdStorage,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "오래된 파일",
                        subtitle = "한 달 이상",
                        icon = Icons.Default.History,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "10분 저용량 파일",
                        subtitle = "10분 아래 파일 검사",
                        icon = Icons.Default.Timer,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "시간 설정",
                        subtitle = null,
                        icon = Icons.Default.Tune,
                        isSelected = false,
                        isOutlinedAction = true,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

@Preview(name = "Quick Condition Grid Dark", widthDp = 412)
@Composable
private fun QuickConditionGridDarkPreview() {
    MicrophoneTheme(darkTheme = true) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "빠른 조건 검사",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "대용량 파일",
                        subtitle = "2GB 이상",
                        icon = Icons.Default.SdStorage,
                        isSelected = true,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "오래된 파일",
                        subtitle = "한 달 이상",
                        icon = Icons.Default.History,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TactileCleanupConditionButton(
                        title = "10분 저용량 파일",
                        subtitle = "10분 아래 파일 검사",
                        icon = Icons.Default.Timer,
                        isSelected = false,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    TactileCleanupConditionButton(
                        title = "시간 설정",
                        subtitle = null,
                        icon = Icons.Default.Tune,
                        isSelected = false,
                        isOutlinedAction = true,
                        enabled = true,
                        onClick = {},
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}


