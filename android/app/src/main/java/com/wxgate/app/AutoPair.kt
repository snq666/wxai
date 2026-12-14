package com.wxgate.app

import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 自动配对。
 *
 * 为什么必须这样：手机的「使用配对码配对设备」弹窗一被切到后台就销毁、端口立刻关闭，
 * 所以「抄下 6 位码、切回本 App 里填」这条路根本走不通（实测：按 HOME 再回来，弹窗已经没了）。
 * 唯一可行的做法是本 App 在后台盯着那个弹窗，看见密码就地配对 —— 用户什么都不用抄。
 *
 * 触发靠无障碍事件（Settings 是普通应用，节点树是完整的），配对与连接都在后台线程。
 */
object AutoPair {

    private val CODE = Regex("^\\d{6}$")
    private val ADDR = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3})\\s*[:：]\\s*(\\d{2,5})")

    @Volatile private var lastTryAt = 0L
    @Volatile private var busy = false
    @Volatile private var lastCode = ""

    /** 无障碍事件里调用：只在系统设置界面里找「与设备配对」那张卡片。 */
    fun look(ctx: Context, root: AccessibilityNodeInfo?) {
        Log2.add("pair", "look root=${root != null} busy=$busy")
        if (root == null || busy) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTryAt < 5_000) return

        val texts = ArrayList<String>(32)
        collect(root, texts, 0)
        if (texts.size < 3 || texts.none { CODE.matches(it.trim()) }) {
            Log2.add("pair", "看了眼设置页：${texts.size} 个文本 ${texts.take(6)}")
            return
        }
        val code = texts.firstOrNull { CODE.matches(it.trim()) }?.trim() ?: return
        val hit = texts.firstNotNullOfOrNull { ADDR.find(it) } ?: return
        val host = hit.groupValues[1]
        val port = hit.groupValues[2].toIntOrNull() ?: return
        if (port !in 1024..65535) return
        if (code == lastCode && now - lastTryAt < 60_000) return

        lastTryAt = now
        lastCode = code
        busy = true
        Log2.add("pair", "看见配对码 $code @ $host:$port，自动配对")
        Thread {
            try {
                if (!Shell.pair(ctx, host, port, code)) {
                    Log2.add("pair", "配对失败：${Shell.state}")
                    return@Thread
                }
                Log2.add("pair", "配对成功，找连接端口…")
                val conn = discover(ctx)
                if (conn == null) {
                    Log2.add("pair", "配对成功，但没找到调试端口（无线调试是不是关了？）")
                    return@Thread
                }
                val ok = Shell.connect(ctx, conn.first.ifEmpty { host }, conn.second)
                if (ok) {
                    val p = Prefs.of(ctx)
                    p.adbHost = conn.first.ifEmpty { host }
                    p.adbPort = conn.second
                    Log2.add("pair", "已连接 ${p.adbHost}:${p.adbPort}")
                    Notif.update(ctx)
                } else {
                    Log2.add("pair", "连接失败：${Shell.state}")
                }
            } catch (e: Throwable) {
                Log2.add("pair", "异常：${e.message}")
            } finally {
                busy = false
            }
        }.start()
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 12 || out.size > 200) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        for (i in 0 until node.childCount) {
            val c = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            collect(c, out, depth + 1)
        }
    }

    /** 无线调试页顶部那一行是连接端口，用 mDNS 拿，最多等 4 秒。 */
    private fun discover(ctx: Context): Pair<String, Int>? {
        val latch = CountDownLatch(1)
        val hostRef = arrayOfNulls<String>(1)
        val portRef = AtomicInteger(0)
        val mdns = try {
            AdbMdns(ctx, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { addr, port ->
                if (port > 0) {
                    addr?.hostAddress?.let { hostRef[0] = it }
                    portRef.set(port)
                    latch.countDown()
                }
            }.also { it.start() }
        } catch (_: Throwable) {
            null
        } ?: return null
        latch.await(4, TimeUnit.SECONDS)
        runCatching { mdns.stop() }
        val p = portRef.get()
        return if (p > 0) (hostRef[0] ?: "") to p else null
    }
}