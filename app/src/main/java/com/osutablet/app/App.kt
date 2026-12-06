package com.osutablet.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Cfg.init(this)
        Hid.init(this)
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

/** 저장되는 설정. */
object Cfg {
    private lateinit var prefs: SharedPreferences
    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("tablet", Context.MODE_PRIVATE) }

    private fun int(key: String, def: Int, min: Int, max: Int) = prefs.getInt(key, def).coerceIn(min, max)
    private fun put(key: String, v: Int) = prefs.edit().putInt(key, v).apply()
    private fun put(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()

    /** 타블릿 영역 크기(%): 가운데 판에서 실제로 쓰는 부분. 작을수록 손을 조금만 움직여도 커서가 많이 간다. */
    var areaSize: Int get() = int("areaSize", 90, 30, 100); set(v) = put("areaSize", v)
    /** 영역 위치(%): 0 = 왼쪽/위, 50 = 가운데, 100 = 오른쪽/아래. */
    var areaX: Int get() = int("areaX", 50, 0, 100); set(v) = put("areaX", v)
    var areaY: Int get() = int("areaY", 50, 0, 100); set(v) = put("areaY", v)
    /** 영역 비율(Aspect 의 번호). PC 모니터 비율과 맞추면 원이 찌그러지지 않는다. */
    var aspect: Int get() = int("aspect", 1, 0, Aspect.names.size - 1); set(v) = put("aspect", v)
    /** 손떨림 보정(%). 0 이면 지연 없음. */
    var smoothing: Int get() = int("smoothing", 0, 0, 80); set(v) = put("smoothing", v)

    var k1: Int get() = prefs.getInt("k1", Keys.Z); set(v) = put("k1", v)
    var k2: Int get() = prefs.getInt("k2", Keys.X); set(v) = put("k2", v)
    /** 버튼 폭(dp). */
    var buttonSize: Int get() = int("buttonSize", 150, 90, 260); set(v) = put("buttonSize", v)
    /** 왼손잡이: K1·K2 를 오른쪽/왼쪽이 아니라 반대로. */
    var swap: Boolean get() = prefs.getBoolean("swap", false); set(v) = put("swap", v)
    /** 타블릿 영역을 누를 때(TabletView.TOUCH_*): 0 커서만, 1 누르는 동안 K1, 2 터치 플레이. 예전 tapK1 설정을 이어받는다. */
    var touchMode: Int
        get() = int("touchMode", if (prefs.getBoolean("tapK1", false)) 1 else 0, 0, 2)
        set(v) = put("touchMode", v)
    var haptic: Boolean get() = prefs.getBoolean("haptic", true); set(v) = put("haptic", v)
    var trail: Boolean get() = prefs.getBoolean("trail", true); set(v) = put("trail", v)
    /** 실행 화면 오른쪽 위 ESC(일시정지) 버튼. */
    var escButton: Boolean get() = prefs.getBoolean("escButton", true); set(v) = put("escButton", v)

    /** Wi-Fi 로 PC 에 넣는 방식(수신 프로그램 13 이상): 0 펜(Windows Ink), 1 마우스 위치 + K1/K2 키. */
    var pcInput: Int get() = int("pcInput", 0, 0, 1); set(v) = put("pcInput", v)

    /** 커스텀 배치(배치 편집 화면에서 만든 것)를 쓸지. 끄면 위 설정으로 만든 기본 배치. */
    var customLayout: Boolean get() = prefs.getBoolean("customLayout", false); set(v) = put("customLayout", v)
    var layoutJson: String
        get() = prefs.getString("layoutJson", "") ?: ""
        set(v) { prefs.edit().putString("layoutJson", v).apply() }

    /** 블루투스로 PC 에 보일 장치 종류(Hid.POINTER_*). 기본은 펜 타블릿. */
    var pointerKind: Int get() = int("pointerKind", Hid.POINTER_PEN, 0, 1); set(v) = put("pointerKind", v)
    /** 연결 방식(Link.MODE_*). */
    var mode: Int get() = int("mode", Link.MODE_BT, 0, 1); set(v) = put("mode", v)
    var udpHost: String
        get() = prefs.getString("udpHost", "") ?: ""
        set(v) { prefs.edit().putString("udpHost", v.trim()).apply() }
    var udpPort: Int get() = int("udpPort", Udp.DEFAULT_PORT, 1, 65535); set(v) = put("udpPort", v)
    /** Wi-Fi 방식에서 위치를 픽셀로 바꿀 때 쓰는 PC 해상도. */
    var pcWidth: Int get() = int("pcWidth", 1920, 320, 16384); set(v) = put("pcWidth", v)
    var pcHeight: Int get() = int("pcHeight", 1080, 240, 16384); set(v) = put("pcHeight", v)
    /** 손가락을 댈 때마다 커서를 구석으로 밀어 기준을 다시 맞춤. */
    var resync: Boolean get() = prefs.getBoolean("resync", true); set(v) = put("resync", v)

    /** 켜져 있으면 앱을 켤 때 새 버전을 묻지 않고 바로 내려받아 설치한다(컨트롤 패드와 같음). */
    var autoUpdate: Boolean get() = prefs.getBoolean("autoUpdate", true); set(v) = put("autoUpdate", v)

    var btAddr: String?
        get() = prefs.getString("btAddr", null)
        set(v) { prefs.edit().putString("btAddr", v).apply() }

    fun reset() { prefs.edit().clear().apply() }
}

