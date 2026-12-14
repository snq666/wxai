package com.wxgate.app

import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.muntashirakon.adb.android.AdbMdns
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 「连接手机」弹窗 —— 跟 Shizuku 一样，只要 6 位配对码。
 *
 * 配对端口不让人填：打开弹窗时开始监听 mDNS 的 _adb-tls-pairing._tcp，
 * 手机上那个配对窗口一开，系统就会广播出当前端口，我们取「这次打开之后」最新的一条。
 * 配对成功立刻用 _adb-tls-connect._tcp 的地址连上，全程不用抄任何端口。
 */
object AdbDialog {

    /** 「找一个本机的局域网 IPv4」只作为 mDNS 拿不到地址时的兜底 host。 */
    private fun detectIp(): String {
        return try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip
                    }
                }
            }
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun human(raw: String?): String {
        val s = raw ?: return "连接失败"
        return when {
            s.contains("pairing is required", true) -> "还没配对：先配对，再连接。"
            s.contains("ECONNREFUSED", true) || s.contains("Connection refused", true) ->
                "端口关了：手机上的配对窗口已经消失，重新点「使用配对码配对设备」。"
            s.contains("SSL", true) || s.contains("handshake", true) ->
                "配对没通过：6 位码错了，或者过期了（只有两分钟）。"
            s.contains("timeout", true) || s.contains("timed out", true) ->
                "超时：确认手机和电脑在同一个 Wi-Fi。"
            else -> s
        }
    }

    fun show(ctx: Context, onDone: () -> Unit = {}) {
        // 已经连上了就别再弹配对框 —— 这就是用户看到的「我怎么又要填一遍码」
        if (Shell.connected()) {
            android.widget.Toast.makeText(ctx, "已经连着手机了", android.widget.Toast.LENGTH_SHORT).show()
            onDone()
            return
        }
        val p = Prefs.of(ctx)
        val view = android.view.LayoutInflater.from(ctx).inflate(R.layout.dialog_adb, null)
        val etCode = view.findViewById<EditText>(R.id.et_pair_code)
        val tvState = view.findViewById<TextView>(R.id.tv_adb_state)

        tvState.text = if (Shell.connected()) "已连接" else "还没连接"

        // mDNS 发现的地址：只认「打开这个弹窗之后」的新广播，避免拿到上一次的旧端口
        val openedAt = SystemClock.elapsedRealtime()
        val pairAddr = java.util.concurrent.atomic.AtomicReference<Pair<String, Int>?>(null)
        val pairAt = java.util.concurrent.atomic.AtomicLong(0L)
        val connAddr = java.util.concurrent.atomic.AtomicReference<Pair<String, Int>?>(null)
        val connAt = java.util.concurrent.atomic.AtomicLong(0L)

        val mdns = try {
            listOf(
                AdbMdns(ctx, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { addr, port ->
                    if (port > 0) {
                        pairAddr.set((addr?.hostAddress ?: detectIp()) to port)
                        pairAt.set(SystemClock.elapsedRealtime())
                        view.post {
                            if (tvState.text.contains("等") || tvState.text.contains("还没")) {
                                tvState.text = "配对端口已就绪，填 6 位码就行"
                            }
                        }
                    }
                },
                AdbMdns(ctx, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { addr, port ->
                    if (port > 0) {
                        connAddr.set((addr?.hostAddress ?: detectIp()) to port)
                        connAt.set(SystemClock.elapsedRealtime())
                    }
                }
            ).onEach { it.start() }
        } catch (_: Throwable) {
            emptyList()
        }

        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("连接手机")
            .setView(view)
            .setNegativeButton("关闭", null)
            .setPositiveButton("配对", null)
            .create()
        dlg.setOnDismissListener { mdns.forEach { runCatching { it.stop() } } }

        fun setState(s: String) = run { tvState.text = human(s) }

        fun connectTo(host: String, port: Int) {
            setState("正在连接…")
            Thread {
                val ok = Shell.connect(ctx, host, port)
                view.post {
                    if (ok) {
                        p.adbHost = host
                        p.adbPort = port
                        RunnerService.start(ctx)
                        setState("已连接")
                        dlg.dismiss()
                        onDone()
                    } else {
                        setState(Shell.state)
                        onDone()
                    }
                }
            }.start()
        }

        dlg.setOnShowListener {
            dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            etCode.requestFocus()

            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = etCode.text.toString().filter { it.isDigit() }.take(6)
                if (code.length != 6) {
                    setState("先填手机弹窗上的 6 位码")
                    return@setOnClickListener
                }
                Thread {
                    // 等一次新鲜的配对广播（最多 3 秒）：手机上的配对窗口刚开时端口才有效
                    val deadline = SystemClock.elapsedRealtime() + 3_000
                    while (SystemClock.elapsedRealtime() < deadline) {
                        if (pairAddr.get() != null && pairAt.get() >= openedAt) break
                        Thread.sleep(120)
                    }
                    val discovered = pairAddr.get()
                    if (discovered == null || pairAt.get() < openedAt) {
                        view.post {
                            setState("先打开手机上的「使用配对码配对设备」，再点配对")
                        }
                        return@Thread
                    }
                    val host = discovered.first.ifEmpty { detectIp() }
                    val port = discovered.second
                    Log2.add("adb", "配对 $host:$port")
                    view.post { setState("配对中…") }

                    val ok = Shell.pair(ctx, host, port, code)
                    if (!ok) {
                        view.post { setState(Shell.state) }
                        return@Thread
                    }

                    // 配对成功 → 找连接端口（mDNS 新广播，最多等 4 秒）
                    var found = connAddr.get()
                    val cdl = SystemClock.elapsedRealtime() + 4_000
                    while ((found == null || connAt.get() < openedAt) && SystemClock.elapsedRealtime() < cdl) {
                        Thread.sleep(150)
                        found = connAddr.get()
                    }
                    var cHost = found?.first
                    var cPort = found?.second ?: 0
                    if (cPort <= 0 && p.adbPort > 0) {
                        cHost = p.adbHost
                        cPort = p.adbPort
                    }
                    if (cPort <= 0) {
                        view.post { setState("配对成功，但没读到连接端口：把无线调试开关关掉再打开一次") }
                        return@Thread
                    }
                    val finalHost = cHost ?: host
                    val finalPort = cPort
                    view.post { setState("配对成功，正在连接…") }
                    Thread {
                        val connected = Shell.connect(ctx, finalHost, finalPort)
                        view.post {
                            if (connected) {
                                p.adbHost = finalHost
                                p.adbPort = finalPort
                                RunnerService.start(ctx)
                                setState("已连接")
                                dlg.dismiss()
                                onDone()
                            } else {
                                setState(Shell.state)
                                onDone()
                            }
                        }
                    }.start()
                }.start()
            }
        }

        dlg.show()
    }
}