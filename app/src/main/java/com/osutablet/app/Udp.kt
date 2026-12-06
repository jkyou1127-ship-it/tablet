package com.osutablet.app

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * 컨트롤 패드의 PC 수신 프로그램(ControlPadReceiver.exe)으로 보내는 Wi-Fi / USB 테더링 통로.
 * 수신 프로그램은 고치지 않고 그대로 쓴다. 형식은 컨트롤 패드 앱(Link.kt)과 같다.
 *
 * - 키 패킷: 'C' 'P' 1 순번(4바이트) 리포트(20바이트: 수정키 8비트 + usage 비트맵). 답: 'C' 'A' 순번 [상태].
 * - 마우스 패킷: 'C' 'M' 1 순번(4바이트) dx(2) dy(2) 버튼(1) 휠(1), 부호 있는 big-endian. 상대 이동.
 * - 찾기: 'C' 'D' 1 을 브로드캐스트하면 'C' 'R' 1 + PC 이름으로 답한다.
 *
 * 수신 프로그램은 상대 이동만 받으므로, 타블릿의 절대 위치를 PC 해상도 기준 픽셀로 바꾸고
 * 직전에 보낸 위치와의 차이만큼 움직인다. 손가락을 댈 때마다 커서를 왼쪽 위 구석으로 한 번 밀어
 * 기준을 다시 맞추므로(구석 맞춤) 오차가 쌓이지 않는다.
 */
object Udp {
    const val DEFAULT_PORT = 34555
    const val REPORT_SIZE = 20
    private const val HEARTBEAT_MS = 50L
    private const val IDLE_PING_MS = 700L

