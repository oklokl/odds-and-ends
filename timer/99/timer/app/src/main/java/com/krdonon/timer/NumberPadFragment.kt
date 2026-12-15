package com.krdonon.timer

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max

class NumberPadFragment : Fragment() {

    private var isExtraMode: Boolean = false
    private var padMode: Int = MODE_MAIN

    private lateinit var presetCreateHeader: View
    private lateinit var presetNameInput: EditText

    private lateinit var inputTimeText: TextView
    private lateinit var nowOnPadText: TextView
    private lateinit var btnTomorrow: Button
    private lateinit var btnAmPm: Button

    private lateinit var padUnitRow: View
    private lateinit var lblH: TextView
    private lateinit var lblM: TextView
    private lateinit var lblS: TextView
    private lateinit var lblMS: TextView

    // 0=시, 1=분, 2=초, 3=천분(밀리초 3자리)
    private var selected = 1 // 기본: '분'
    private val lens = intArrayOf(2, 2, 2, 3)
    private val digits = arrayOf(
        CharArray(2) { '0' }, // 시
        CharArray(2) { '0' }, // 분
        CharArray(2) { '0' }, // 초
        CharArray(3) { '0' }  // 천분(밀리초)
    )
    private val cursors = intArrayOf(0, 0, 0, 0)

    private var isTomorrow = false
    private var isAm = true
    private var ampmSelected = false

    // 기본 색(라벨/숫자 복원용)
    private var labelDefaultColor: Int = Color.DKGRAY
    private var numberDefaultColor: Int = Color.DKGRAY
    private var highlightColor: Int = Color.RED

    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    private val nowCal: Calendar = Calendar.getInstance()
    private var nowBaseWallTimeMs: Long = 0L
    private var nowBaseElapsedTimeMs: Long = 0L

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        isExtraMode = arguments?.getBoolean(ARG_IS_EXTRA_MODE, false) == true
        padMode = arguments?.getInt(ARG_MODE, if (isExtraMode) MODE_EXTRA else MODE_MAIN) ?: MODE_MAIN
        val v = inflater.inflate(R.layout.fragment_number_pad, container, false)

        presetCreateHeader = v.findViewById(R.id.presetCreateHeader)
        presetNameInput = v.findViewById(R.id.presetNameInput)

        inputTimeText = v.findViewById(R.id.inputTimeText)
        nowOnPadText  = v.findViewById(R.id.nowOnPadText)
        btnTomorrow   = v.findViewById(R.id.btnTomorrow)
        btnAmPm       = v.findViewById(R.id.btnAmPm)

        padUnitRow = v.findViewById(R.id.padUnitRow)
        lblH  = v.findViewById(R.id.lblH)
        lblM  = v.findViewById(R.id.lblM)
        lblS  = v.findViewById(R.id.lblS)
        lblMS = v.findViewById(R.id.lblMS)

        TimeUnitLabelAligner.attach(
            digitTextView = inputTimeText,
            labelRow = padUnitRow,
            lblH = lblH,
            lblM = lblM,
            lblS = lblS,
            lblMS = lblMS,
        )

        // 현재 테마 기준 기본 색 기록
        labelDefaultColor = lblH.currentTextColor
        numberDefaultColor = inputTimeText.currentTextColor
        highlightColor = AppThemePrefs.resolveColor(requireContext(), R.attr.appDanger)

        when (padMode) {
            MODE_EXTRA -> {
                // 보조 타이머도 메인과 동일하게 절대 시각(내일/오전·오후) 입력을 허용한다.
                // UI 크기는 그대로 두고 완료 버튼만 "추가"로 바꾼다.
                v.findViewById<Button>(R.id.btnNext).text = getString(R.string.btn_add)
            }
            MODE_CUSTOM_PRESET -> {
                presetCreateHeader.visibility = View.VISIBLE
                v.findViewById<Button>(R.id.btnNext).text = getString(R.string.btn_next)
            }
        }

        // 라벨 클릭 → 블록 선택
        lblH.setOnClickListener { select(0) }
        lblM.setOnClickListener { select(1) }
        lblS.setOnClickListener { select(2) }
        lblMS.setOnClickListener { select(3) }

        // 내일 토글
        btnTomorrow.setOnClickListener {
            isTomorrow = !isTomorrow
            btnTomorrow.text = if (isTomorrow)
                getString(R.string.label_tomorrow_checked)
            else
                getString(R.string.label_tomorrow)
        }

