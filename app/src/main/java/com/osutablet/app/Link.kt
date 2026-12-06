package com.osutablet.app

/** 연결 방식 고르기: 블루투스 타블릿 장치(Hid) 또는 컨트롤 패드 수신 프로그램(Udp). */
object Link {
    const val MODE_BT = 0
    const val MODE_UDP = 1
    val names = listOf("블루투스 (설치 없음)", "Wi-Fi · USB (컨트롤 패드 수신 프로그램)")

    val udp: Boolean get() = Cfg.mode == MODE_UDP

    fun ensure() {
        if (udp) { Hid.stop(); Udp.ensure() } else { Udp.close(); Hid.ensure() }
    }

    val connected: Boolean get() = if (udp) Udp.alive else Hid.connected
    fun status(): String = if (udp) Udp.status() else Hid.status()

    fun penDown() { if (udp) Udp.penDown() else Hid.penDown() }
    fun penUp() { if (udp) Udp.penUp() else Hid.penUp() }
    fun move(nx: Float, ny: Float) = if (udp) Udp.move(nx, ny) else Hid.move(nx, ny)
    fun setPressed(codes: Collection<Int>) = if (udp) Udp.setPressed(codes) else Hid.setPressed(codes)
    /** 펜으로 PC 에 들어가는 중인가: 그러면 클릭은 키 대신 펜 끝으로 보낸다. */
    val penClicks: Boolean get() = if (udp) Udp.penCapable else Hid.penActive

    fun releaseAll() = setPressed(emptyList())

    fun setActive(on: Boolean) { if (udp) Udp.setActive(on) }
    fun onVisible(on: Boolean) = Udp.onVisible(on)
}
