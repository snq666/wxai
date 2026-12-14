package com.wxgate.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private lateinit var tvA11y: TextView
    private lateinit var tvBattery: TextView
    private lateinit var tvScreen: TextView
    private lateinit var tailA11y: TextView
    private lateinit var tailBattery: TextView
    private lateinit var tailScreen: TextView

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val p = Prefs.of(requireContext())

        val etBase = view.findViewById<EditText>(R.id.et_base_url)
        val etKey = view.findViewById<EditText>(R.id.et_api_key)
        val etModel = view.findViewById<EditText>(R.id.et_model)

        etBase.setText(p.baseUrl)
        etKey.setText(p.apiKey)
        etModel.setText(p.model)

        etBase.onChanged { p.baseUrl = it }
        etKey.onChanged { p.apiKey = it }
        etModel.onChanged { p.model = it }

        tvA11y = view.findViewById(R.id.tv_a11y_sub)
        tvBattery = view.findViewById(R.id.tv_battery_sub)
        tvScreen = view.findViewById(R.id.tv_screen_sub)
        tailA11y = view.findViewById(R.id.tv_a11y_tail)
        tailBattery = view.findViewById(R.id.tv_battery_tail)
        tailScreen = view.findViewById(R.id.tv_screen_tail)

        view.findViewById<View>(R.id.row_a11y).setOnClickListener {
            val p = Prefs.of(requireContext())
            if (Shell.connected()) {
                android.widget.Toast.makeText(requireContext(), "已经连着手机了", android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // 不管配没配过，先真的去连一次（端口会变，mDNS 比记下来的地址靠谱）；
            // 连不上再决定是「填配对码」还是「告诉你为什么连不上」。
            tailA11y.text = "连接中…"
            android.widget.Toast.makeText(requireContext(), "正在连接手机…", android.widget.Toast.LENGTH_SHORT).show()
            val appCtx = requireContext().applicationContext
            Thread {
                val ok = Shell.autoConnect(appCtx)
                view.post {
                    if (!isAdded) return@post
                    tailA11y.text = if (ok) "已连接" else "去连接"
                    render()
                    if (!ok) {
                        if (!p.pairedBefore) AdbDialog.show(requireContext()) { render() }
                        else AdbHelp.show(requireContext(), Shell.lastReason) { render() }
                    }
                }
            }.start()
        }

        view.findViewById<View>(R.id.row_battery).setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:${requireContext().packageName}"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        view.findViewById<View>(R.id.row_screen).setOnClickListener { toggleKeepScreen(view) }

        view.findViewById<ChipGroup>(R.id.chips_theme).bindChoice(
            listOf(R.id.chip_theme_0, R.id.chip_theme_1, R.id.chip_theme_2),
            MainActivity.THEME_MODES.indexOf(p.themeMode).coerceAtLeast(0)
        ) { i ->
            val mode = MainActivity.THEME_MODES[i]
            p.themeMode = mode
            AppCompatDelegate.setDefaultNightMode(MainActivity.nightModeOf(mode))
        }

        render()
    }

    private fun toggleKeepScreen(view: View) {
        val ctx = requireContext()
        val p = Prefs.of(ctx)
        if (!Settings.System.canWrite(ctx)) {
            Snackbar.make(view, "先允许「修改系统设置」，回来再点一次", Snackbar.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${ctx.packageName}")
                )
            )
            return
        }
        val cr = ctx.contentResolver
        if (p.keepScreen) {
            KeepScreen.disable(ctx)
            Snackbar.make(view, "已恢复原来的休眠时间", Snackbar.LENGTH_SHORT).show()
        } else {
            KeepScreen.enable(ctx)
            Snackbar.make(view, "屏幕不会再自己熄灭；记得去系统设置关掉锁屏密码", Snackbar.LENGTH_LONG).show()
        }
        render()
    }

    private fun render() {
        val ctx = context ?: return
        val p = Prefs.of(ctx)

        val sh = Shell.granted()
        tvA11y.text = if (sh) "已连接" else "配对一次，之后自动连"
        tvA11y.setTextColor(ctx.getColor(if (sh) R.color.primary else R.color.text_muted))
        tailA11y.text = if (sh) "已连接" else "去连接"

        val pm = ctx.getSystemService(PowerManager::class.java)
        val free = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        tvBattery.text = if (free) "已在白名单里" else "避免被省电策略中途掐掉"
        tvBattery.setTextColor(ctx.getColor(if (free) R.color.primary else R.color.text_muted))
        tailBattery.text = if (free) "已完成" else "去设置"

        tvScreen.text = if (p.keepScreen) "已开启，屏幕不会自己熄灭" else "熄屏时她会停，亮屏接着回"
        tvScreen.setTextColor(ctx.getColor(if (p.keepScreen) R.color.primary else R.color.text_muted))
        tailScreen.text = if (p.keepScreen) "关闭" else "开启"
    }

    override fun onResume() {
        super.onResume()
        render()
    }
}