        // 오전/오후 토글
        btnAmPm.setOnClickListener {
            ampmSelected = true
            isAm = !isAm
            btnAmPm.text = if (isAm) getString(R.string.label_am) else getString(R.string.label_pm)
            btnAmPm.setTextColor(highlightColor)
        }

        // 숫자 버튼
        val ids = listOf(
            R.id.btn0, R.id.btn1, R.id.btn2, R.id.btn3, R.id.btn4,
            R.id.btn5, R.id.btn6, R.id.btn7, R.id.btn8, R.id.btn9
        )
        for (id in ids) {
            v.findViewById<Button>(id).setOnClickListener { b ->
                val d = (b as Button).text.first()
                putDigit(d)
            }
        }

        bindPreset(v, R.id.btnPreset5, 5)
        bindPreset(v, R.id.btnPreset10, 10)
        bindPreset(v, R.id.btnPreset20, 20)
        bindPreset(v, R.id.btnPreset30, 30)
        bindPreset(v, R.id.btnPreset40, 40)
        bindPreset(v, R.id.btnPreset50, 50)

        // 지우기 / 다음 / 나가기
        v.findViewById<View>(R.id.btnExitNumberPad).setOnClickListener {
            if (isAdded && parentFragmentManager.backStackEntryCount > 0) {
                parentFragmentManager.popBackStack()
            }
        }
        v.findViewById<Button>(R.id.btnDelete).setOnClickListener { clearCurrentBlock() }
        v.findViewById<Button>(R.id.btnNext).setOnClickListener { finishAndReturn() }

        // 상단 현재 시각: wall clock을 elapsedRealtime에 고정해 부드럽게 갱신
        // 기존 100ms 폴링은 밀리초 3자리가 끊겨 보이고 특정 자리 숫자가 늦게 변하는 듯한 인상을 준다.
        syncNowClockBase()
        ticker = object : Runnable {
            override fun run() {
                if (!isResumed || isHidden) return
                updateNowOnPad()
                handler.postDelayed(this, 16L)
            }
        }