object Aspect {
    val names = listOf("판 전체", "16 : 9", "16 : 10", "4 : 3", "21 : 9")
    /** 0 이면 비율 고정 없음. */
    val ratios = floatArrayOf(0f, 16f / 9f, 16f / 10f, 4f / 3f, 21f / 9f)
}

/** K1/K2 에 넣을 수 있는 입력. 양수는 HID 키보드 usage, 음수는 마우스 버튼. */
object Keys {
    const val Z = 0x1D
    const val X = 0x1B
    const val ESC = 0x29
    const val MOUSE_LEFT = -1
    const val MOUSE_RIGHT = -2

    val choices: List<Pair<String, Int>> = buildList {
        add("Z" to Z); add("X" to X)
        for (ch in "CVASDFJKL") add(ch.toString() to (0x04 + (ch - 'A')))
        add("Space" to 0x2C)
        add("Shift" to 0xE1)
        add("마우스 왼쪽" to MOUSE_LEFT)
        add("마우스 오른쪽" to MOUSE_RIGHT)
    }

    /** 키 버튼에 넣을 수 있는 키 전체(컨트롤 패드 키 고르기처럼). */
    val all: List<Pair<String, Int>> = buildList {
        add("Esc" to ESC); add("` (빠른 재시작)" to 0x35); add("Space" to 0x2C); add("Enter" to 0x28); add("Tab" to 0x2B)
        add("Backspace" to 0x2A); add("Shift" to 0xE1); add("Ctrl" to 0xE0); add("Alt" to 0xE2)
        add("↑" to 0x52); add("↓" to 0x51); add("←" to 0x50); add("→" to 0x4F)
        for (ch in 'A'..'Z') add(ch.toString() to (0x04 + (ch - 'A')))
        for (n in 1..9) add(n.toString() to (0x1E + n - 1)); add("0" to 0x27)
        for (n in 1..12) add("F$n" to (0x3A + n - 1))
        add("-" to 0x2D); add("=" to 0x2E); add("[" to 0x2F); add("]" to 0x30); add(";" to 0x33); add("'" to 0x34)
        add("," to 0x36); add("." to 0x37); add("/" to 0x38)
        add("마우스 왼쪽" to MOUSE_LEFT); add("마우스 오른쪽" to MOUSE_RIGHT)
    }

    fun name(code: Int): String = (choices.firstOrNull { it.second == code } ?: all.firstOrNull { it.second == code })?.first ?: "?"
    fun short(code: Int): String = when (code) {
        MOUSE_LEFT -> "M1"; MOUSE_RIGHT -> "M2"; 0x35 -> "`"; else -> name(code)
    }
}

/** 컨트롤 패드의 기본 다크 테마와 같은 색. */
object Theme {
    const val BG = 0xFF14161A.toInt()
    const val CARD = 0xFF1E2128.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val ACCENT = 0xFF4FC3F7.toInt()
    const val K1 = 0xFFFF66AA.toInt()      // osu! 분홍
    const val K2 = 0xFF4FC3F7.toInt()
    const val OK = 0x9981C784.toInt()
    const val WAIT = 0xFFFFB74D.toInt()
    const val LINE = 0x26FFFFFF
    const val MUTED = 0x99FFFFFF.toInt()

