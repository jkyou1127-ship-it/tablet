package com.osutablet.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 실행 화면의 한 조각(컨트롤 패드 버튼처럼). 좌표와 크기는 화면 대비 비율(0~1)이라 기기가 달라도 같은 배치가 된다.
 * PANEL 은 타블릿 판(안에 타블릿 영역), K1·K2 는 클릭 키(터치 플레이가 번갈아 씀), KEY 는 아무 키나 넣는 버튼,
 * TOUCH 는 터치 플레이 켜고 끄기.
 */
class Part(
    var kind: Int,
    var x: Float, var y: Float, var w: Float, var h: Float,
    var label: String = "",
    /** KEY 버튼이 입력하는 키(Keys). K1·K2 는 설정의 K1·K2 키를 쓴다. */
    var key: Int = 0,
    /** 0 이면 종류별 기본색. */
    var color: Int = 0,
) {
    fun copy() = Part(kind, x, y, w, h, label, key, color)

    fun contains(px: Float, py: Float) = px >= x && px < x + w && py >= y && py < y + h

    fun shownColor(): Int = if (color != 0) color else when (kind) {
        K1 -> Theme.K1
        K2 -> Theme.K2
        PANEL -> Theme.K1
        else -> 0xFF9AA4B5.toInt()
    }

    fun shownLabel(): String = label.ifEmpty {
        when (kind) {
            K1 -> "K1"; K2 -> "K2"; PANEL -> "타블릿"; TOUCH -> "터치"
            else -> Keys.short(key)
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind).put("x", x.toDouble()).put("y", y.toDouble()).put("w", w.toDouble()).put("h", h.toDouble())
        .put("label", label).put("key", key).put("color", color)

    companion object {
        const val PANEL = 0
        const val K1 = 1
        const val K2 = 2
        const val KEY = 3
        const val TOUCH = 4

        val kindNames = listOf("타블릿 판", "K1", "K2", "키 버튼", "터치 켜고 끄기")

        fun fromJson(o: JSONObject) = Part(
            o.getInt("kind").coerceIn(PANEL, TOUCH),
            o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
            o.getDouble("w").toFloat(), o.getDouble("h").toFloat(),
            o.optString("label"), o.optInt("key"), o.optInt("color"),
        )
    }
}

object TabLayout {
    /** 판은 꼭 하나 있어야 한다(없으면 커서를 움직일 수 없다). 너무 작은 조각도 막는다. */
    const val MIN = 0.04f

    fun toJson(parts: List<Part>): String = JSONArray().also { a -> parts.forEach { a.put(it.toJson()) } }.toString()

    fun fromJson(s: String): MutableList<Part>? = runCatching {
        val a = JSONArray(s)
        MutableList(a.length()) { Part.fromJson(a.getJSONObject(it)) }
    }.getOrNull()?.let { fix(it) }

    /** 판이 없거나 둘 이상이면 고치고, 화면 밖으로 나간 조각은 안으로 들인다. */
    fun fix(parts: MutableList<Part>): MutableList<Part>? {
        val panels = parts.filter { it.kind == Part.PANEL }
        if (panels.isEmpty()) return null
        panels.drop(1).forEach { parts.remove(it) }
        for (p in parts) {
            p.w = p.w.coerceIn(MIN, 1f); p.h = p.h.coerceIn(MIN, 1f)
            p.x = p.x.coerceIn(0f, 1f - p.w); p.y = p.y.coerceIn(0f, 1f - p.h)
        }
        return parts
    }

    /**
     * 설정(버튼 폭 · 좌우 바꾸기 · ESC)으로 만드는 기본 배치. 커스텀 배치를 처음 만들 때도 여기서 시작한다.
     * w, h 는 화면 크기(px), d 는 밀도.
     */
    fun defaults(w: Float, h: Float, d: Float): MutableList<Part> {
        val m = 12 * d
        val top = 40 * d
        val col = (Cfg.buttonSize * d).coerceAtMost(w * 0.3f)
        fun part(kind: Int, l: Float, t: Float, r: Float, b: Float, key: Int = 0) =
            Part(kind, l / w, t / h, (r - l) / w, (b - t) / h, key = key)
        val left = floatArrayOf(m, top, m + col, h - m)
        val right = floatArrayOf(w - m - col, top, w - m, h - m)
        val (a, b) = if (Cfg.swap) right to left else left to right
        val out = mutableListOf(
            part(Part.PANEL, m + col + m, top, w - m - col - m, h - m),
            part(Part.K1, a[0], a[1], a[2], a[3]),
            part(Part.K2, b[0], b[1], b[2], b[3]),
        )
        val escL = w - m - 64 * d
        if (Cfg.escButton) out += part(Part.KEY, escL, 6 * d, w - m, 34 * d, Keys.ESC)
        val tR = if (Cfg.escButton) escL - 10 * d else w - m
        out += part(Part.TOUCH, tR - 92 * d, 6 * d, tR, 34 * d)
        return out
    }

    /** 지금 실행 화면에 쓸 배치. */
    fun current(w: Float, h: Float, d: Float): MutableList<Part> =
        (if (Cfg.customLayout) fromJson(Cfg.layoutJson) else null) ?: defaults(w, h, d)
}
