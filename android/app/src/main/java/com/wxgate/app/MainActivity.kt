package com.wxgate.app

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    private lateinit var pill: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        // 先定外观，再建界面，避免闪一下白
        AppCompatDelegate.setDefaultNightMode(nightModeOf(Prefs.of(this).themeMode))
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        pill = findViewById(R.id.tv_pill)

        findViewById<ImageButton>(R.id.btn_theme).setOnClickListener {
            val p = Prefs.of(this)
            p.themeMode = if (isDark()) "light" else "dark"
            AppCompatDelegate.setDefaultNightMode(nightModeOf(p.themeMode))
        }

        val nav = findViewById<BottomNavigationView>(R.id.nav)
        // M3 的底栏自带一层 surfaceContainer 灰底，改成纸白，和卡片同色
        nav.background = ColorDrawable(getColor(R.color.surface))
        nav.setOnItemSelectedListener { item ->
            switchTo(item.itemId)
            true
        }

        if (savedInstanceState == null) {
            nav.selectedItemId = R.id.tab_home
        }

        // 上次是开着的话，回来接着跑
        if (Prefs.of(this).enabled) {
            RunnerService.start(this)
            reconnectAdb()
        }

    }

    /** 进程重启后 adb 连接会断，凭上次记下的地址自动重连一次。 */
    private fun reconnectAdb() {
        if (Shell.connected()) return
        Thread {
            Shell.autoConnect(applicationContext)
            runOnUiThread { refreshPill() }
        }.start()
    }

    /**
     * 四页只建一次，之后靠 show/hide 切换。
     * 之前每次点都用 replace + 淡入淡出，要重新 inflate 一整页（十来个输入框），所以发飘。
     */
    private fun switchTo(itemId: Int) {
        val tag = tagOf(itemId)
        val fm = supportFragmentManager
        val ft = fm.beginTransaction().setReorderingAllowed(true)
        for (f in fm.fragments) {
            if (f.isVisible) ft.hide(f)
        }
        val existing = fm.findFragmentByTag(tag)
        if (existing != null) {
            ft.show(existing)
        } else {
            ft.add(R.id.container, create(itemId), tag)
        }
        ft.commit()
    }

    private fun tagOf(itemId: Int): String = when (itemId) {
        R.id.tab_persona -> "persona"
        R.id.tab_auto -> "auto"
        R.id.tab_settings -> "settings"
        else -> "home"
    }

    private fun create(itemId: Int): Fragment = when (itemId) {
        R.id.tab_persona -> PersonaFragment()
        R.id.tab_auto -> AutoFragment()
        R.id.tab_settings -> SettingsFragment()
        else -> HomeFragment()
    }

    override fun onResume() {
        android.util.Log.i(
            "WXDBG",
            "ping=" + Shell.available() + " granted=" + Shell.granted() +
                " enabled=" + Prefs.of(this).enabled + " " + Shell.describe()
        )
        super.onResume()
        refreshPill()
    }

    /** 状态页一改开关，顶上的胶囊也要跟着变。 */
    fun refreshPill() {
        val on = Prefs.of(this).enabled && RunnerService.running && Shell.granted()
        pill.text = if (on) "运行中" else "暂停中"
        pill.setTextColor(getColor(if (on) R.color.primary else R.color.text_muted))
    }

    private fun isDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    companion object {
        fun nightModeOf(mode: String): Int = when (mode) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }

        val THEME_MODES = listOf("system", "light", "dark")
    }
}