    private val thread = HandlerThread("udp", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val worker = Handler(thread.looper)

    private var socket: DatagramSocket? = null
    private var addr: InetAddress? = null
    @Volatile var host = ""
        private set
    @Volatile var port = DEFAULT_PORT
        private set
    private var seq = 0
    @Volatile private var lastAck = 0L
    @Volatile var rttMs = -1
        private set
    @Volatile var pcPaused = false
        private set
    /** 수신 프로그램 10 이상: 펜 패킷('C' 'T')으로 절대 위치를 보낼 수 있음(답의 상태 비트 1). */
    @Volatile var penCapable = false
        private set
    /** 수신 프로그램 13 이상: 펜 패킷의 '마우스 방식' 비트를 안다. */
    @Volatile var mouseFlagCapable = false
        private set
    /** 지금 펜 끝으로 클릭하는가(펜 방식). 마우스 방식이면 K1/K2 는 키 그대로. */
    val penClicks: Boolean get() = penCapable && !(Cfg.pcInput == 1 && mouseFlagCapable)
    private val sentAt = java.util.concurrent.atomic.AtomicLongArray(64)
    private var rx: Thread? = null

    // 상태
    @Volatile private var report = ByteArray(REPORT_SIZE)
    @Volatile private var buttons = 0
    @Volatile private var penX = 0.5f     // 펜 방식: 보내려는 위치(0~1)
    @Volatile private var penY = 0.5f
    @Volatile private var inRange = false
    @Volatile private var targetX = 0     // 보내려는 위치(PC 픽셀)
    @Volatile private var targetY = 0
    private var sentX = 0                 // PC 커서가 있다고 보는 위치 (워커 스레드만 씀)
    private var sentY = 0
    @Volatile private var synced = false
    @Volatile private var movePending = false
    @Volatile private var active = false
    private var visible = 0

    val alive: Boolean get() = lastAck != 0L && SystemClock.elapsedRealtime() - lastAck < 2500

    /** 설정의 PC 주소가 바뀌었으면 소켓을 다시 연다. */
    fun ensure() {
        val h = Cfg.udpHost
        val p = Cfg.udpPort
        if (socket != null && h == host && p == port) { reschedule(); return }
        close()
        host = h; port = p
        if (h.isBlank()) return
        val s = DatagramSocket()
        socket = s
        synced = false
        rx = Thread({ receive(s) }, "udp-rx").apply { isDaemon = true; start() }
        reschedule()
    }

    fun close() {
        worker.removeCallbacks(heartbeat)
        runCatching { socket?.close() }
        socket = null; addr = null; lastAck = 0L; rttMs = -1; penCapable = false; mouseFlagCapable = false
    }

    private fun receive(s: DatagramSocket) {
        val buf = ByteArray(64)
        while (!s.isClosed) {
            try {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                if (p.length >= 2 && buf[0] == 'C'.code.toByte() && buf[1] == 'A'.code.toByte()) {
                    lastAck = SystemClock.elapsedRealtime()
                    pcPaused = p.length >= 7 && buf[6].toInt() and 1 != 0
                    penCapable = p.length >= 7 && buf[6].toInt() and 2 != 0
                    mouseFlagCapable = p.length >= 7 && buf[6].toInt() and 4 != 0
                    if (p.length >= 6) {
                        val n = (buf[2].toInt() and 0xFF shl 24) or (buf[3].toInt() and 0xFF shl 16) or
                            (buf[4].toInt() and 0xFF shl 8) or (buf[5].toInt() and 0xFF)
                        val sent = sentAt.get(n and 63)
                        val ms = ((System.nanoTime() - sent) / 1_000_000).toInt()
                        if (sent != 0L && ms in 0..2000) rttMs = if (rttMs < 0) ms else (rttMs * 3 + ms) / 4
                    }
                }
            } catch (e: Exception) {
                if (s.isClosed) break
            }
        }
    }

    private fun header(kind: Char, payload: Int): ByteArray {
        val n = ++seq
        val d = ByteArray(7 + payload)
        d[0] = 'C'.code.toByte(); d[1] = kind.code.toByte(); d[2] = 1
        d[3] = (n ushr 24).toByte(); d[4] = (n ushr 16).toByte(); d[5] = (n ushr 8).toByte(); d[6] = n.toByte()
        return d
    }

    private fun send(data: ByteArray) {
        val s = socket ?: return
        val a = addr ?: runCatching { InetAddress.getByName(host) }.getOrNull()?.also { addr = it } ?: return
        runCatching { s.send(DatagramPacket(data, data.size, a, port)) }
    }

    private fun sendKeys() {
        val r = report
        val d = header('P', REPORT_SIZE)
        System.arraycopy(r, 0, d, 7, REPORT_SIZE)
        sentAt.set(seq and 63, System.nanoTime())
        send(d)
    }

    private fun sendMouse(dx: Int, dy: Int) {
        val d = header('M', 6)
        d[7] = (dx shr 8).toByte(); d[8] = dx.toByte()
        d[9] = (dy shr 8).toByte(); d[10] = dy.toByte()
        d[11] = buttons.toByte(); d[12] = 0
        send(d)
    }

    // ── 입력 ──

    /** 손가락을 댈 때: 다음 이동 전에 구석 맞춤을 한다(설정에서 켰을 때). */
    fun penDown() {
        inRange = true
        if (Cfg.resync) synced = false
    }

    fun penUp() {
        inRange = false
        if (penCapable) worker.post { sendPen() }
    }

    /** 펜 패킷: 'C' 'T' 1 순번 x(2) y(2) 상태(비트 0 판 위, 1 펜 끝, 2 배럴). */
    private fun sendPen() {
        val d = header('T', 5)
        val x = Math.round(penX.coerceIn(0f, 1f) * 65535)
        val y = Math.round(penY.coerceIn(0f, 1f) * 65535)
        d[7] = (x shr 8).toByte(); d[8] = x.toByte()
        d[9] = (y shr 8).toByte(); d[10] = y.toByte()
        var f = 0
        if (inRange) f = f or 1
        if (buttons and 3 != 0) f = f or 2
        if (buttons and 2 != 0) f = f or 4
        if (Cfg.pcInput == 1) f = f or 8   // 펜 대신 절대 좌표 마우스로
        d[11] = f.toByte()
        send(d)
    }

    fun move(nx: Float, ny: Float) {
        if (penCapable) {
            penX = nx; penY = ny
            if (movePending) return
            movePending = true
            worker.post(flushPen)
            return
        }
        targetX = Math.round(nx.coerceIn(0f, 1f) * (Cfg.pcWidth - 1))
        targetY = Math.round(ny.coerceIn(0f, 1f) * (Cfg.pcHeight - 1))
        if (movePending) return
        movePending = true
        worker.post(flushMove)
    }

    private val flushPen = Runnable {
        movePending = false
        sendPen()
    }

    private val flushMove = Runnable {
        movePending = false
        if (!synced) {
            // 구석 맞춤: 화면 밖으로 크게 밀면 커서가 왼쪽 위 (0,0) 에 걸린다.
            sendMouse(-32768, -32768)
            sentX = 0; sentY = 0; synced = true
        }
        var dx = targetX - sentX
        var dy = targetY - sentY
        while (dx != 0 || dy != 0) {
            val sx = dx.coerceIn(-32768, 32767)
            val sy = dy.coerceIn(-32768, 32767)
            sendMouse(sx, sy)
            sentX += sx; sentY += sy; dx -= sx; dy -= sy
        }
    }

    fun setPressed(codes: Collection<Int>) {
        val r = udpReport(codes)
        var b = 0
        if (Keys.MOUSE_LEFT in codes) b = b or 1
        if (Keys.MOUSE_RIGHT in codes) b = b or 2
        worker.post {
            if (!r.contentEquals(report)) { report = r; sendKeys() }
            if (b != buttons) {
                buttons = b
                if (penCapable) sendPen() else sendMouse(0, 0)   // 펜 방식에서는 마우스 버튼 = 펜 끝
            }
        }
    }

    // ── 연결 유지 ──

    private val heartbeat = object : Runnable {
        override fun run() {
            // UDP 는 유실될 수 있어 현재 상태를 계속 다시 보낸다(수신 프로그램은 1초 동안 소식이 없으면 키를 뗀다).
            sendKeys()
            if (active) { if (penCapable) { if (inRange || buttons != 0) sendPen() } else sendMouse(0, 0) }
            worker.postDelayed(this, if (active) HEARTBEAT_MS else IDLE_PING_MS)
        }
    }

    private fun reschedule() {
        worker.removeCallbacks(heartbeat)
        if (socket != null && (active || visible > 0)) worker.post(heartbeat)
    }

    fun setActive(on: Boolean) { active = on; synced = false; reschedule() }

    fun onVisible(on: Boolean) {
        visible = (visible + if (on) 1 else -1).coerceAtLeast(0)
        reschedule()
    }

    fun status(): String = when {
        host.isBlank() -> "PC 주소가 설정되지 않음"
        alive && pcPaused -> "PC 연결됨 ($host) · PC에서 입력 일시정지됨"
        alive -> "PC 연결됨 ($host)" + (when {
            !penCapable -> " · 수신 프로그램 업데이트 필요(마우스 방식)"
            Cfg.pcInput == 1 && !mouseFlagCapable -> " · 펜 (마우스 방식은 수신 프로그램 13 필요)"
            Cfg.pcInput == 1 -> " · 마우스 위치 + 키"
            else -> " · 펜"
        }) +
            if (rttMs >= 0) " · 왕복 ${rttMs}ms" else ""
        else -> "PC 응답 없음 ($host:$port)"
    }
}

/** 수신 프로그램용 20바이트 리포트: [0] 수정키 비트, [1..] usage 비트맵(usage u → 바이트 1+u/8 의 비트 u%8). */
fun udpReport(codes: Collection<Int>): ByteArray {
    val r = ByteArray(Udp.REPORT_SIZE)
    for (c in codes) {
        when {
            c in 0xE0..0xE7 -> r[0] = (r[0].toInt() or (1 shl (c - 0xE0))).toByte()
            c in 4 until (Udp.REPORT_SIZE - 1) * 8 -> r[1 + c / 8] = (r[1 + c / 8].toInt() or (1 shl (c % 8))).toByte()
        }
    }
    return r
}

/** 같은 네트워크의 수신 프로그램 찾기 (컨트롤 패드와 같은 방식). */
object Discovery {
    class Pc(val address: String, val name: String)

