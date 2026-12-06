package com.osutablet.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** 첫 화면: 연결 상태, 시작 버튼, 블루투스 연결, 타블릿 영역·버튼 설정. */
const val RECEIVER_URL =
    "https://raw.githubusercontent.com/jkyou1127-ship-it/control/claude/vibrant-ramanujan-pdzsly/release/ControlPadReceiver.exe"

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var devices: LinearLayout
    private lateinit var btBox: LinearLayout
    private lateinit var udpBox: LinearLayout
    private var shownDevices = ""

    private val tick = object : Runnable {
        override fun run() {
            Link.ensure()
            showStatus()
            showDevices()
            ui.postDelayed(this, 700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
        askPermission()
    }

    private fun build() {
        val pad = dp(16)
        val root = SectionedLayout(this).apply { setPadding(pad, pad, pad, pad * 2) }

        root.addView(Ui.header(this, "osu! 타블릿", "블루투스 타블릿 장치 · 컨트롤 패드 수신 프로그램 지원"))

        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(8), 0, dp(4)) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "▶  타블릿 시작"; tag = Ui.PRIMARY; textSize = 17f
            setOnClickListener { startActivity(Intent(this@MainActivity, PlayActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(56)))

        // --- 연결 방식 ---
        root.addView(Ui.section(this, "연결 방식"))
        root.addView(Ui.chips(this, Link.names, Cfg.mode) { Cfg.mode = it; Link.ensure(); showMode() })

        // 블루투스
        btBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        btBox.addView(Ui.note(this,
            "처음 한 번: 'PC에서 검색 허용'을 누른 뒤 PC의 블루투스 설정 > 장치 추가에서 이 휴대폰을 찾아 연결하세요. " +
                "PC에는 펜 타블릿과 키보드로 인식됩니다.\n" +
                "컨트롤 패드 등 다른 블루투스 키보드 앱으로 이미 페어링했다면, 양쪽에서 페어링을 지우고 이 화면을 켠 채로 다시 페어링하세요. " +
                "다른 블루투스 키보드 앱은 꺼 두어야 합니다."))
        btBox.addView(Ui.note(this, "PC에 보일 장치 — 바꾸면 PC에서 페어링을 지우고 다시 연결해야 합니다"))
        btBox.addView(Ui.chips(this, listOf("펜 타블릿 (권장)", "절대 좌표 마우스"), Cfg.pointerKind) {
            Cfg.pointerKind = it; Link.ensure()
            Toast.makeText(this, "PC 블루투스 설정에서 이 휴대폰을 제거한 뒤 다시 연결하세요", Toast.LENGTH_LONG).show()
        })
        btBox.addView(Button(this).apply { text = "PC에서 검색 허용 (5분)"; setOnClickListener { discoverable() } })
        btBox.addView(Ui.note(this, "페어링된 기기 — 눌러서 연결"))
        devices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        btBox.addView(devices)
        btBox.addView(Button(this).apply { text = "연결 끊기"; setOnClickListener { Hid.disconnect() } })
        root.addView(btBox)

        // Wi-Fi / USB 테더링 (컨트롤 패드 수신 프로그램)
        udpBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        udpBox.addView(Ui.note(this,
            "컨트롤 패드에서 쓰던 PC 수신 프로그램(ControlPadReceiver.exe)을 그대로 씁니다. PC에서 실행한 뒤 " +
                "'PC 자동으로 찾기'를 누르세요. 휴대폰과 PC가 같은 공유기에 있거나 USB 테더링으로 연결되어 있어야 합니다.\n" +
                "수신 프로그램이 없다면 PC 브라우저에서 아래 주소로 받습니다."))
        udpBox.addView(TextView(this).apply {
            text = RECEIVER_URL; textSize = 12f; setTextColor(Theme.ACCENT); setTextIsSelectable(true)
            setPadding(0, 0, 0, dp(8))
        })
        val host = EditText(this).apply {
            hint = "PC 주소 (예: 192.168.0.10)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(Cfg.udpHost)
        }
        val port = EditText(this).apply {
            hint = "포트"; setSingleLine(); inputType = InputType.TYPE_CLASS_NUMBER
            setText(Cfg.udpPort.toString())
        }
        fun saveAndTest() {
            Cfg.udpHost = host.text.toString()
            Cfg.udpPort = port.text.toString().toIntOrNull()?.takeIf { it in 1..65535 } ?: Udp.DEFAULT_PORT
            Link.ensure()
            Link.releaseAll()
            ui.postDelayed({
                Toast.makeText(this, if (Link.connected) "PC와 연결되었습니다"
                    else "PC에서 응답이 없습니다. 주소와 수신 프로그램, 방화벽을 확인하세요", Toast.LENGTH_LONG).show()
            }, 1200)
        }
        udpBox.addView(Button(this).apply {
            text = "PC 자동으로 찾기"; tag = Ui.PRIMARY
            setOnClickListener {
                text = "찾는 중…"; isEnabled = false
                Discovery.find(Cfg.udpPort) { pcs ->
                    text = "PC 자동으로 찾기"; isEnabled = true
                    when (pcs.size) {
                        0 -> Toast.makeText(this@MainActivity, "PC를 찾지 못했습니다. 수신 프로그램 창의 '이 PC 주소'를 직접 입력하세요", Toast.LENGTH_LONG).show()
                        1 -> { host.setText(pcs[0].address); saveAndTest() }
                        else -> android.app.AlertDialog.Builder(this@MainActivity)
                            .setTitle("PC 고르기")
                            .setItems(pcs.map { "${it.name}  (${it.address})" }.toTypedArray()) { _, i ->
                                host.setText(pcs[i].address); saveAndTest()
                            }.show()
                    }
                }
            }
        })
        val addrRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        addrRow.addView(host, LinearLayout.LayoutParams(0, -2, 3f))
        addrRow.addView(port, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        udpBox.addView(addrRow)
        udpBox.addView(Button(this).apply { text = "저장하고 연결 확인"; setOnClickListener { saveAndTest() } })

        udpBox.addView(Ui.note(this, "PC 입력 방식 (수신 프로그램 13 이상)"))
        udpBox.addView(Ui.chips(this, listOf("펜 (Windows Ink)", "마우스 위치 + Z/X 키"), Cfg.pcInput) { Cfg.pcInput = it })
        udpBox.addView(Ui.note(this, "펜: PC에 진짜 펜으로 넣고 클릭은 펜 끝 누르기입니다. osu!lazer 버전에 따라 펜 클릭이 안 먹을 수 있습니다(lazer 쪽 버그). " +
            "그럴 때는 '마우스 위치 + Z/X 키'를 고르세요. 커서는 똑같이 손가락 위치로 가고, 클릭은 K1/K2 키로 들어갑니다."))

        udpBox.addView(Ui.note(this, "PC 해상도 — 옛 수신 프로그램(마우스 방식)에서만 씁니다"))
        val presets = listOf(1920 to 1080, 2560 to 1440, 3840 to 2160, 1366 to 768, 1600 to 900, 1280 to 720, 2560 to 1080, 3440 to 1440)
        val presetNames = presets.map { "${it.first}×${it.second}" } + "직접 입력"
        val current = presets.indexOf(Cfg.pcWidth to Cfg.pcHeight).let { if (it < 0) presets.size else it }
        val custom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4)) }
        val wEdit = EditText(this).apply { hint = "가로"; setSingleLine(); inputType = InputType.TYPE_CLASS_NUMBER; setText(Cfg.pcWidth.toString()) }
        val hEdit = EditText(this).apply { hint = "세로"; setSingleLine(); inputType = InputType.TYPE_CLASS_NUMBER; setText(Cfg.pcHeight.toString()) }
        custom.addView(wEdit, LinearLayout.LayoutParams(0, -2, 1f))
        custom.addView(TextView(this).apply { text = " × "; setTextColor(Theme.TEXT); textSize = 16f })
        custom.addView(hEdit, LinearLayout.LayoutParams(0, -2, 1f))
        custom.addView(Button(this).apply {
            text = "적용"
            setOnClickListener {
                wEdit.text.toString().toIntOrNull()?.let { Cfg.pcWidth = it }
                hEdit.text.toString().toIntOrNull()?.let { Cfg.pcHeight = it }
                Toast.makeText(this@MainActivity, "PC 해상도 ${Cfg.pcWidth}×${Cfg.pcHeight}", Toast.LENGTH_SHORT).show()
            }
        })
        custom.visibility = if (current == presets.size) android.view.View.VISIBLE else android.view.View.GONE
        udpBox.addView(Ui.chips(this, presetNames, current) { i ->
            if (i < presets.size) {
                Cfg.pcWidth = presets[i].first; Cfg.pcHeight = presets[i].second
                wEdit.setText(Cfg.pcWidth.toString()); hEdit.setText(Cfg.pcHeight.toString())
                custom.visibility = android.view.View.GONE
            } else custom.visibility = android.view.View.VISIBLE
        })
        udpBox.addView(custom)
        udpBox.addView(toggle("손가락을 댈 때마다 커서 위치 다시 맞추기 (권장)", Cfg.resync) { Cfg.resync = it })
        udpBox.addView(Ui.note(this,
            "수신 프로그램 10 이상이면 PC에 펜(Windows Ink)으로 들어가서 손가락 위치가 곧 커서 위치입니다. 수신 프로그램은 켤 때 스스로 업데이트합니다. " +
                "연결 상태에 '· 펜'이 보이면 펜 방식입니다.\n" +
                "옛 수신 프로그램(마우스 방식)에서는 아래 설정이 맞아야 손가락 위치와 커서가 일치합니다.\n" +
                "• osu! 설정 > 입력: 원시 입력(Raw input) 켜기, 감도 1.0\n" +
                "• 수신 프로그램 창의 마우스 감도: 1배\n" +
                "• 위 PC 해상도를 실제 모니터 해상도와 같게"))
        root.addView(udpBox)

        // --- 타블릿 영역 ---
        root.addView(Ui.section(this, "타블릿 영역"))
        root.addView(Ui.note(this, "가운데 판에서 PC 화면 전체에 대응하는 부분입니다. 작게 하면 손을 조금만 움직여도 커서가 멀리 갑니다."))
        root.addView(Ui.note(this, "영역 비율 — PC 모니터 비율에 맞추세요"))
        root.addView(Ui.chips(this, Aspect.names, Cfg.aspect) { Cfg.aspect = it })
        root.addView(Ui.slider(this, "크기", 30, 100, Cfg.areaSize, { "$it%" }) { Cfg.areaSize = it })
        root.addView(Ui.slider(this, "가로 위치", 0, 100, Cfg.areaX, { "$it%" }) { Cfg.areaX = it })
        root.addView(Ui.slider(this, "세로 위치", 0, 100, Cfg.areaY, { "$it%" }) { Cfg.areaY = it })
        root.addView(Ui.slider(this, "손떨림 보정", 0, 80, Cfg.smoothing, { if (it == 0) "끔" else "$it%" }) { Cfg.smoothing = it })
        root.addView(toggle("커서 꼬리 표시", Cfg.trail) { Cfg.trail = it })

        // --- 버튼 ---
        root.addView(Ui.section(this, "버튼"))
        val keyNames = Keys.choices.map { it.first }
        root.addView(Ui.note(this, "K1 (osu! 왼쪽 클릭 키)"))
        root.addView(Ui.chips(this, keyNames, Keys.choices.indexOfFirst { it.second == Cfg.k1 }.coerceAtLeast(0)) {
            Cfg.k1 = Keys.choices[it].second
        })
        root.addView(Ui.note(this, "K2 (osu! 오른쪽 클릭 키)"))
        root.addView(Ui.chips(this, keyNames, Keys.choices.indexOfFirst { it.second == Cfg.k2 }.coerceAtLeast(0)) {
            Cfg.k2 = Keys.choices[it].second
        })
        root.addView(Ui.slider(this, "버튼 폭", 90, 260, Cfg.buttonSize, { "${it}dp" }) { Cfg.buttonSize = it })
        root.addView(toggle("좌우 바꾸기 (왼손잡이)", Cfg.swap) { Cfg.swap = it })
        root.addView(Ui.note(this, "타블릿 영역을 누를 때 — 실행 화면 위쪽 '터치' 버튼으로도 바꿀 수 있습니다"))
        root.addView(Ui.chips(this, listOf("커서만 (호버)", "누르는 동안 K1", "터치 플레이"), Cfg.touchMode) { Cfg.touchMode = it })
        root.addView(Ui.note(this, "터치 플레이: 손가락을 대는 자리로 커서가 가고 바로 클릭합니다. 손가락마다 K1·K2를 번갈아 써서 연타·슬라이더도 됩니다."))
        root.addView(toggle("오른쪽 위 ESC 버튼 (일시정지)", Cfg.escButton) { Cfg.escButton = it })
        root.addView(toggle("누를 때 진동", Cfg.haptic) { Cfg.haptic = it })

        // --- 배치 (커스텀) ---
        root.addView(Ui.section(this, "배치 (커스텀)"))
        root.addView(Ui.note(this, "컨트롤 패드처럼 실행 화면을 직접 꾸밉니다. 타블릿 판 · K1 · K2 · 터치 버튼을 옮기고 크기를 바꾸고, 아무 키나 넣은 버튼(Esc, ` 빠른 재시작 등)을 더할 수 있습니다."))
        val customToggle = toggle("커스텀 배치 쓰기", Cfg.customLayout) { on ->
            if (on && TabLayout.fromJson(Cfg.layoutJson) == null) {
                // 아직 만든 배치가 없으면 편집 화면부터 연다.
                customSwitch?.isChecked = false
                startActivity(Intent(this, EditorActivity::class.java))
            } else Cfg.customLayout = on
        }
        customSwitch = customToggle
        root.addView(customToggle)
        root.addView(Button(this).apply {
            text = "배치 편집"
            setOnClickListener { startActivity(Intent(this@MainActivity, EditorActivity::class.java)) }
        })
        root.addView(Ui.note(this, "커스텀 배치를 쓰는 동안에는 위의 버튼 폭 · 좌우 바꾸기 · ESC 버튼 설정 대신 편집한 배치를 씁니다. 타블릿 영역 설정(크기 · 비율 · 위치)은 판 안에서 그대로 적용됩니다."))

        // --- 도움말 ---
        root.addView(Ui.section(this, "osu! 설정 팁"))
        root.addView(Ui.note(this,
            "• osu! 키 설정을 K1 = Z, K2 = X 로 두세요(기본값).\n" +
                "• 블루투스 펜 타블릿: 손가락을 대고 있는 동안 펜이 '떠 있는' 상태로 커서만 움직이고, 클릭은 K1/K2로 합니다.\n" +
                "• 커서가 osu!에서만 안 움직이면 osu! 설정 > 입력의 '원시 입력(Raw input)'을 꺼 보세요(Windows Ink 펜 입력은 원시 입력으로 들어오지 않습니다).\n" +
                "• 모니터가 여러 대면 커서는 주 모니터에 맞춰집니다.\n" +
                "• 블루투스는 초당 약 120번까지 위치를 보냅니다. 지연이 더 적은 쪽은 Wi-Fi · USB 방식입니다."))
        // --- 업데이트 ---
        root.addView(Ui.section(this, "업데이트"))
        root.addView(Ui.note(this, "지금 쓰는 버전 " + Updater.installedName(this) +
            "\n앱을 켤 때 새 버전을 확인합니다. 저장소가 공개 상태일 때만 받을 수 있습니다."))
        root.addView(Button(this).apply { text = "업데이트 확인"; setOnClickListener { Updater.check(this@MainActivity) } })
        root.addView(toggle("새 버전이 있으면 바로 내려받아 설치", Cfg.autoUpdate) { Cfg.autoUpdate = it })

        root.addView(Ui.section(this, "초기화"))
        root.addView(Button(this).apply {
            text = "설정 초기화"
            setOnClickListener { Cfg.reset(); recreate() }
        })

        val scroll = ScrollView(this).apply { addView(root); isFillViewport = true }
        Ui.restyle(scroll)
        setContentView(scroll)
        showMode()
    }

    private var customSwitch: Switch? = null

    private fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Switch(this).apply {
        text = label; textSize = 14f; isChecked = on
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, v -> set(v) }
    }

    private fun showMode() {
        btBox.visibility = if (Link.udp) android.view.View.GONE else android.view.View.VISIBLE
        udpBox.visibility = if (Link.udp) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun showStatus() {
        val on = Link.connected
        status.text = (if (on) "● " else "○ ") + Link.status()
        status.setTextColor(if (on) 0xFF81C784.toInt() else Theme.WAIT)
    }

    @SuppressLint("MissingPermission")
    private fun showDevices() {
        val list = if (Hid.permitted(this)) Hid.bonded() else emptyList()
        val key = list.joinToString { it.address } + "|" + Hid.host?.address
        if (key == shownDevices && devices.childCount > 0) return
        shownDevices = key
        devices.removeAllViews()
        if (list.isEmpty()) devices.addView(Ui.note(this, "(없음)"))
        for (d in list) {
            val mine = d.address == Hid.host?.address
            devices.addView(Button(this).apply {
                text = (runCatching { d.name }.getOrNull() ?: d.address) + if (mine) "  · 연결됨" else ""
                setOnClickListener { Hid.connect(d) }
            })
        }
        Ui.restyle(devices)
    }

    private fun askPermission() {
        if (Build.VERSION.SDK_INT >= 31 && !Hid.permitted(this)) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Link.ensure()
    }

    @SuppressLint("MissingPermission")
    private fun discoverable() {
        if (!Hid.permitted(this)) { askPermission(); return }
        runCatching {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        }.onFailure { Toast.makeText(this, "검색 허용을 켤 수 없습니다", Toast.LENGTH_SHORT).show() }
    }

    override fun onResume() {
        super.onResume()
        Link.onVisible(true)
        ui.post(tick)
        customSwitch?.let { if (it.isChecked != Cfg.customLayout) it.isChecked = Cfg.customLayout }
        Updater.autoCheck(this)
    }

    override fun onPause() {
        super.onPause()
        Link.onVisible(false)
        ui.removeCallbacks(tick)
    }
}