    /** 색을 바탕(검정) 쪽으로 섞는다. 컨트롤 패드에서 눌리지 않은 버튼을 칠하는 방식. */
    fun shade(color: Int, f: Float): Int {
        fun ch(shift: Int) = (((color shr shift) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/** 컨트롤 패드 새 UI 모양: 둥근 카드, 납작한 버튼, 강조색. */
object Ui {
    const val SECTION = "ui-section"
    const val PRIMARY = "ui-primary"

    fun rounded(ctx: Context, fill: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill); cornerRadius = ctx.dpf(radiusDp.toFloat())
            if (stroke != 0) setStroke(ctx.dp(1), stroke)
        }

    private fun ripple(base: GradientDrawable) =
        RippleDrawable(ColorStateList.valueOf(Theme.ACCENT and 0x00FFFFFF or 0x44000000), base, null)

    fun restyle(view: View?) {
        if (view == null) return
        val ctx = view.context
        when (view) {
            is android.widget.Switch -> {
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                view.thumbTintList = ColorStateList(states, intArrayOf(Theme.ACCENT, 0xFFBDBDBD.toInt()))
                view.trackTintList = ColorStateList(states, intArrayOf(Theme.ACCENT and 0x00FFFFFF or 0x88000000.toInt(), Theme.LINE))
                view.setTextColor(Theme.TEXT)
            }
            is CheckBox, is RadioButton -> {
                view as CompoundButton
                view.buttonTintList = ColorStateList.valueOf(Theme.ACCENT)
                view.setTextColor(Theme.TEXT)
                view.minHeight = ctx.dp(40)
            }
            is Button -> {
                val primary = view.tag == PRIMARY
                view.isAllCaps = false
                view.stateListAnimator = null
                view.background = ripple(rounded(ctx, if (primary) Theme.ACCENT else Theme.CARD, 12, if (primary) 0 else Theme.LINE))
                view.setTextColor(if (primary) 0xFF0B1A24.toInt() else Theme.TEXT)
                view.minHeight = ctx.dp(42); view.minimumHeight = ctx.dp(42)
                view.minWidth = 0; view.minimumWidth = 0
                view.setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
                (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                    it.setMargins(ctx.dp(3), ctx.dp(3), ctx.dp(3), ctx.dp(3)); view.layoutParams = it
                }
            }
            is android.widget.EditText -> {
                view.background = rounded(ctx, Theme.BG, 12, Theme.LINE)
                view.setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
                view.setTextColor(Theme.TEXT)
                view.setHintTextColor(0x77FFFFFF)
            }
            is SeekBar -> {
                view.progressTintList = ColorStateList.valueOf(Theme.ACCENT)
                view.thumbTintList = ColorStateList.valueOf(Theme.ACCENT)
            }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) restyle(view.getChildAt(i))
    }

    fun header(ctx: Context, title: String, subtitle: String): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, ctx.dp(4))
        addView(TextView(ctx).apply {
            text = title; textSize = 26f; setTextColor(Theme.TEXT); typeface = Typeface.DEFAULT_BOLD
        })
        addView(TextView(ctx).apply { text = subtitle; textSize = 13f; setTextColor(Theme.MUTED) })
    }

    /** 묶음 제목(왼쪽에 강조색 막대). SectionedLayout 에 넣으면 새 카드가 열린다. */
    fun section(ctx: Context, title: String): TextView = TextView(ctx).apply {
        text = title; textSize = 13f; tag = SECTION
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Theme.ACCENT)
        setPadding(0, 0, 0, ctx.dp(6))
        val bar = rounded(ctx, Theme.ACCENT, 2).apply { setSize(ctx.dp(4), ctx.dp(14)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(bar, null, null, null)
        compoundDrawablePadding = ctx.dp(8)
    }

    fun note(ctx: Context, s: String): TextView = TextView(ctx).apply {
        text = s; textSize = 12.5f; setTextColor(Theme.MUTED); setLineSpacing(0f, 1.15f)
        setPadding(0, ctx.dp(2), 0, ctx.dp(6))
    }

    /** 이름 · 슬라이더 · 값 한 줄. */
    fun slider(ctx: Context, label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ctx.dp(4), 0, ctx.dp(4))
            addView(TextView(ctx).apply { text = label; textSize = 14f; setTextColor(Theme.TEXT) },
                LinearLayout.LayoutParams(ctx.dp(96), -2))
            val out = TextView(ctx).apply {
                text = fmt(value); textSize = 14f; setTextColor(Theme.TEXT); gravity = Gravity.END
            }
            addView(SeekBar(ctx).apply {
                this.max = max - min; progress = value - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                        out.text = fmt(p + min); if (fromUser) onChange(p + min)
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(out, LinearLayout.LayoutParams(ctx.dp(60), -2))
        }

    /** 여러 개 중 하나를 고르는 알약 줄(컨트롤 패드 설정 화면의 분류 탭 모양). */
    fun chips(ctx: Context, names: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, ctx.dp(4), 0, ctx.dp(4)) }
        val views = ArrayList<TextView>()
        fun paint(sel: Int) = views.forEachIndexed { i, v ->
            val on = i == sel
            v.background = rounded(ctx, if (on) Theme.ACCENT else Theme.CARD, 20, if (on) 0 else Theme.LINE)
            v.setTextColor(if (on) 0xFF0B1A24.toInt() else Theme.TEXT)
            v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        names.forEachIndexed { i, name ->
            val v = TextView(ctx).apply {
                text = name; textSize = 14f; gravity = Gravity.CENTER
                setPadding(ctx.dp(14), ctx.dp(8), ctx.dp(14), ctx.dp(8)); isClickable = true
                setOnClickListener { paint(i); onPick(i) }
            }
            views += v
            row.addView(v, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ctx.dp(8) })
        }
        paint(selected)
        return android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }
}

/** Ui.SECTION 제목이 올 때마다 둥근 카드를 하나 열고, 다음 제목까지를 그 카드에 담는다. */
class SectionedLayout(ctx: Context) : LinearLayout(ctx) {
    private var card: LinearLayout? = null

    init { orientation = VERTICAL }

    override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
        if (child.tag == Ui.SECTION) {
            val c = LinearLayout(context).apply {
                orientation = VERTICAL
                background = Ui.rounded(context, Theme.CARD, 20, Theme.LINE)
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(12))
            }
            super.addView(c, -1, LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
            c.addView(child)
            card = c
            return
        }
        val target = card
        if (target != null) target.addView(child, params) else super.addView(child, index, params)
    }
}
