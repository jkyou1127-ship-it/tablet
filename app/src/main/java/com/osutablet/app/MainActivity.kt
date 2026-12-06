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
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** 첫 화면: 연결 상태, 시작 버튼, 블루투스 연결, 타블릿 영역·버튼 설정. */
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var devices: LinearLayout
    private var shownDevices = ""

    private val tick = object : Runnable {
        override fun run() {
            Hid.ensure()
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

        root.addView(Ui.header(this, "osu! 타블릿", "블루투스 타블릿 장치 · PC에 설치할 것 없음"))

        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(8), 0, dp(4)) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "▶  타블릿 시작"; tag = Ui.PRIMARY; textSize = 17f
            setOnClickListener { startActivity(Intent(this@MainActivity, PlayActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(56)))

        // --- 블루투스 ---
        root.addView(Ui.section(this, "블루투스 연결"))
        root.addView(Ui.note(this,
            "처음 한 번: 'PC에서 검색 허용'을 누른 뒤 PC의 블루투스 설정 > 장치 추가에서 이 휴대폰을 찾아 연결하세요. " +
                "PC에는 타블릿(절대 좌표 포인터)과 키보드로 인식됩니다.\n" +
                "컨트롤 패드 등 다른 블루투스 키보드 앱으로 이미 페어링했다면, 양쪽에서 페어링을 지우고 이 화면을 켠 채로 다시 페어링하세요. " +
                "다른 블루투스 키보드 앱은 꺼 두어야 합니다."))
        root.addView(Button(this).apply { text = "PC에서 검색 허용 (5분)"; setOnClickListener { discoverable() } })
        root.addView(Ui.note(this, "페어링된 기기 — 눌러서 연결"))
        devices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devices)
        root.addView(Button(this).apply { text = "연결 끊기"; setOnClickListener { Hid.disconnect() } })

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
        root.addView(toggle("타블릿을 누르는 동안 K1 입력 (펜 클릭 방식)", Cfg.tapK1) { Cfg.tapK1 = it })
        root.addView(toggle("오른쪽 위 ESC 버튼 (일시정지)", Cfg.escButton) { Cfg.escButton = it })
        root.addView(toggle("누를 때 진동", Cfg.haptic) { Cfg.haptic = it })

        // --- 도움말 ---
        root.addView(Ui.section(this, "osu! 설정 팁"))
        root.addView(Ui.note(this,
            "• osu! 키 설정을 K1 = Z, K2 = X 로 두세요(기본값).\n" +
                "• 커서가 안 움직이면 osu! 설정 > 입력에서 '원시 입력(Raw input)'을 껐다 켜 보세요.\n" +
                "• 모니터가 여러 대면 커서는 주 모니터에 맞춰집니다.\n" +
                "• 블루투스 특성상 초당 약 120번까지 위치를 보냅니다."))
        root.addView(Button(this).apply {
            text = "설정 초기화"
            setOnClickListener { Cfg.reset(); recreate() }
        })

        val scroll = ScrollView(this).apply { addView(root); isFillViewport = true }
        Ui.restyle(scroll)
        setContentView(scroll)
    }

    private fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Switch(this).apply {
        text = label; textSize = 14f; isChecked = on
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, v -> set(v) }
    }

    private fun showStatus() {
        val on = Hid.connected
        status.text = (if (on) "● " else "○ ") + Hid.status()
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
        Hid.ensure()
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
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }
}
