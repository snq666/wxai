package com.wxgate.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * 盯着配对码看。
 *
 * 手机上的「使用配对码配对设备」弹窗一出现，就用无障碍把里面的 6 位码读出来，
 * 立刻配对 + 连接。用户不用抄码、不用切回 App、不用输任何东西——
 * 因为那个弹窗一切后台就会自己关掉，抄码这条路本来就走不通。
 */
object PairWatch {

    private const val TIMEOUT_MS = 180_000L
    private const val STEP_MS = 400L

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var running = false
    private var startedAt = 0L
    private var tick: Runnable? = null
    private var lastCode = ""
    private var lastDumpAt = 0L

    fun isRunning(): Boolean = running

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (running) return
        running = true
        startedAt = SystemClock.elapsedRealtime()
        lastCode = ""
        Log2.add("pw", "开始盯配对码")
        val r = object : Runnable {
            override fun run() {
                if (!running) return
                val now = SystemClock.elapsedRealtime()
                if (now - startedAt > TIMEOUT_MS) {
                    stop()
                    Log2.add("pw", "等太久了，先不盯了")
                    return
                }
                val svc = WxAccessibilityService.instance
                if (svc == null) {
                    main.postDelayed(this, 1000L)
                    return
                }
                val texts = try {
                    svc.settingsTexts()
                } catch (e: Throwable) {
                    emptyList()
                }
                val code = pick(texts)
                if (code != null && code != lastCode) {
                    lastCode = code
                    stop()
                    Log2.add("pw", "读到配对码 $code，开始配对")
                    Thread {
                        val ok = Pairer.pairAndConnect(app, code)
                        Log2.add("pw", if (ok) "自动配对成功" else "自动配对失败：" + Shell.state)
                    }.start()
                    return
                }
                if (now - lastDumpAt > 4000) {
                    lastDumpAt = now
                    Log2.add(
                        "pw",
                        if (texts.isEmpty()) "还在等配对弹窗"
                        else "看到 ${texts.size} 段文字：" + texts.take(5).joinToString(" / ")
                    )
                }
                main.postDelayed(this, STEP_MS)
            }
        }
        tick = r
        main.post(r)
    }

    fun stop() {
        running = false
        tick?.let { main.removeCallbacks(it) }
        tick = null
    }

    /** 6 位数字单独成段最可靠；「WLAN 配对码 123456」这种整句也要认。 */
    private fun pick(texts: List<String>): String? {
        for (t in texts) {
            val s = t.trim()
            if (s.length == 6 && s.all { it.isDigit() }) return s
        }
        for (t in texts) {
            val m = Regex("(?<!\\d)(\\d{6})(?!\\d)").find(t) ?: continue
            if (t.contains("配对") || t.contains("WLAN") || t.contains("代码") || t.contains("码")) {
                return m.groupValues[1]
            }
        }
        return null
    }
}