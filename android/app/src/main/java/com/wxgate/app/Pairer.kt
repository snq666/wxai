package com.wxgate.app

import android.content.Context
import android.os.SystemClock
import io.github.muntashirakon.adb.android.AdbMdns
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

/**
 * 配对 + 连接的一整条流程。
 *
 * 为什么要有它：手机上的「使用配对码配对设备」一离开就失效，所以用户必须在那个弹窗还开着的时候
 * 把 6 位码送进来 —— 走通知栏就地回复（下拉通知栏不算切走应用）。这段流程就是「拿到码之后的事」：
 * 听 mDNS 的配对端口 → 配对 → 再听连接端口 → 连上。
 */
object Pairer {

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

    private class Found(var host: String, var port: Int)

    /** 监听某个 mDNS 服务，等到一个「调用之后才出现」的端口。 */
    private fun listen(ctx: Context, service: String, waitMs: Long, since: Long): Found? {
        val ref = AtomicReference<Found?>(null)
        val at = AtomicReference(0L)
        val latch = CountDownLatch(1)
        val mdns = try {
            AdbMdns(ctx, service) { addr, port ->
                if (port > 0) {
                    val host = addr?.hostAddress ?: detectIp()
                    if (host.isNotEmpty()) {
                        ref.set(Found(host, port))
                        at.set(SystemClock.elapsedRealtime())
                        latch.countDown()
                    }
                }
            }.also { it.start() }
        } catch (_: Throwable) {
            return null
        }
        try {
            val deadline = SystemClock.elapsedRealtime() + waitMs
            while (SystemClock.elapsedRealtime() < deadline) {
                val f = ref.get()
                if (f != null && at.get() >= since) return f
                latch.await(120, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            val f = ref.get()
            return if (f != null && at.get() >= since) f else null
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { mdns.stop() }
        }
    }

    /**
     * 用 6 位码完成配对并连接。调用时手机上的配对弹窗必须还开着。
     * 返回 true 表示已经连上。
     */
    fun pairAndConnect(ctx: Context, code: String): Boolean {
        val p = Prefs.of(ctx)
        val since = SystemClock.elapsedRealtime()
        Log2.add("adb", "收到配对码，开始找配对端口")
        val pair = listen(ctx, AdbMdns.SERVICE_TYPE_TLS_PAIRING, 6_000, since)
        if (pair == null) {
            Shell.state = "没找到配对端口：手机上的「使用配对码配对设备」窗口是不是已经关了？"
            Log2.add("adb", "没找到配对端口")
            return false
        }
        Log2.add("adb", "配对 ${pair.host}:${pair.port}")
        if (!Shell.pair(ctx, pair.host, pair.port, code)) {
            return false
        }
        Log2.add("adb", "配对成功，找连接端口")
        val conn = listen(ctx, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 6_000, since)
            ?: if (p.adbPort > 0) Found(p.adbHost.ifEmpty { pair.host }, p.adbPort) else null
        if (conn == null) {
            Shell.state = "配对成功，但没读到连接端口：把无线调试关掉再打开"
            return false
        }
        val ok = Shell.connect(ctx, conn.host, conn.port)
        if (ok) {
            p.adbHost = conn.host
            p.adbPort = conn.port
            p.paired = true
            p.pairCardWanted = false
            WxAccessibilityService.instance?.hidePairCard()
            RunnerService.start(ctx)
        }
        return ok
    }
}