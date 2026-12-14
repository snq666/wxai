package com.wxgate.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.button.MaterialButton

/**
 * 五步引导：通知 → 无障碍 → 连接手机 → 后台 → 屏幕常亮。
 * 每一步都回系统设置去开，回来这里复查；全绿才能进主界面。
 * 无障碍放在连接前面：配对码浮卡就挂在这个服务上，没有它，去设置拿码就再也回不来了。
 */
class OnboardingActivity : AppCompatActivity() {

    private data class Step(
        val title: String,
        val desc: String,
        val action: String,
        val done: () -> Boolean,
        val run: () -> Unit
    )

    private lateinit var steps: List<Step>
    private var index = 0

    private lateinit var dots: LinearLayout
    private lateinit var tvStep: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvDesc: TextView
    private lateinit var tvState: TextView
    private lateinit var btnAction: MaterialButton
    private lateinit var btnNext: MaterialButton

    private val askNotif =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if ((granted || notifOn()) && index == 0) index = 1
            render()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.of(this).onboarded) {
            goMain()
            return
        }
        setContentView(R.layout.activity_onboarding)

        dots = findViewById(R.id.dots)
        tvStep = findViewById(R.id.tv_step)
        tvTitle = findViewById(R.id.tv_title)
        tvDesc = findViewById(R.id.tv_desc)
        tvState = findViewById(R.id.tv_state)
        btnAction = findViewById(R.id.btn_action)
        btnNext = findViewById(R.id.btn_next)

        steps = buildSteps()
        index = steps.indexOfFirst { !it.done() }.let { if (it < 0) 0 else it }

        btnAction.setOnClickListener { steps[index].run() }
        btnNext.setOnClickListener { next() }

        render()
    }

    override fun onResume() {
        super.onResume()
        // 刚从「修改系统设置」回来：能改了就直接把常亮打开，省一次点击
        if (Settings.System.canWrite(this) && !Prefs.of(this).keepScreen) KeepScreen.enable(this)
        // 刚从「显示在其他应用上层」回来：自动把配对码小条弹出来
        if (pendingPair && PairOverlay.canShow(this)) {
            pendingPair = false
            startPairing()
        }
        if (::steps.isInitialized) render()
    }

    private var pendingPair = false

    /** 发一条可原地回复的通知 + 跳到开发者选项；用户在下拉通知栏里填码，设置页不会被切走。 */
    private fun showPairDialog() {
        AdbDialog.show(this) { render() }
    }

    private fun startPairing() {
        // 目标体验：点一下 → 跳到无线调试 → 配对码一出现，浮条就在屏幕上等你填，不用切来切去
        val p = Prefs.of(this)
        p.pairCardWanted = true
        val svc = WxAccessibilityService.instance
        if (svc != null) {
            svc.showPairCard()
        } else {
            Toast.makeText(this, "先在「设置 → 无障碍」里打开「微信 AI 自动回复」，浮条才出得来", Toast.LENGTH_LONG).show()
        }
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
        // 顺带试一次「不打扰」：这台手机要是已经认过钥匙，根本不用配对，直接就连上了
        Thread {
            val ok = Shell.autoConnect(this)
            runOnUiThread {
                if (ok) {
                    p.pairCardWanted = false
                    WxAccessibilityService.instance?.hidePairCard()
                    render()
                }
            }
        }.start()
    }

    private fun buildSteps(): List<Step> = listOf(
        Step(
            "允许它发通知",
            "那条常驻通知是它活着的方式，也是你的开关：暂停、继续、看一眼。",
            "允许通知",
            { notifOn() },
            { askNotification() }
        ),
        Step(
            "打开「无障碍」",
            "配对码那张小卡片要靠它才嫩浮在设置页上面——不然你切过去看码，码就已经没了。\n\n" +
                "点下面的按钮，在「已下载的应用」里找到「微信 AI 自动回复」，把开关打开。",
            "去开启",
            { a11yOn() },
            { runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
        ),
        Step(
            "连接这台手机",
            "它靠 adb 干活：看屏幕、点按钮、把字敲进输入框。这一步只做一次。\n\n" +
                "① 点下面的「连接」。如果手机之前和这台电脑配过、钥匙已经放进来，它会直接连上，什么都不用填。\n" +
                "② 打开「无线调试」→ 点「使用配对码配对设备」，屏幕上会出现一个 6 位码。\n" +
                "③ 什么都不用输：码一出现，它自己读走、配对、连上。\n\n" +
                "（那个配对窗口一切后台就自己关，所以先开 App 的配对框、再去手机会更稳。）",
            "开始配对",
            { Shell.connected() },
            { startPairing() }
        ),
        Step(
            "别让系统杀掉它",
            "手机空闲时会清理后台。把它加进「不省电」名单，才能整晚在线。",
            "去设置",
            { batteryOk() },
            { requestBattery() }
        ),
        Step(
            "让屏幕别熄灭",
            "它只能看见正在显示的画面。屏幕一黑，聊天就看不见了，回复也会停。",
            "开启常亮",
            { KeepScreen.on(this) },
            { enableScreen() }
        )
    )

    private fun render() {
        val s = steps[index]
        val ok = s.done()

        tvStep.text = "${index + 1} / ${steps.size}"
        tvTitle.text = s.title
        tvDesc.text = s.desc
        tvState.text = if (ok) "已开启" else "还没开启"
        tvState.setTextColor(getColor(if (ok) R.color.primary else R.color.text_muted))
        btnAction.text = s.action
        btnAction.isEnabled = !ok
        btnNext.isEnabled = ok
        btnNext.text = if (index == steps.lastIndex) "开始使用" else "下一步"

        dots.removeAllViews()
        val size = (8 * resources.displayMetrics.density).toInt()
        val gap = (7 * resources.displayMetrics.density).toInt()
        for (i in steps.indices) {
            val v = ImageView(this)
            val lp = LinearLayout.LayoutParams(size, size)
            lp.marginEnd = gap
            v.layoutParams = lp
            v.setImageResource(
                when {
                    i < index -> R.drawable.dot_on
                    i == index -> R.drawable.dot_current
                    else -> R.drawable.dot_todo
                }
            )
            dots.addView(v)
        }
    }

    private fun next() {
        if (index < steps.lastIndex) {
            index++
            render()
        } else {
            Prefs.of(this).onboarded = true
            goMain()
        }
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun a11yOn(): Boolean {
        val s = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return s.contains("com.wxgate.app/com.wxgate.app.WxAccessibilityService")
    }

    private fun notifOn(): Boolean =
        NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun askNotification() {
        if (Build.VERSION.SDK_INT >= 33) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    private fun batteryOk(): Boolean {
        val pm = getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestBattery() {
        val uri = Uri.parse("package:$packageName")
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, uri))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun enableScreen() {
        if (!Settings.System.canWrite(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        KeepScreen.enable(this)
        render()
    }
}