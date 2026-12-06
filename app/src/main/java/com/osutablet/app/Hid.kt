package com.osutablet.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock

/**
 * 휴대폰을 PC 의 **블루투스 타블릿 장치**로 보이게 한다. PC 에는 아무것도 설치할 필요가 없다.
 *
 * - 리포트 1: 키보드(K1/K2/ESC). 수정키 8비트 + 예약 1바이트 + 키 6개.
 * - 리포트 2: 절대 좌표 포인터(타블릿). 버튼 3비트 + X, Y 각각 0~32767.
 *   일반 마우스처럼 '얼마나 움직였는지'가 아니라 '화면의 어디인지'를 보내므로,
 *   손가락 위치가 그대로 PC 화면의 커서 위치가 된다(타블릿 절대 좌표).
 */
@SuppressLint("MissingPermission")
object Hid {
    const val KEYBOARD_ID = 1
    const val POINTER_ID = 2
    const val AXIS_MAX = 32767
    const val POINTER_PEN = 0
    const val POINTER_MOUSE = 1

    /** 블루투스 규격상 리포트 간격은 약 7.5~11ms 가 한계라서, 그보다 자주 보내면 밀려서 오히려 늦어진다. */
    private const val MOVE_INTERVAL_MS = 8L

    private lateinit var app: Context
    private var adapter: BluetoothAdapter? = null
    private val thread = HandlerThread("hid", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
    private val worker = Handler(thread.looper)

    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile var host: BluetoothDevice? = null
        private set
    @Volatile private var registered = false
    private var proxyRequested = false
    private var unsupported = false

    // 지금 상태 (워커 스레드에서 보냄)
    @Volatile private var posX = AXIS_MAX / 2
    @Volatile private var posY = AXIS_MAX / 2
    @Volatile private var mouseButtons = 0
    @Volatile private var inRange = false
    /** 지금 등록된 장치 종류: true = 펜 타블릿(디지타이저), false = 절대 좌표 마우스. */
    @Volatile private var registeredPen = true
    /** 펜 타블릿 장치로 등록돼 있는가(클릭을 펜 끝으로 보낸다). */
    val penActive: Boolean get() = registeredPen
    @Volatile private var keyReport = ByteArray(8)
    @Volatile private var movePending = false
    private var lastMoveAt = 0L

    fun init(ctx: Context) {
        app = ctx.applicationContext
        adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    fun permitted(ctx: Context = app): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    val connected: Boolean get() = host != null

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            if (!reg) { host = null; return }
            adoptConnected()
            // 마지막으로 쓰던 PC 에 자동으로 다시 붙는다.
            val addr = Cfg.btAddr ?: return
            val dev = runCatching { adapter?.bondedDevices?.firstOrNull { it.address == addr } }.getOrNull()
            if (dev != null && host == null) runCatching { hid?.connect(dev) }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device
                Cfg.btAddr = device.address
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && device == host) {
                host = null
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val data = if (id.toInt() == POINTER_ID) pointerReport() else keyReport
            runCatching { hid?.replyReport(device, type, id, data) }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            runCatching { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            hid = proxy as BluetoothHidDevice
            register()
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null; host = null; registered = false; proxyRequested = false
        }
    }

    private fun register() {
        val h = hid ?: return
        if (registered) return
        val pen = Cfg.pointerKind == POINTER_PEN
        registeredPen = pen
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "osu! Tablet", if (pen) "osu! Touch Pen Tablet + keys" else "osu! Touch Tablet (absolute mouse) + keys", "osu! Tablet",
            BluetoothHidDevice.SUBCLASS1_COMBO, hidDescriptor(pen),
        )
        runCatching { h.registerApp(sdp, null, null, app.mainExecutor, callback) }
    }

    /** PC 쪽에서 먼저 연결했거나 알림을 놓쳤을 때, 이미 붙어 있는 PC 를 연결된 것으로 맞춘다. */
    private fun adoptConnected() {
        if (host != null) return
        val d = runCatching { hid?.connectedDevices?.firstOrNull() }.getOrNull() ?: return
        host = d
        Cfg.btAddr = d.address
    }

