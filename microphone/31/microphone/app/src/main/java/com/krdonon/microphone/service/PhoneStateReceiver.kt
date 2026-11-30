package com.krdonon.microphone.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

class PhoneStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        val isRecording = RecordingStateManager.isRecording.value
        val isPaused = RecordingStateManager.isPaused.value
        if (!isRecording || isPaused) return

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                // '녹음 중 전화 차단'이 활성화되어 있으면 RecordingService가 전화를 자동 거절하므로
                // 녹음을 일시정지하지 않고 계속 유지한다.
                if (!RecordingStateManager.isCallBlockingActive.value) {
                    val pauseIntent = Intent(context, RecordingService::class.java).apply {
                        action = RecordingService.ACTION_PAUSE_RECORDING
                    }
                    context?.startService(pauseIntent)
                }
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                // 실제로 통화가 연결된 경우(차단 비활성 또는 사용자 수동 수신)에만 녹음 일시정지
                val pauseIntent = Intent(context, RecordingService::class.java).apply {
                    action = RecordingService.ACTION_PAUSE_RECORDING
                }
                context?.startService(pauseIntent)
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                // 사용자가 수동으로 재개하도록 유지
            }
        }
    }
}