        refreshPreview()
        select(selected) // 초기 선택 반영(라벨/숫자 즉시 빨강)
        return v
    }

    /** 블록 선택: 라벨만 빨강+볼드, 나머지는 원래색; 숫자도 즉시 갱신 */
    private fun select(idx: Int) {
        selected = idx
        // 사용자가 블록을 다시 선택해 수정할 때, 항상 "앞자리부터" 입력되도록 커서를 처음으로 되돌림
        cursors[selected] = 0
        updateLabelColors()
        refreshPreview() // 선택과 동시에 숫자 색 반영
    }

    private fun updateLabelColors() {
        fun normal(tv: TextView) {
            tv.setTextColor(labelDefaultColor)
            tv.setTypeface(null, Typeface.NORMAL)
        }
        fun picked(tv: TextView) {
            tv.setTextColor(highlightColor)
            tv.setTypeface(null, Typeface.BOLD)
        }

        // 모두 기본으로
        normal(lblH); normal(lblM); normal(lblS); normal(lblMS)
        // 선택만 빨강
        when (selected) {
            0 -> picked(lblH)
            1 -> picked(lblM)
            2 -> picked(lblS)
            3 -> picked(lblMS)
        }
    }

    /** 숫자 입력 */
    private fun putDigit(ch: Char) {
        val len = lens[selected]
        val cur = cursors[selected]
        digits[selected][cur] = ch
        val next = cur + 1

        // 기존 구현은 마지막 자리에서 커서가 고정되어 "앞자리"가 수정 불가해지는 문제가 있었음.
        // 개선: 자리 수를 다 채우면 커서를 0으로 되돌리고(=앞자리부터 다시),
        //      시/분/초 입력 완료 시에는 다음 블록으로 자동 이동.
        if (next >= len) {
            cursors[selected] = 0
            if (selected < 3) {
                select(selected + 1) // select() 안에서 refreshPreview()까지 수행
                return
            }
        } else {
            cursors[selected] = next
        }
        refreshPreview()
    }

    /** 현재 블록 초기화 */
    private fun clearCurrentBlock() {
        for (i in digits[selected].indices) digits[selected][i] = '0'
        cursors[selected] = 0
        refreshPreview()
    }

    /** 미리보기: 선택된 숫자 블록만 빨강 */
    private fun refreshPreview() {
        val rawH = String(digits[0]).toInt().coerceIn(0, 99)
        val hh  = if (isTomorrow || ampmSelected) rawH.coerceIn(0, 23) else rawH
        val mm  = String(digits[1]).toInt().coerceIn(0, 59)
        val ss  = String(digits[2]).toInt().coerceIn(0, 59)
        val mmm = String(digits[3]).toInt().coerceIn(0, 999)

        val text = String.format(Locale.getDefault(), "%02d:%02d:%02d.%03d", hh, mm, ss, mmm)
        val sp = SpannableString(text)

        fun span(start: Int, end: Int, idx: Int) {
            sp.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) { select(idx) }
                override fun updateDrawState(ds: android.text.TextPaint) {
                    ds.isUnderlineText = false
                    ds.isFakeBoldText = (selected == idx)
                    ds.color = if (selected == idx) highlightColor else numberDefaultColor
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        span(0, 2, 0)   // HH
        span(3, 5, 1)   // MM
        span(6, 8, 2)   // SS
        span(9, 12, 3)  // MMM

        inputTimeText.text = sp
        inputTimeText.movementMethod = LinkMovementMethod.getInstance()
        inputTimeText.highlightColor = 0x00000000
        inputTimeText.post {
            if (isAdded && view != null) {
                TimeUnitLabelAligner.alignNow(inputTimeText, padUnitRow, lblH, lblM, lblS, lblMS)
            }
        }
    }

    private fun bindPreset(root: View, buttonId: Int, minutes: Int) {
        root.findViewById<Button>(buttonId).setOnClickListener {
            applyDurationPreset(minutes)
        }
    }

    private fun applyDurationPreset(minutes: Int) {
        isTomorrow = false
        ampmSelected = false
        isAm = true
        btnTomorrow.text = getString(R.string.label_tomorrow)
        btnAmPm.text = getString(R.string.label_am)
        btnAmPm.setTextColor(labelDefaultColor)

        val totalSeconds = minutes * 60
        val hours = totalSeconds / 3600
        val mins = (totalSeconds % 3600) / 60
        val secs = totalSeconds % 60

        val hText = String.format(Locale.getDefault(), "%02d", hours)
        val mText = String.format(Locale.getDefault(), "%02d", mins)
        val sText = String.format(Locale.getDefault(), "%02d", secs)

        digits[0][0] = hText[0]
        digits[0][1] = hText[1]
        digits[1][0] = mText[0]
        digits[1][1] = mText[1]
        digits[2][0] = sText[0]
        digits[2][1] = sText[1]
        digits[3][0] = '0'
        digits[3][1] = '0'
        digits[3][2] = '0'
        cursors.fill(0)
        selected = 1
        updateLabelColors()
        refreshPreview()
    }

    /** 상단 현재 시간 */
    private fun updateNowOnPad() {
        val estimatedWallTime = nowBaseWallTimeMs + (SystemClock.elapsedRealtime() - nowBaseElapsedTimeMs)
        nowCal.timeInMillis = estimatedWallTime
        val ampm = if (nowCal.get(Calendar.AM_PM) == Calendar.AM)
            getString(R.string.label_am) else getString(R.string.label_pm)
        val h   = nowCal.get(Calendar.HOUR)
        val m   = nowCal.get(Calendar.MINUTE)
        val s   = nowCal.get(Calendar.SECOND)
        val ms = nowCal.get(Calendar.MILLISECOND)
        nowOnPadText.text = getString(R.string.now_time_format, h, m, s, ms, ampm)

        // wall clock과의 오차가 누적되지 않도록 주기적으로 기준점을 재동기화
        if (kotlin.math.abs(System.currentTimeMillis() - estimatedWallTime) >= 250L) {
            syncNowClockBase()
        }
    }

    private fun syncNowClockBase() {
        nowBaseWallTimeMs = System.currentTimeMillis()
        nowBaseElapsedTimeMs = SystemClock.elapsedRealtime()
    }

    /** 입력 완료 → TimerFragment로 전달 */
    private fun finishAndReturn() {
        val rawH = String(digits[0]).toInt().coerceIn(0, 99)
        val m    = String(digits[1]).toInt().coerceIn(0, 59)
        val s    = String(digits[2]).toInt().coerceIn(0, 59)
        val ms   = String(digits[3]).toInt().coerceIn(0, 999)

        val clockMode = (isTomorrow || ampmSelected)
        var h = if (clockMode) rawH.coerceIn(0, 23) else rawH

        // 오전/오후 보정(시간 지정 모드에서만)
        if (clockMode) {
            if (h in 1..11 && !isAm) h += 12
            if (h == 12 && isAm) h = 0
            if (h == 12 && !isAm) h = 12
        }

        val bundle = Bundle()
        val now = Calendar.getInstance()

        if (padMode == MODE_CUSTOM_PRESET) {
            val presetName = presetNameInput.text?.toString()?.trim().orEmpty()
            if (isTomorrow || ampmSelected) {
                bundle.putBoolean(EXTRA_IS_CLOCK_TARGET, true)
                bundle.putInt(EXTRA_TARGET_HOUR_24, h)
                bundle.putInt(EXTRA_TARGET_MINUTE, m)
                bundle.putBoolean(EXTRA_IS_TOMORROW, isTomorrow)
            } else {
                val duration =
                    TimeUnit.HOURS.toMillis(h.toLong()) +
                            TimeUnit.MINUTES.toMillis(m.toLong()) +
                            TimeUnit.SECONDS.toMillis(s.toLong()) +
                            ms.toLong()
                if (duration <= 0L) {
                    Toast.makeText(requireContext(), getString(R.string.toast_min_one_second), Toast.LENGTH_SHORT).show()
                    return
                }
                bundle.putLong("duration", max(0L, duration))
            }
            bundle.putString(EXTRA_PRESET_NAME, presetName)
            bundle.putInt(ARG_MODE, MODE_CUSTOM_PRESET)
            bundle.putBoolean(ARG_IS_EXTRA_MODE, false)
            parentFragmentManager.setFragmentResult(RESULT_KEY, bundle)
            parentFragmentManager.popBackStack()
            return
        }

        if (isTomorrow) {
            val target = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, h)
                set(Calendar.MINUTE, m)
                // 시각 지정 모드는 UI가 사실상 시/분 예약으로 동작하므로 초/밀리초를 버린다.
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            AppLog.d(requireContext(), "NumberPad", "result tomorrow targetAt=${target.timeInMillis} h=$h m=$m rawS=$s rawMs=$ms")
            bundle.putLong("targetAt", target.timeInMillis)

        } else if (ampmSelected) {
            val target = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, h)
                set(Calendar.MINUTE, m)
                // 오전/오후 시각 지정도 절대 시각으로 넘기고 초/밀리초는 0으로 고정한다.
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (target.before(now)) target.add(Calendar.DAY_OF_YEAR, 1)
            AppLog.d(requireContext(), "NumberPad", "result ampm targetAt=${target.timeInMillis} h=$h m=$m rawS=$s rawMs=$ms")
            bundle.putLong("targetAt", target.timeInMillis)

        } else {
            val duration =
                TimeUnit.HOURS.toMillis(h.toLong()) +
                        TimeUnit.MINUTES.toMillis(m.toLong()) +
                        TimeUnit.SECONDS.toMillis(s.toLong()) +
                        ms.toLong()
            AppLog.d(requireContext(), "NumberPad", "result duration durationMs=${max(0L, duration)} h=$h m=$m s=$s ms=$ms")
            bundle.putLong("duration", max(0L, duration))
        }

        bundle.putInt(ARG_MODE, padMode)
        bundle.putBoolean(ARG_IS_EXTRA_MODE, isExtraMode)
        parentFragmentManager.setFragmentResult(RESULT_KEY, bundle)
        parentFragmentManager.popBackStack()
    }


    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            syncNowClockBase()
            ticker?.let {
                handler.removeCallbacks(it)
                handler.post(it)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        ticker?.let(handler::removeCallbacks)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            ticker?.let(handler::removeCallbacks)
        } else if (isResumed) {
            syncNowClockBase()
            ticker?.let {
                handler.removeCallbacks(it)
                handler.post(it)
            }
        }
    }

    companion object {
        const val RESULT_KEY = "numberPadResult"
        const val ARG_IS_EXTRA_MODE = "is_extra_mode"
        const val ARG_MODE = "pad_mode"
        const val EXTRA_PRESET_NAME = "preset_name"
        const val EXTRA_IS_CLOCK_TARGET = "is_clock_target"
        const val EXTRA_TARGET_HOUR_24 = "target_hour_24"
        const val EXTRA_TARGET_MINUTE = "target_minute"
        const val EXTRA_IS_TOMORROW = "is_tomorrow"

        const val MODE_MAIN = 0
        const val MODE_EXTRA = 1
        const val MODE_CUSTOM_PRESET = 2

        fun newInstance(isExtraMode: Boolean = false): NumberPadFragment =
            newInstance(if (isExtraMode) MODE_EXTRA else MODE_MAIN)

        fun newInstance(mode: Int): NumberPadFragment {
            return NumberPadFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_MODE, mode)
                    putBoolean(ARG_IS_EXTRA_MODE, mode == MODE_EXTRA)
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        ticker?.let { handler.removeCallbacks(it) }
    }
}