    /** 앱이 뒤로 가면 시스템이 등록을 풀 수 있으므로, 화면이 앞으로 올 때마다 다시 확인한다. */
    fun ensure() {
        val a = adapter
        if (a == null || !permitted() || !a.isEnabled) return
        if (hid != null && registered && registeredPen != (Cfg.pointerKind == POINTER_PEN)) {
            // 장치 종류를 바꿨으면 등록을 풀고 새 설명서로 다시 등록한다(PC 에서는 다시 페어링해야 한다).
            stop()
        }
        if (hid != null) { register(); if (registered) adoptConnected(); return }
        if (proxyRequested) return
        val ok = runCatching { a.getProfileProxy(app, listener, BluetoothProfile.HID_DEVICE) }.getOrDefault(false)
        proxyRequested = ok
        unsupported = !ok
    }

    /** Wi-Fi 방식으로 바꿀 때: 블루투스 장치 등록을 푼다. */
    fun stop() {
        val h = hid ?: return
        runCatching { host?.let { h.disconnect(it) } }
        runCatching { h.unregisterApp() }
        runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
        hid = null; host = null; registered = false; proxyRequested = false
    }

    fun bonded(): List<BluetoothDevice> =
        runCatching { adapter?.bondedDevices?.toList() }.getOrNull() ?: emptyList()

    fun connect(device: BluetoothDevice) { runCatching { hid?.connect(device) } }

    fun disconnect() {
        val d = host ?: return
        runCatching { hid?.disconnect(d) }
    }

    fun hostName(): String = runCatching { host?.name }.getOrNull() ?: "PC"

    fun status(): String {
        val a = adapter
        return when {
            a == null -> "이 기기에는 블루투스가 없습니다"
            !permitted() -> "블루투스 권한이 필요합니다"
            !a.isEnabled -> "블루투스가 꺼져 있습니다"
            unsupported -> "이 기기는 블루투스 HID 기능을 지원하지 않습니다"
            host != null -> "연결됨: " + hostName()
            registered && run { adoptConnected(); host != null } -> "연결됨: " + hostName()
            registered -> "PC 연결 대기 중"
            else -> "블루투스 타블릿 준비 중…"
        }
    }

    // ── 입력 보내기 ──

    /** 타블릿 위치(0~1). 너무 잦은 전송은 묶어서 마지막 위치만 보낸다. */
    fun move(nx: Float, ny: Float) {
        posX = (nx.coerceIn(0f, 1f) * AXIS_MAX).toInt()
        posY = (ny.coerceIn(0f, 1f) * AXIS_MAX).toInt()
        if (movePending) return
        movePending = true
        val wait = (lastMoveAt + MOVE_INTERVAL_MS - SystemClock.uptimeMillis()).coerceAtLeast(0)
        worker.postDelayed(sendMove, wait)
    }

    private val sendMove = Runnable {
        movePending = false
        lastMoveAt = SystemClock.uptimeMillis()
        sendPointer()
    }

    private fun sendPointer() {
        val d = host ?: return
        runCatching { hid?.sendReport(d, POINTER_ID, pointerReport()) }
    }

    fun pointerReport(): ByteArray = if (registeredPen) penReport(posX, posY, inRange, mouseButtons)
        else mouseReport(posX, posY, mouseButtons)

    /** 펜이 판에 닿음(손가락을 댐): 펜이 '떠 있는' 상태(In Range)로 커서만 움직인다. */
    fun penDown() {
        if (inRange) return
        inRange = true
    }

    /** 손가락을 뗌: 펜이 판에서 멀어진 것으로 알린다. 커서는 마지막 위치에 남는다. */
    fun penUp() {
        if (!inRange) return
        inRange = false
        worker.post { sendPointer() }
    }

