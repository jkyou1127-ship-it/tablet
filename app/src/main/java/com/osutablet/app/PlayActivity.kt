package com.osutablet.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/** 실행 화면: 왼쪽 K1 · 가운데 타블릿 · 오른쪽 K2 (컨트롤 패드 실행 화면과 같은 모양). */
class PlayActivity : Activity() {
    private lateinit var view: TabletView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        view = TabletView(this)
        setContentView(view)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    override fun onResume() {
        super.onResume()
        Link.ensure()
        Link.setActive(true)
        view.start()
    }

    override fun onPause() {
        super.onPause()
        view.stop()       // 눌려 있던 키는 모두 뗀다(끼임 방지)
        Link.setActive(false)
    }
}

@SuppressLint("ViewConstructor")
class TabletView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density

    // 영역 (px)
    private val k1Rect = RectF()
    private val k2Rect = RectF()
    private val panel = RectF()
    private val area = RectF()
    private val escRect = RectF()
    private val touchRect = RectF()

    // 설정 (화면을 열 때 읽음)
    private var k1 = Cfg.k1
    private var k2 = Cfg.k2
    /** 타블릿 영역을 누를 때: 0 커서만, 1 누르는 동안 K1, 2 터치 플레이(손가락마다 클릭). */
    private var touchMode = Cfg.touchMode
    /** 터치 플레이: 영역 위 손가락 → 맡은 키(1 = K1, 2 = K2). 들어온 순서대로. */
    private val fingers = LinkedHashMap<Int, Int>()
    private var nextSlot = 1
    private var haptic = Cfg.haptic
    private var showTrail = Cfg.trail
    private var showEsc = Cfg.escButton
    private var smooth = Cfg.smoothing / 100f

    // 터치 상태: pointerId → 대상
    private val targets = HashMap<Int, Int>()
    private var penId = -1
    private var hasPos = false
    private var sx = 0.5f
    private var sy = 0.5f
    private var lastPressed: Set<Int> = emptySet()
    private var lastSent: Set<Int> = emptySet()
    private val counts = IntArray(3)

    // 커서 꼬리
    private val trailX = FloatArray(TRAIL)
    private val trailY = FloatArray(TRAIL)
    private val trailT = LongArray(TRAIL)
    private var trailHead = 0

    private var status = ""
    private var connected = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d }
    private val grid = Paint().apply { strokeWidth = 1f; color = 0x0FFFFFFF }

    init {
        setBackgroundColor(Theme.BG)
        isHapticFeedbackEnabled = true
    }

    private val statusTick = object : Runnable {
        override fun run() {
            Link.ensure()
            val s = Link.status()
            val c = Link.connected
            if (s != status || c != connected) { status = s; connected = c; invalidate() }
            postDelayed(this, 500)
        }
    }

    fun start() {
        k1 = Cfg.k1; k2 = Cfg.k2; touchMode = Cfg.touchMode; haptic = Cfg.haptic
        showTrail = Cfg.trail; showEsc = Cfg.escButton; smooth = Cfg.smoothing / 100f
        layoutParts(width, height)
        removeCallbacks(statusTick); post(statusTick)
    }

    fun stop() {
        removeCallbacks(statusTick)
        if (penId != -1) Link.penUp()
        targets.clear(); fingers.clear(); penId = -1
        lastPressed = emptySet()
        lastSent = emptySet()
        Link.releaseAll()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutParts(w, h)

    private fun layoutParts(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val m = 12 * d
        val top = 40 * d
        val col = (Cfg.buttonSize * d).coerceAtMost(w * 0.3f)
        val left = RectF(m, top, m + col, h - m)
        val right = RectF(w - m - col, top, w - m, h - m)
        if (Cfg.swap) { k1Rect.set(right); k2Rect.set(left) } else { k1Rect.set(left); k2Rect.set(right) }
        panel.set(left.right + m, top, right.left - m, h - m)

        // 패널 안의 타블릿 영역: 비율 맞춤 → 크기 → 위치
        val inset = 10 * d
        val pw = panel.width() - inset * 2
        val ph = panel.height() - inset * 2
        val ratio = Aspect.ratios[Cfg.aspect]
        var aw = pw
        var ah = ph
        if (ratio > 0f) {
            if (pw / ph > ratio) aw = ph * ratio else ah = pw / ratio
        }
        val k = Cfg.areaSize / 100f
        aw *= k; ah *= k
        val ax = panel.left + inset + (pw - aw) * Cfg.areaX / 100f
        val ay = panel.top + inset + (ph - ah) * Cfg.areaY / 100f
        area.set(ax, ay, ax + aw, ay + ah)

        escRect.set(w - m - 64 * d, 6 * d, w - m, 34 * d)
        touchRect.set(escRect.left - 10 * d - 92 * d, 6 * d, escRect.left - 10 * d, 34 * d)
        invalidate()
    }

    // ── 터치 ──

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i); val y = e.getY(i)
                val t = when {
                    showEsc && escRect.contains(x, y) -> T_ESC
                    touchRect.contains(x, y) -> T_TOGGLE
                    k1Rect.contains(x, y) -> T_K1
                    k2Rect.contains(x, y) -> T_K2
                    panel.contains(x, y) && (penId == -1 || touchMode == TOUCH_PLAY) -> T_PEN
                    else -> T_NONE
                }
                targets[id] = t
                if (t == T_TOGGLE) {
                    // 터치 플레이 켜고 끄기 (설정에 저장)
                    touchMode = if (touchMode == TOUCH_PLAY) TOUCH_HOVER else TOUCH_PLAY
                    Cfg.touchMode = touchMode
                    fingers.clear()
                }
                if (t == T_PEN) {
                    val first = penId == -1
                    penId = id
                    if (first) { hasPos = false; Link.penDown() }
                    // 새 손가락으로 커서를 옮긴 뒤 클릭해야 그 자리에 맞는다(보정 없이 바로 이동).
                    hasPos = hasPos && !(touchMode == TOUCH_PLAY)
                    pen(x, y)
                    if (touchMode == TOUCH_PLAY) {
                        // 비어 있는 키를 맡긴다. 둘 다 쓰는 중이면 번갈아 가며.
                        val used = fingers.values.toSet()
                        val slot = when {
                            1 !in used && 2 !in used -> nextSlot
                            1 !in used -> 1
                            2 !in used -> 2
                            else -> nextSlot
                        }
                        if (slot in used) fingers.entries.firstOrNull { it.value == slot }?.let { fingers.remove(it.key) }
                        fingers[id] = slot
                        nextSlot = if (slot == 1) 2 else 1
                        if (slot in used) update(force = true)   // 같은 키를 한 번 뗐다가 다시 눌러야 새 클릭이 된다
                    }
                }
                update()
            }
            MotionEvent.ACTION_MOVE -> {
                if (penId != -1) {
                    val i = e.findPointerIndex(penId)
                    if (i >= 0) pen(e.getX(i), e.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(e.actionIndex)
                targets.remove(id)
                fingers.remove(id)
                if (id == penId) {
                    // 터치 플레이에서 아직 다른 손가락이 영역에 있으면 커서는 그 손가락으로 넘긴다.
                    val next = fingers.keys.lastOrNull()
                    if (next != null) {
                        penId = next
                        val i = e.findPointerIndex(next)
                        if (i >= 0) { hasPos = false; pen(e.getX(i), e.getY(i)) }
                    } else { penId = -1; Link.penUp() }
                }
                update()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (penId != -1) Link.penUp()
                targets.clear(); fingers.clear(); penId = -1
                update()
            }
        }
        return true
    }

    private fun pen(x: Float, y: Float) {
        val nx = ((x - area.left) / area.width()).coerceIn(0f, 1f)
        val ny = ((y - area.top) / area.height()).coerceIn(0f, 1f)
        if (!hasPos || smooth == 0f) { sx = nx; sy = ny; hasPos = true }
        else { sx = sx * smooth + nx * (1 - smooth); sy = sy * smooth + ny * (1 - smooth) }
        Link.move(sx, sy)
        if (showTrail) {
            trailHead = (trailHead + 1) % TRAIL
            trailX[trailHead] = area.left + sx * area.width()
            trailY[trailHead] = area.top + sy * area.height()
            trailT[trailHead] = SystemClock.uptimeMillis()
        }
        invalidate()
    }

    /**
     * 지금 눌린 입력을 계산해서, 바뀌었으면 PC 로 보낸다.
     * 펜으로 연결됐을 때(Link.penClicks)는 K1/K2 를 키 대신 펜 끝 누르기로 보낸다: osu!lazer 는 Windows 펜이
     * 판 위에 있는 동안 Z/X 키를 받지 않기 때문. 이미 펜 끝이 닿아 있는데 새로 누르면 한 번 뗐다가 다시 댄다.
     */
    private fun update(force: Boolean = false) {
        val penClick = Link.penClicks
        if (force && !penClick) {
            // 키를 잠깐 떼서 보낸다(같은 키로 새 클릭을 만들 때).
            val released = lastPressed - fingers.values.map { if (it == 1) k1 else k2 }.toSet()
            lastPressed = released
            lastSent = released
            Link.setPressed(released)
        }
        val v = targets.values
        val k1Down = T_K1 in v || (touchMode == TOUCH_HOLD && penId != -1) || 1 in fingers.values
        val k2Down = T_K2 in v || 2 in fingers.values
        val escDown = T_ESC in v
        val now = HashSet<Int>(4)
        if (k1Down) now += k1
        if (k2Down) now += k2
        if (escDown) now += Keys.ESC
        val wasK1 = k1 in lastPressed; val wasK2 = k2 in lastPressed
        val newPress = (k1Down && !wasK1) || (k2Down && !wasK2) || force
        if (k1Down && !wasK1) press(1)
        if (k2Down && !wasK2) press(2)
        if (escDown && Keys.ESC !in lastPressed) press(0)
        lastPressed = now

        val sent: Set<Int> = if (!penClick) now else HashSet(now).apply {
            if (remove(k1) or remove(k2)) add(Keys.MOUSE_LEFT)
        }
        if (penClick && newPress && Keys.MOUSE_LEFT in sent && Keys.MOUSE_LEFT in lastSent) {
            Link.setPressed(sent - Keys.MOUSE_LEFT)   // 새 클릭: 펜 끝을 잠깐 뗀다
            lastSent = sent - Keys.MOUSE_LEFT
        }
        if (sent != lastSent) {
            lastSent = sent
            Link.setPressed(sent)
        }
        invalidate()
    }

    private fun press(which: Int) {
        counts[which]++
        if (haptic) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    // ── 그리기 ──

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        drawPanel(c)
        drawKey(c, k1Rect, Theme.K1, "K1", k1, k1 in lastPressed, counts[1])
        drawKey(c, k2Rect, Theme.K2, "K2", k2, k2 in lastPressed, counts[2])

        // 왼쪽 위 상태 줄 (컨트롤 패드와 같은 색: 연결되면 초록, 아니면 주황)
        small.color = if (connected) Theme.OK else Theme.WAIT
        small.textAlign = Paint.Align.LEFT
        c.drawText((if (connected) "● " else "○ ") + status, 14 * d, 26 * d, small)

        // 터치 플레이 켜고 끄기
        run {
            val on = touchMode == TOUCH_PLAY
            fill.color = if (on) Theme.K1 else Theme.CARD
            c.drawRoundRect(touchRect, 14 * d, 14 * d, fill)
            stroke.color = if (on) Theme.K1 else Theme.LINE; stroke.strokeWidth = 1 * d
            c.drawRoundRect(touchRect, 14 * d, 14 * d, stroke)
            small.color = if (on) Color.BLACK else Theme.TEXT
            small.textAlign = Paint.Align.CENTER
            c.drawText(if (on) "터치 켜짐" else "터치 꺼짐", touchRect.centerX(), touchRect.centerY() + small.textSize * 0.35f, small)
        }

        if (showEsc) {
            val on = Keys.ESC in lastPressed
            fill.color = if (on) Theme.TEXT else Theme.CARD
            c.drawRoundRect(escRect, 14 * d, 14 * d, fill)
            stroke.color = Theme.LINE; stroke.strokeWidth = 1 * d
            c.drawRoundRect(escRect, 14 * d, 14 * d, stroke)
            small.color = if (on) Color.BLACK else Theme.TEXT
            small.textAlign = Paint.Align.CENTER
            c.drawText("ESC", escRect.centerX(), escRect.centerY() + small.textSize * 0.35f, small)
        }
    }

    private fun drawPanel(c: Canvas) {
        // 트랙패드처럼: 옅게 채운 판 + 테두리
        val r = minOf(panel.width(), panel.height()) * 0.06f
        fill.color = Theme.shade(0xFF9AA4B5.toInt(), 0.14f)
        c.drawRoundRect(panel, r, r, fill)
        c.save(); c.clipRect(panel)
        val step = 32 * d
        var x = panel.left + step
        while (x < panel.right) { c.drawLine(x, panel.top, x, panel.bottom, grid); x += step }
        var y = panel.top + step
        while (y < panel.bottom) { c.drawLine(panel.left, y, panel.right, y, grid); y += step }
        c.restore()
        stroke.color = 0xFF3A3F4A.toInt(); stroke.strokeWidth = 1.5f * d
        c.drawRoundRect(panel, r, r, stroke)

        // 타블릿 영역
        val ar = 10 * d
        fill.color = Theme.K1 and 0x00FFFFFF or 0x12000000
        c.drawRoundRect(area, ar, ar, fill)
        stroke.color = Theme.K1 and 0x00FFFFFF or 0xCC000000.toInt(); stroke.strokeWidth = 2 * d
        c.drawRoundRect(area, ar, ar, stroke)
        small.color = Theme.K1 and 0x00FFFFFF or 0xCC000000.toInt()
        small.textAlign = Paint.Align.LEFT
        c.drawText("타블릿 영역 · " + Aspect.names[Cfg.aspect], area.left + 10 * d, area.top + 20 * d, small)
        // 가운데 십자
        stroke.color = Theme.K1 and 0x00FFFFFF or 0x55000000; stroke.strokeWidth = 1 * d
        val cx = area.centerX(); val cy = area.centerY(); val l = 9 * d
        c.drawLine(cx - l, cy, cx + l, cy, stroke); c.drawLine(cx, cy - l, cx, cy + l, stroke)

        if (!hasPos) {
            small.color = Theme.MUTED; small.textAlign = Paint.Align.CENTER
            c.drawText("손가락 위치 = PC 커서 위치", area.centerX(), area.centerY() + 34 * d, small)
        }

        // 커서 꼬리
        val now = SystemClock.uptimeMillis()
        if (showTrail) {
            stroke.strokeCap = Paint.Cap.ROUND
            var anyAlive = false
            for (k in 1 until TRAIL) {
                val a = (trailHead - k + 1 + TRAIL) % TRAIL
                val b = (trailHead - k + TRAIL) % TRAIL
                val age = now - trailT[a]
                if (trailT[b] == 0L || age > TRAIL_MS) break
                anyAlive = true
                val life = 1f - age / TRAIL_MS.toFloat()
                stroke.color = Color.argb((life * 220).toInt(), 0xFF, 0x66, 0xAA)
                stroke.strokeWidth = (2 + life * 6) * d
                c.drawLine(trailX[b], trailY[b], trailX[a], trailY[a], stroke)
            }
            stroke.strokeCap = Paint.Cap.BUTT
            if (anyAlive) postInvalidateOnAnimation()
        }
        // 커서
        if (hasPos) {
            val px = area.left + sx * area.width()
            val py = area.top + sy * area.height()
            fill.color = if (penId != -1) Color.WHITE else 0x66FFFFFF
            c.drawCircle(px, py, 7 * d, fill)
            if (penId != -1) {
                stroke.color = Theme.K1; stroke.strokeWidth = 2 * d
                c.drawCircle(px, py, 12 * d, stroke)
            }
        }
    }

    /** 컨트롤 패드 버튼 모양: 눌리지 않으면 색을 어둡게 섞어 채우고 테두리, 눌리면 원래 색으로 꽉 채움. */
    private fun drawKey(c: Canvas, r: RectF, color: Int, label: String, code: Int, pressed: Boolean, count: Int) {
        val rad = minOf(r.width(), r.height()) * 0.14f
        fill.color = if (pressed) color else Theme.shade(color, 0.38f)
        c.drawRoundRect(r, rad, rad, fill)
        stroke.color = color; stroke.strokeWidth = 1.5f * d
        c.drawRoundRect(r, rad, rad, stroke)

        val onLit = if (luminance(color) > 0.5f) Color.BLACK else Color.WHITE
        text.color = if (pressed) onLit else Theme.TEXT
        text.textSize = (r.width() * 0.3f).coerceIn(18 * d, 56 * d)
        c.drawText(label, r.centerX(), r.centerY() - (text.descent() + text.ascent()) / 2, text)

        // 아래쪽에 입력하는 키 이름, 오른쪽 위에 누른 횟수
        small.textAlign = Paint.Align.CENTER
        small.color = if (pressed) 0xAA000000.toInt() else 0xAAFFFFFF.toInt()
        c.drawText(Keys.short(code), r.centerX(), r.bottom - 16 * d, small)
        if (count > 0) {
            small.textAlign = Paint.Align.RIGHT
            c.drawText(count.toString(), r.right - 10 * d, r.top + 22 * d, small)
        }
    }

    private fun luminance(c: Int): Float =
        (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    companion object {
        const val T_NONE = 0
        const val T_K1 = 1
        const val T_K2 = 2
        const val T_PEN = 3
        const val T_ESC = 4
        const val T_TOGGLE = 5
        const val TOUCH_HOVER = 0
        const val TOUCH_HOLD = 1
        const val TOUCH_PLAY = 2
        const val TRAIL = 24
        const val TRAIL_MS = 180L
    }
}
