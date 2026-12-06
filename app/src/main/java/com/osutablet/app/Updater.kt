package com.osutablet.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 앱 안에서 새 버전을 확인하고 설치한다(컨트롤 패드와 같은 방식).
 * GitHub 'latest' 릴리스의 version.json 과 osu-tablet.apk 를 받는다.
 * 저장소가 비공개일 때는 받을 수 없으므로 조용히 넘어가고, 공개로 바꿨을 때 업데이트된다.
 */
object Updater {
    const val BASE = "https://github.com/jkyou1127-ship-it/tablet/releases/download/latest/"
    private const val APK = "osu-tablet.apk"
    private const val ACTION = "com.osutablet.app.INSTALL_STATUS"
    private const val RECHECK_MS = 10 * 60 * 1000L
    private var lastCheck = 0L
    private var receiverRegistered = false

    class Info(val code: Int, val name: String, val notes: String)

    fun parse(json: String): Info {
        val o = JSONObject(json)
        return Info(o.getInt("versionCode"), o.optString("versionName"), o.optString("notes"))
    }

    fun installedCode(ctx: Context): Int =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()

    fun installedName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    /** 첫 화면이 보일 때마다 조용히 확인한다(10분에 한 번까지). 없거나 실패하면 아무것도 띄우지 않는다. */
    fun autoCheck(a: Activity) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastCheck != 0L && now - lastCheck < RECHECK_MS) return
        lastCheck = now
        check(a, silent = true)
    }

    fun check(a: Activity, silent: Boolean = false) {
        Thread {
            val info = runCatching { parse(String(fetch(BASE + "version.json"))) }.getOrNull()
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                when {
                    info == null -> if (!silent) toast(a, "업데이트를 확인하지 못했습니다. 인터넷 연결을 확인하거나, 저장소가 공개 상태인지 확인하세요")
                    info.code <= installedCode(a) -> if (!silent) toast(a, "최신 버전입니다 (${installedName(a)})")
                    silent && Cfg.autoUpdate -> {
                        toast(a, "새 버전 ${info.name}을(를) 내려받아 설치합니다")
                        download(a)
                    }
                    else -> UpdateDialog.show(a, info) { onProgress, onDone -> download(a, onProgress, onDone) }
                }
            }
        }.start()
    }

    private fun fetch(url: String, onProgress: (Int) -> Unit = {}): ByteArray {
        // 캐시된 옛 파일을 받지 않도록 주소에 시각을 붙인다. 릴리스 파일은 다른 주소로 넘겨 주므로 따라간다.
        var c = URL(url + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
        var hops = 0
        while (true) {
            c.connectTimeout = 10000; c.readTimeout = 30000; c.instanceFollowRedirects = true
            val code = c.responseCode
            if (code in 300..399 && hops < 5) {
                val next = c.getHeaderField("Location") ?: error("HTTP $code")
                c.disconnect(); hops++
                c = URL(URL(url), next).openConnection() as HttpURLConnection
                continue
            }
            if (code != 200) { c.disconnect(); error("HTTP $code") }
            break
        }
        try {
            val total = c.contentLength
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            c.inputStream.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (total > 0) onProgress(out.size() * 100 / total)
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }

    private fun download(a: Activity, onProgress: (Int) -> Unit = {}, onDone: (String?) -> Unit = {}) {
        Thread {
            val result = runCatching {
                val apk = fetch(BASE + APK) { p -> a.runOnUiThread { onProgress(p) } }
                install(a.applicationContext, apk)
            }
            a.runOnUiThread {
                val error = result.exceptionOrNull()?.let { it.message ?: "알 수 없는 오류" }
                onDone(error)
                if (error != null) toast(a, "업데이트에 실패했습니다: $error")
            }
        }.start()
    }

    /**
     * 시스템 설치 화면을 띄운다. 처음에는 '이 출처 허용'을 물을 수 있다.
     * 안드로이드 12 이상에서는 이 앱이 스스로 설치한 적이 있으면(두 번째 업데이트부터) 확인 없이 설치된다.
     */
    private fun install(ctx: Context, apk: ByteArray) {
        registerReceiver(ctx)
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite(APK, 0, apk.size.toLong()).use { out ->
                out.write(apk)
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ACTION).setPackage(ctx.packageName), flags)
            session.commit(pi.intentSender)
        }
    }

    private fun registerReceiver(ctx: Context) {
        if (receiverRegistered) return
        receiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                        runCatching { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {}
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {}   // 사용자가 취소
                    else -> toast(c, "설치하지 못했습니다 ($status): " +
                        (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""))
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            ctx.registerReceiver(receiver, IntentFilter(ACTION))
        }
    }

    private fun toast(c: Context, text: String) = Toast.makeText(c, text, Toast.LENGTH_LONG).show()
}
