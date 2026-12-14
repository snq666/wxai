package com.wxgate.app

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.io.File

class WxAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: WxAccessibilityService? = null
        const val ACTION_CLIP = "com.wxgate.app.action.CLIP"
        const val ACTION_GESTURE = "com.wxgate.app.action.GESTURE"
    }

    private val clipReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == ACTION_GESTURE) {
                val x = intent.getIntExtra("x", -1).toFloat()
                val y = intent.getIntExtra("y", -1).toFloat()
                if (x >= 0 && y >= 0) {
                    val ok = gestureTap(x, y)
                    Log2.add("ges", "手势点($x,$y)=$ok")
                }
                return
            }
            val txt = intent?.getStringExtra("t") ?: return
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("wx", txt))
                Log2.add("clip", "写入 ${txt.length} 字")
            } catch (e: Throwable) {
                Log2.add("clip", "失败：${e.message}")
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var beat: Runnable? = null

    private var pairCard: android.view.View? = null

    fun showPairCard() {
        if (pairCard != null) return
        val dp = resources.displayMetrics.density
        fun n(v: Int) = (v * dp).toInt()
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(n(18), n(16), n(18), n(16))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = n(18).toFloat()
                setColor(0xFFFFFFFF.toInt())
                setStroke(n(1), 0xFFE6E6E6.toInt())
            }
        }
        root.addView(android.widget.TextView(this).apply {
            text = "输入手机上的 6 位配对码"
            textSize = 15f
            setTextColor(0xFF111111.toInt())
        })
        val input = android.widget.EditText(this).apply {
            hint = "6 位数字"
            textSize = 17f
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            setPadding(n(10), n(10), n(10), n(10))
        }
        root.addView(input, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = n(8) })
        val row = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
        }
        val close = android.widget.TextView(this).apply {
            text = "关闭"
            textSize = 14f
            setTextColor(0xFF555555.toInt())
            setPadding(n(12), n(10), n(12), n(10))
            setOnClickListener { hidePairCard() }
        }
        val go = android.widget.TextView(this).apply {
            text = "配对"
            textSize = 14f
            setTextColor(0xFF3D4B5B.toInt())
            setPadding(n(14), n(10), n(14), n(10))
            setOnClickListener {
                val code = input.text.toString().trim()
                if (code.length != 6) {
                    android.widget.Toast.makeText(this@WxAccessibilityService, "配对码是 6 位数字", android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                text = "配对中…"
                Thread {
                    val ok = Pairer.pairAndConnect(this@WxAccessibilityService, code)
                    android.os.Handler(mainLooper).post {
                        android.widget.Toast.makeText(
                            this@WxAccessibilityService,
                            if (ok) "配对成功，已经连上" else "没配上：码过期了，重新要一次",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        if (ok) hidePairCard()
                    }
                }.start()
            }
        }
        row.addView(close)
        row.addView(go)
        root.addView(row)

        val lp = android.view.WindowManager.LayoutParams(
            n(320), -2,
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            y = n(64)
            softInputMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        try {
            (getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).addView(root, lp)
            pairCard = root
            input.requestFocus()
        } catch (e: Throwable) {
            Log2.add("adm", "浮条没加上：${e.message}")
        }
    }

    fun hidePairCard() {
        val v = pairCard ?: return
        pairCard = null
        runCatching {
            (getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager).removeView(v)
        }
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this

        // 配对浮条：用无障碍叠加层（TYPE_ACCESSIBILITY_OVERLAY）。这类窗口是给辅助功能用的，
        // 能盖在系统设置之上，也不会像普通浮层那样被 MIUI 按策略隐藏。
        try {
            val prefs = Prefs.of(this)
            if (prefs.pairCardWanted && !prefs.onboarded) showPairCard()
        } catch (_: Throwable) {
        }
        Log2.add("svc", "无障碍已连接")
        if (Prefs.of(this).enabled) RunnerService.start(this)
        // 无障碍服务在微信这个用户空间里是「活着的应用」，可以直接写剪贴板，
        // 不用像 ClipActivity 那样起一个 Activity 把微信的焦点抢走（一抢键盘就收，对面就看不到"正在输入"）。
        try {
            registerReceiver(clipReceiver, IntentFilter().apply {
                addAction(ACTION_CLIP)
                addAction(ACTION_GESTURE)
            }, RECEIVER_EXPORTED)
        } catch (e: Throwable) {
            Log2.add("clip", "注册失败：${e.message}")
        }
        Notif.update(this)
        scheduleBeat()
    }

    private var lastEvLogAt = 0L
    private var lastSettingsDumpAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        val t = android.os.SystemClock.elapsedRealtime()
        if (t - lastEvLogAt > 1000) {
            lastEvLogAt = t
            Log2.add("ev", "事件 $pkg type=${event.eventType}")
        }
        // 调试/兜底：systemui 的事件最频繁，借它当节拍器，把「设置」窗口的文字落盘看看
        if (t - lastSettingsDumpAt > 5000) {
            lastSettingsDumpAt = t
            try {
                val ws = try { windows } catch (e: Throwable) { null }
                val head = if (ws == null) "windows=null" else ws.joinToString(" | ") { w ->
                    val r = try { w.root } catch (e: Throwable) { null }
                    (r?.packageName?.toString() ?: "no-root") + "@" + w.type
                }
                val txt = "WINDOWS: " + head + "\n" + settingsTexts().joinToString("\n")
                openFileOutput("a11y_settings.txt", MODE_PRIVATE).use {
                    it.write((System.currentTimeMillis().toString() + "\n" + txt).toByteArray())
                }
            } catch (_: Throwable) {
            }
        }
        if (pkg.startsWith("com.android.settings") && pkg != packageName) {
            val root = try {
                rootInActiveWindow
            } catch (_: Throwable) {
                null
            }
            AutoPair.look(this, root)
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        beat?.let { main.removeCallbacks(it) }
        Notif.cancel(this)
        Log2.add("svc", "无障碍已断开")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        beat?.let { main.removeCallbacks(it) }
        super.onDestroy()
    }

    /** 低频巡检：只在开启且屏幕亮着时补看一眼，空闲时基本不耗电。 */
    fun scheduleBeat() {
        beat?.let { main.removeCallbacks(it) }
        beat = null
        val sec = Prefs.of(this).heartbeatSec
        if (sec <= 0) return
        val r = object : Runnable {
            override fun run() {
                // 看门狗：开关是开着的、引擎却没在跑，就把它拉起来。
                // 装完新版本、系统清理后台、进程被杀，都会走到这里。
                val p = Prefs.of(this@WxAccessibilityService)
                if (p.enabled && !RunnerService.running) {
                    Log2.add("svc", "引擎没在跑，重新拉起")
                    RunnerService.start(this@WxAccessibilityService)
                } else {
                    RunnerService.wake()
                }
                main.postDelayed(this, sec * 1000L)
            }
        }
        beat = r
        main.postDelayed(r, sec * 1000L)
    }

    /** 把当前微信界面的节点树写到文件并复制到剪贴板，用来对着真实节点调解析。 */
    fun dumpNow() {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        if (pkg != WxTree.WECHAT_PKG) {
            toast("先切到微信的聊天页，再点通知里的「导出结构」")
            return
        }
        val text = try {
            WxTree.dump(root)
        } catch (e: Exception) {
            "dump 失败：" + e.javaClass.simpleName + " " + e.message
        }
        val dir = getExternalFilesDir(null) ?: filesDir
        val f = File(dir, "wx-tree.txt")
        val ok = try {
            f.writeText(text)
            true
        } catch (e: Exception) {
            false
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("wx-tree", text))
        Log2.add("dump", if (ok) "已写 ${f.absolutePath}（${text.length} 字符）并复制" else "写文件失败，已复制到剪贴板")
        toast(if (ok) "结构已导出到 wx-tree.txt，并复制到剪贴板" else "已复制到剪贴板（写文件失败）")
        Notif.update(this)
    }

    /**
     * 把「设置」那个窗口里的文字全抓出来。配对码弹窗就在 com.android.settings 里。
     *
     * 注意：不能等 onAccessibilityEvent —— 实测这台机器只推 systemui 的事件，
     * 设置页一条事件都不来；但 windows 里确实能看到那个窗口，所以主动去读。
     */
    fun settingsTexts(): List<String> {
        val out = ArrayList<String>()
        val ws = try {
            windows
        } catch (e: Throwable) {
            null
        } ?: return out
        for (w in ws) {
            val root = try {
                w.root
            } catch (e: Throwable) {
                null
            } ?: continue
            val pkg = root.packageName?.toString() ?: ""
            if (!pkg.startsWith("com.android.settings")) continue
            collectTexts(root, out, 0)
        }
        return out
    }

    private fun collectTexts(
        n: android.view.accessibility.AccessibilityNodeInfo?,
        out: MutableList<String>,
        depth: Int
    ) {
        if (n == null || depth > 24 || out.size > 300) return
        val t = n.text?.toString()?.trim()
        if (!t.isNullOrEmpty()) out.add(t)
        val cd = n.contentDescription?.toString()?.trim()
        if (!cd.isNullOrEmpty()) out.add(cd)
        for (i in 0 until n.childCount) {
            val c = try {
                n.getChild(i)
            } catch (e: Throwable) {
                null
            }
            collectTexts(c, out, depth + 1)
        }
    }

    fun toast(msg: String) {
        main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    /**
     * 按文字点一个控件。微信自己的界面读不到（它把树摘干净了），
     * 但系统弹窗（权限框、选择框）是正常 UI，用来点「始终允许」这类按钮。
     */
    fun clickByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val hits = try {
            root.findAccessibilityNodeInfosByText(text)
        } catch (e: Exception) {
            null
        } ?: return false
        for (hit in hits) {
            var node: android.view.accessibility.AccessibilityNodeInfo? = hit
            var depth = 0
            while (node != null && depth < 4) {
                if (node.isClickable && node.isEnabled) {
                    val ok = try {
                        node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                    } catch (e: Exception) {
                        false
                    }
                    if (ok) return true
                }
                node = node.parent
                depth++
            }
        }
        return false
    }

    /**
     * 按文字点一下屏幕上的那个位置（真手指按下，不是 ACTION_CLICK）。
     * Compose 弹窗对 ACTION_CLICK 有时不认，手势最老实。
     */
    fun tapByText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val hits = try {
            root.findAccessibilityNodeInfosByText(text)
        } catch (e: Exception) {
            null
        } ?: return false
        val rect = android.graphics.Rect()
        for (hit in hits) {
            hit.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue
            val path = android.graphics.Path().apply {
                moveTo(rect.exactCenterX(), rect.exactCenterY())
            }
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(
                    android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60)
                )
                .build()
            val ok = try {
                dispatchGesture(gesture, null, null)
            } catch (e: Exception) {
                false
            }
            Log2.add("sh", "手势点「$text」(${rect.exactCenterX()},${rect.exactCenterY()})=$ok")
            if (ok) return true
        }
        return false
    }

    /** 直接在手势坐标点一下（绕开节点树，用来验证免 shell 的可行性）。 */
    fun gestureTap(x: Float, y: Float): Boolean {
        val path = android.graphics.Path().apply { moveTo(x, y) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return try {
            dispatchGesture(gesture, null, null)
        } catch (e: Exception) {
            Log2.add("ges", "dispatchGesture 异常：${e.message}")
            false
        }
    }
}