    private val QUERY = byteArrayOf('C'.code.toByte(), 'D'.code.toByte(), 1)

    fun parseReply(data: ByteArray, length: Int): String? {
        if (length < 3 || data[0] != 'C'.code.toByte() || data[1] != 'R'.code.toByte() || data[2].toInt() != 1) return null
        return String(data, 3, length - 3, Charsets.UTF_8).trim()
    }

    fun find(port: Int, done: (List<Pc>) -> Unit) {
        Thread {
            val found = LinkedHashMap<String, Pc>()
            runCatching {
                DatagramSocket().use { s ->
                    s.broadcast = true
                    s.soTimeout = 250
                    val targets = LinkedHashSet<InetAddress>()
                    targets += InetAddress.getByName("255.255.255.255")
                    runCatching {
                        for (nif in java.net.NetworkInterface.getNetworkInterfaces()) {
                            if (!nif.isUp || nif.isLoopback) continue
                            for (ia in nif.interfaceAddresses) ia.broadcast?.let { targets += it }
                        }
                    }
                    val buf = ByteArray(256)
                    val end = SystemClock.elapsedRealtime() + 1500
                    var nextSend = 0L
                    while (SystemClock.elapsedRealtime() < end) {
                        if (SystemClock.elapsedRealtime() >= nextSend) {
                            for (t in targets) runCatching { s.send(DatagramPacket(QUERY, QUERY.size, t, port)) }
                            nextSend = SystemClock.elapsedRealtime() + 400
                        }
                        val p = DatagramPacket(buf, buf.size)
                        try { s.receive(p) } catch (e: java.net.SocketTimeoutException) { continue }
                        val name = parseReply(buf, p.length) ?: continue
                        val ip = p.address.hostAddress ?: continue
                        found[ip] = Pc(ip, name)
                    }
                }
            }
            Handler(Looper.getMainLooper()).post { done(found.values.toList()) }
        }.start()
    }
}