    /** 지금 눌린 입력들(Keys 코드)을 통째로 알려 준다. 키보드와 마우스 버튼으로 나눠 보낸다. */
    fun setPressed(codes: Collection<Int>) {
        val report = keyboardReport(codes)
        var buttons = 0
        if (Keys.MOUSE_LEFT in codes) buttons = buttons or 1
        if (Keys.MOUSE_RIGHT in codes) buttons = buttons or 2
        worker.post {
            // 기다리는 커서 이동이 있으면 먼저 보낸다: 클릭이 새 위치에 들어가도록.
            if (movePending) { worker.removeCallbacks(sendMove); sendMove.run() }
            if (!report.contentEquals(keyReport)) {
                keyReport = report
                host?.let { d -> runCatching { hid?.sendReport(d, KEYBOARD_ID, report) } }
            }
            if (buttons != mouseButtons) {
                mouseButtons = buttons
                sendPointer()
            }
        }
    }

    fun releaseAll() = setPressed(emptyList())
}

/** 표준 8바이트 키보드 리포트. 테스트에서도 쓴다. */
fun keyboardReport(codes: Collection<Int>): ByteArray {
    val r = ByteArray(8)
    var slot = 2
    for (c in codes) {
        when {
            c in 0xE0..0xE7 -> r[0] = (r[0].toInt() or (1 shl (c - 0xE0))).toByte()
            c in 1..0x65 && slot < 8 -> { if ((2 until slot).none { r[it].toInt() == c }) r[slot++] = c.toByte() }
        }
    }
    return r
}

/** 절대 좌표 마우스 리포트: 버튼, X, Y. */
fun mouseReport(x: Int, y: Int, buttons: Int): ByteArray = byteArrayOf(
    buttons.toByte(),
    (x and 0xFF).toByte(), (x shr 8 and 0xFF).toByte(),
    (y and 0xFF).toByte(), (y shr 8 and 0xFF).toByte(),
)

/**
 * 펜 리포트: [비트 0 팁(누름), 1 배럴, 2 반전, 3 지우개, 4 범위 안(In Range)] X, Y, 압력.
 * K1/K2 가 '마우스 왼쪽'이면 팁, '마우스 오른쪽'이면 배럴 + 팁(Windows 에서 오른쪽 클릭)으로 보낸다.
 */
fun penReport(x: Int, y: Int, inRange: Boolean, buttons: Int): ByteArray {
    val tip = buttons and 3 != 0
    var flags = 0
    if (tip) flags = flags or 1
    if (buttons and 2 != 0) flags = flags or 2
    if (inRange || tip) flags = flags or 0x10
    return byteArrayOf(
        flags.toByte(),
        (x and 0xFF).toByte(), (x shr 8 and 0xFF).toByte(),
        (y and 0xFF).toByte(), (y shr 8 and 0xFF).toByte(),
        if (tip) 0xFF.toByte() else 0,
    )
}

fun hidDescriptor(pen: Boolean): ByteArray = KEYBOARD_DESCRIPTOR + if (pen) PEN_DESCRIPTOR else MOUSE_DESCRIPTOR

/** 키보드(리포트 1). */
val KEYBOARD_DESCRIPTOR: ByteArray = intArrayOf(
    // 키보드
    0x05, 0x01,             // Usage Page (Generic Desktop)
    0x09, 0x06,             // Usage (Keyboard)
    0xA1, 0x01,             // Collection (Application)
    0x85, Hid.KEYBOARD_ID,      //   Report ID
    0x05, 0x07,             //   Usage Page (Keyboard)
    0x19, 0xE0, 0x29, 0xE7, //   Usage Min/Max (수정키)
    0x15, 0x00, 0x25, 0x01, //   Logical 0~1
    0x75, 0x01, 0x95, 0x08, //   1비트 x 8
    0x81, 0x02,             //   Input (Data, Var, Abs)
    0x75, 0x08, 0x95, 0x01, //   예약 1바이트
    0x81, 0x01,             //   Input (Const)
    0x15, 0x00, 0x25, 0x65, //   Logical 0~101
    0x19, 0x00, 0x29, 0x65, //   Usage 0~101
    0x75, 0x08, 0x95, 0x06, //   8비트 x 6
    0x81, 0x00,             //   Input (Data, Array)
    0xC0,                   // End Collection
).map { it.toByte() }.toByteArray()

