package com.krdonon.wweather

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen 풍향계(데이터 기반) + 나침판/수평계(센서 기반) 화면.
 *
 * - 상단: 나가기 버튼
 * - 중앙: 확대된 풍향계 + 나침판(중앙 3D 수포 포함)
 * - 하단: 화면 켜짐 유지/해제 토글 버튼(기본 해제) + 닫기 버튼
 */
class WindCompassDialogFragment : DialogFragment(), SensorEventListener {

    private var windDeg: Float = Float.NaN
    private var isKeepScreenOn: Boolean = false

    private var sensorManager: SensorManager? = null
    private var rotationVector: Sensor? = null

    private var rootView: View? = null
    private var contentColumn: View? = null
    private var bottomBar: View? = null
    private var windVaneView: WindVaneView? = null
    private var compassView: CompassView? = null
    private var windValueText: TextView? = null
    private var compassValueText: TextView? = null
    private var compassLevelText: TextView? = null
    private var keepScreenButton: MaterialButton? = null

    private val rotMat = FloatArray(9)
    private val orient = FloatArray(3)
    private var smoothedHeading: Float = Float.NaN

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, R.style.Theme_Wweather_Forecast)
        windDeg = arguments?.getFloat(ARG_WIND_DEG, Float.NaN) ?: Float.NaN
        isKeepScreenOn = savedInstanceState?.getBoolean(STATE_KEEP_SCREEN_ON, false) ?: false
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val d = super.onCreateDialog(savedInstanceState)
        d.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setDimAmount(0f)
        }
        return d
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val v = inflater.inflate(R.layout.dialog_wind_compass, container, false)

        rootView = v.findViewById(R.id.windCompassRoot)
        contentColumn = v.findViewById(R.id.windCompassContentColumn)
        bottomBar = v.findViewById(R.id.windBottomActionBar)
        windVaneView = v.findViewById(R.id.windVaneView)
        compassView = v.findViewById(R.id.compassView)
        windValueText = v.findViewById(R.id.windValueText)
        compassValueText = v.findViewById(R.id.compassValueText)
        compassLevelText = v.findViewById(R.id.compassLevelText)
        keepScreenButton = v.findViewById(R.id.windKeepScreenButton)

        v.findViewById<View>(R.id.windTopExitButton).setOnClickListener {
            closeAndReleaseScreenLock()
        }
        v.findViewById<View>(R.id.windCloseButton).setOnClickListener {
            closeAndReleaseScreenLock()
        }
        keepScreenButton?.setOnClickListener {
            setKeepScreenOnEnabled(!isKeepScreenOn)
        }

        applyWindValue(windDeg)
        updateKeepScreenUi()

        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationVector = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

        if (rotationVector == null) {
            compassValueText?.text = getString(R.string.compass_sensor_none)
            compassLevelText?.visibility = View.GONE
        }

        return v
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { win ->
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            win.setBackgroundDrawable(
                ColorDrawable(ContextCompat.getColor(requireContext(), R.color.forecast_bg_screen))
            )
            val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            WindowCompat.setDecorFitsSystemWindows(win, false)
            WindowCompat.getInsetsController(win, win.decorView).apply {
                isAppearanceLightStatusBars = !isNight
                isAppearanceLightNavigationBars = !isNight
            }
            if (isKeepScreenOn) {
                win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        val root = rootView ?: return
        val bottom = bottomBar
        val baseBottomPad = bottom?.paddingBottom ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            root.setPadding(bars.left, bars.top, bars.right, 0)
            bottom?.setPadding(
                bottom.paddingLeft,
                bottom.paddingTop,
                bottom.paddingRight,
                baseBottomPad + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)

        val scroll = view?.findViewById<View>(R.id.dialogScrollView)
        val column = contentColumn
        if (scroll != null && column != null) {
            val maxWidthPx = (680 * resources.displayMetrics.density).roundToInt()
            column.post {
                val w = scroll.width.coerceAtMost(maxWidthPx)
                if (w > 0 && column.layoutParams.width != w) {
                    column.layoutParams = column.layoutParams.apply { width = w }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_KEEP_SCREEN_ON, isKeepScreenOn)
    }

    override fun onResume() {
        super.onResume()
        rotationVector?.let { s ->
            sensorManager?.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    override fun onDismiss(dialog: DialogInterface) {
        releaseKeepScreenOn()
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        releaseKeepScreenOn()
        super.onDestroyView()
        rootView = null
        contentColumn = null
        bottomBar = null
        windVaneView = null
        compassView = null
        windValueText = null
        compassValueText = null
        compassLevelText = null
        keepScreenButton = null
    }

    private fun setKeepScreenOnEnabled(enabled: Boolean) {
        isKeepScreenOn = enabled
        val win = dialog?.window
        if (enabled) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        updateKeepScreenUi()
    }

    private fun releaseKeepScreenOn() {
        isKeepScreenOn = false
        dialog?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        keepScreenButton?.let { updateKeepScreenUi() }
    }

    private fun closeAndReleaseScreenLock() {
        releaseKeepScreenOn()
        dismissAllowingStateLoss()
    }

    private fun updateKeepScreenUi() {
        val btn = keepScreenButton ?: return
        val ctx = context ?: return
        if (isKeepScreenOn) {
            btn.setText(R.string.keep_screen_on_disable)
            btn.contentDescription = getString(R.string.keep_screen_on_desc_on)
            btn.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.brand_blue)
            )
            btn.setTextColor(ContextCompat.getColor(ctx, R.color.white))
            btn.strokeWidth = 0
            btn.alpha = 1f
        } else {
            btn.setText(R.string.keep_screen_on_enable)
            btn.contentDescription = getString(R.string.keep_screen_on_desc_off)
            btn.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.forecast_bg_subtle)
            )
            btn.setTextColor(ContextCompat.getColor(ctx, R.color.forecast_text_muted))
            btn.strokeWidth = (1f * resources.displayMetrics.density).roundToInt()
            btn.strokeColor = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.forecast_border_card)
            )
            btn.alpha = 0.88f
        }
    }

    @Suppress("unused")
    fun updateWindDirection(newWindDeg: Float) {
        windDeg = newWindDeg
        if (isAdded) {
            applyWindValue(newWindDeg)
        }
    }

    private fun applyWindValue(deg: Float) {
        windVaneView?.windDirectionDeg = deg
        windValueText?.text = if (deg.isNaN()) {
            getString(R.string.wind_from_na)
        } else {
            val nd = normalizeDeg(deg)
            val num = String.format(Locale.getDefault(), "%.1f", nd)
            getString(R.string.wind_from_format, num, directionKo8(nd))
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return

        SensorManager.getRotationMatrixFromVector(rotMat, event.values)
        val remapped = FloatArray(9)
        // Do NOT use Context.display / Context#getDisplay (API 30+). View.display works on API 17+.
        val rotation = view?.display?.rotation ?: android.view.Surface.ROTATION_0
        val (axisX, axisY) = when (rotation) {
            android.view.Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            android.view.Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            android.view.Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(rotMat, axisX, axisY, remapped)

        SensorManager.getOrientation(remapped, orient)

        // orient[0] = azimuth(rad). -pi..pi. 0 = north.
        val azimuthDeg = Math.toDegrees(orient[0].toDouble()).toFloat()
        val rawHeading = normalizeDeg(azimuthDeg)

        val heading = if (smoothedHeading.isNaN()) {
            rawHeading
        } else {
            var delta = rawHeading - smoothedHeading
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            normalizeDeg(smoothedHeading + delta * 0.22f)
        }
        smoothedHeading = heading

        compassView?.headingDeg = heading
        compassValueText?.text =
            getString(R.string.compass_heading_format, heading.roundToInt(), directionKo8(heading))

        // Bullseye spirit level physics from remapped world-up vector (row 2 of remapped matrix)
        val upX = remapped[6]
        val upY = remapped[7]
        val upZ = remapped[8]
        val horizMag = kotlin.math.hypot(upX, upY)
        val tiltRad = kotlin.math.atan2(horizMag.toDouble(), upZ.toDouble())
        val tiltDeg = Math.toDegrees(tiltRad).toFloat().coerceIn(0f, 180f)

        val maxTiltAngleDeg = 18f
        val normFraction = (tiltDeg / maxTiltAngleDeg).coerceIn(0f, 1f)
        val normX = if (horizMag > 1e-4f) (upX / horizMag) * normFraction else 0f
        val normY = if (horizMag > 1e-4f) (-upY / horizMag) * normFraction else 0f

        compassView?.setLevelTilt(normX, normY, tiltDeg)

        compassLevelText?.let { tv ->
            val isLevel = tiltDeg <= 1.5f
            tv.text = getString(
                if (isLevel) R.string.compass_level_ok else R.string.compass_level_tilt,
                tiltDeg
            )
            tv.setTextColor(
                if (isLevel) {
                    0xFF10B981.toInt()
                } else {
                    ContextCompat.getColor(
                        requireContext(),
                        R.color.forecast_text_secondary
                    )
                }
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // 필요 시 정확도 안내 표시 가능
    }

    private fun directionKo8(deg: Float): String {
        val d = normalizeDeg(deg)
        val isEnglish =
            resources.configuration.locales[0]?.language?.equals("en", ignoreCase = true) == true
        val names = if (isEnglish) {
            arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        } else {
            arrayOf("북", "북동", "동", "남동", "남", "남서", "서", "북서")
        }
        val idx = (((d + 22.5f) % 360f) / 45f).toInt().coerceIn(0, 7)
        return names[idx]
    }

    private fun normalizeDeg(deg: Float): Float {
        var d = deg % 360f
        if (d < 0f) d += 360f
        return d
    }

    companion object {
        private const val ARG_WIND_DEG = "windDeg"
        private const val STATE_KEEP_SCREEN_ON = "state_keep_screen_on"

        fun newInstance(windDeg: Float): WindCompassDialogFragment {
            return WindCompassDialogFragment().apply {
                arguments = Bundle().apply {
                    putFloat(ARG_WIND_DEG, windDeg)
                }
            }
        }
    }
}
