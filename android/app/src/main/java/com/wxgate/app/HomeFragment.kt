package com.wxgate.app

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar

class HomeFragment : Fragment(R.layout.fragment_home) {

    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            main.postDelayed(this, 2000)
        }
    }

    private lateinit var vDot: View
    private lateinit var tvState: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvGap: TextView
    private lateinit var tvBeat: TextView
    private lateinit var tvLog: TextView
    private lateinit var sw: MaterialSwitch
    private lateinit var cardWarn: View
    private lateinit var tvWarnTitle: TextView
    private lateinit var tvWarnSub: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        vDot = view.findViewById(R.id.v_dot)
        tvState = view.findViewById(R.id.tv_state)
        tvCount = view.findViewById(R.id.tv_count)
        tvGap = view.findViewById(R.id.tv_gap)
        tvBeat = view.findViewById(R.id.tv_beat)
        tvLog = view.findViewById(R.id.tv_log)
        sw = view.findViewById(R.id.sw_enabled)
        cardWarn = view.findViewById(R.id.card_warn)
        tvWarnTitle = view.findViewById(R.id.tv_warn_title)
        tvWarnSub = view.findViewById(R.id.tv_warn_sub)

        val p = Prefs.of(requireContext())
        sw.isChecked = p.enabled
        sw.onChanged { on ->
            Prefs.of(requireContext()).enabled = on
            Log2.add("ui", if (on) "开关：开启" else "开关：关闭")
            if (on) {
                RunnerService.start(requireContext())
                val pp = Prefs.of(requireContext())
                // 配过一次就不再弹配对框：钥匙已经在 App 私有目录里，这里只需要「连」
                if (!Shell.connected()) {
                    val appCtx = requireContext().applicationContext
                    android.widget.Toast.makeText(requireContext(), "正在连接手机…", android.widget.Toast.LENGTH_SHORT).show()
                    Thread {
                        val ok = Shell.autoConnect(appCtx)
                        view.post {
                            if (!isAdded) return@post
                            render()
                            if (!ok) {
                                if (!pp.pairedBefore) AdbDialog.show(requireContext()) { render() }
                                else AdbHelp.show(requireContext(), Shell.lastReason) { render() }
                            }
                        }
                    }.start()
                }
            } else {
                RunnerService.stop(requireContext())
            }
            Notif.update(requireContext())
            render()
        }

        view.findViewById<View>(R.id.btn_open_wx).setOnClickListener {
            // 手机上开过「应用双开」时，按包名拉起会被小米拦成「选择用哪个微信」。
            // 直接点名启动普通微信的主界面，就跳过那个弹窗。
            val explicit = Intent().apply {
                component = ComponentName(WxTree.WECHAT_PKG, "com.tencent.mm.ui.LauncherUI")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching { startActivity(explicit) }.isSuccess ||
                runCatching {
                    startActivity(requireContext().packageManager.getLaunchIntentForPackage(WxTree.WECHAT_PKG)!!)
                }.isSuccess
            if (!started) {
                Snackbar.make(view, "打不开微信，请从桌面手动打开", Snackbar.LENGTH_LONG).show()
            }
        }

        view.findViewById<View>(R.id.btn_dump).setOnClickListener {
            Snackbar.make(view, "正在看屏幕…", Snackbar.LENGTH_SHORT).show()
            Thread {
                val r = RunnerService.lookOnce(requireContext())
                view.post {
                    if (isAdded) Snackbar.make(requireView(), r, Snackbar.LENGTH_LONG).show()
                }
            }.start()
        }

        render()
    }

    private fun render() {
        val ctx = context ?: return
        val p = Prefs.of(ctx)
        val sh = Shell.granted()
        val on = p.enabled && sh && RunnerService.running

        vDot.setBackgroundResource(if (on) R.drawable.dot_on else R.drawable.dot_off)
        tvState.text = when {
            !p.enabled -> "已暂停"
            !Shell.connected() -> "还没连上手机"
            !sh -> "还没连接手机"
            !RunnerService.running -> "启动中"
            else -> "运行中"
        }

        cardWarn.visibility = when {
            p.enabled && !sh -> View.VISIBLE
            p.enabled && sh && RunnerService.running && !RunnerService.wxInFront -> View.VISIBLE
            else -> View.GONE
        }
        if (p.enabled && sh && RunnerService.running && !RunnerService.wxInFront) {
            // 最常见的误会：以为坏了，其实是微信不在前台，引擎根本看不见聊天。
            tvWarnTitle.text = "微信不在前台"
            tvWarnSub.text = "它只能看见正在显示的聊天。切回微信那个窗口，它就继续回。"
        } else {
            tvWarnTitle.text = "还差一步"
            tvWarnSub.text = "还没连上手机。去「设置 → 连接手机」配对一次。"
        }

        tvCount.text = "${p.countToday()}"
        tvGap.text = "${p.minIntervalSec} 秒"
        tvBeat.text = when {
            p.heartbeatSec <= 0 -> "关闭"
            p.heartbeatSec < 60 -> "${p.heartbeatSec} 秒"
            else -> "${p.heartbeatSec / 60} 分"
        }

        val log = Log2.dump()
        val logText = if (log.isBlank()) "（还没有记录）" else log.lines().takeLast(14).joinToString("\n")
        if (tvLog.text?.toString() != logText) tvLog.text = logText

        (activity as? MainActivity)?.refreshPill()
    }

    override fun onResume() {
        super.onResume()
        render()
        main.postDelayed(tick, 2000)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(tick)
    }
}