/** 절대 좌표 마우스(리포트 2). */
val MOUSE_DESCRIPTOR: ByteArray = intArrayOf(
    0x05, 0x01,             // Usage Page (Generic Desktop)
    0x09, 0x02,             // Usage (Mouse)
    0xA1, 0x01,             // Collection (Application)
    0x85, Hid.POINTER_ID,       //   Report ID
    0x09, 0x01,             //   Usage (Pointer)
    0xA1, 0x00,             //   Collection (Physical)
    0x05, 0x09,             //     Usage Page (Button)
    0x19, 0x01, 0x29, 0x03, //     버튼 1~3
    0x15, 0x00, 0x25, 0x01,
    0x95, 0x03, 0x75, 0x01,
    0x81, 0x02,             //     Input (Data, Var, Abs)
    0x95, 0x01, 0x75, 0x05,
    0x81, 0x01,             //     채움 5비트
    0x05, 0x01,             //     Usage Page (Generic Desktop)
    0x09, 0x30, 0x09, 0x31, //     X, Y
    0x16, 0x00, 0x00,       //     Logical Min 0
    0x26, 0xFF, 0x7F,       //     Logical Max 32767
    0x75, 0x10, 0x95, 0x02, //     16비트 x 2
    0x81, 0x02,             //     Input (Data, Var, Abs)  ← 절대 좌표
    0xC0,
    0xC0,
).map { it.toByte() }.toByteArray()

/**
 * 펜 타블릿(디지타이저, 리포트 2). 실제 펜 타블릿과 같은 종류로 보여서, Windows 와 osu! 가 '타블릿'으로 처리한다.
 * Microsoft 의 펜 디지타이저 예시와 같은 구성: Digitizers > Pen > Stylus.
 */
val PEN_DESCRIPTOR: ByteArray = intArrayOf(
    0x05, 0x0D,             // Usage Page (Digitizers)
    0x09, 0x02,             // Usage (Pen)
    0xA1, 0x01,             // Collection (Application)
    0x85, Hid.POINTER_ID,   //   Report ID
    0x09, 0x20,             //   Usage (Stylus)
    0xA1, 0x00,             //   Collection (Physical)
    0x09, 0x42,             //     Tip Switch
    0x09, 0x44,             //     Barrel Switch
    0x09, 0x3C,             //     Invert
    0x09, 0x45,             //     Eraser
    0x09, 0x32,             //     In Range
    0x15, 0x00, 0x25, 0x01, //     Logical 0~1
    0x75, 0x01, 0x95, 0x05, //     1비트 x 5
    0x81, 0x02,             //     Input (Data, Var, Abs)
    0x95, 0x03,             //     채움 3비트
    0x81, 0x03,             //     Input (Const)
    0x05, 0x01,             //     Usage Page (Generic Desktop)
    0x09, 0x30,             //     X
    0x75, 0x10, 0x95, 0x01, //     16비트 x 1
    0xA4,                   //     Push
    0x55, 0x0D,             //       Unit Exponent (-3)
    0x65, 0x13,             //       Unit (inch)
    0x35, 0x00,             //       Physical Min 0
    0x46, 0x3A, 0x20,       //       Physical Max 8250 (8.25인치)
    0x26, 0xFF, 0x7F,       //       Logical Max 32767
    0x81, 0x02,             //       Input (Data, Var, Abs)
    0x09, 0x31,             //       Y
    0x46, 0x2C, 0x18,       //       Physical Max 6188
    0x81, 0x02,             //       Input (Data, Var, Abs)
    0xB4,                   //     Pop
    0x05, 0x0D,             //     Usage Page (Digitizers)
    0x09, 0x30,             //     Tip Pressure
    0x15, 0x00, 0x26, 0xFF, 0x00, // Logical 0~255
    0x75, 0x08, 0x95, 0x01, //     8비트 x 1
    0x81, 0x02,             //     Input (Data, Var, Abs)
    0xC0,
    0xC0,
).map { it.toByte() }.toByteArray()
