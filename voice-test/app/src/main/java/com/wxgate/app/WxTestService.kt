package com.wxgate.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import java.io.File
import java.util.concurrent.Executors

/**
 * 在后台把「按住说话 + 放声音」这一整套跑完。
 *
 * 为什么必须是前台服务：Activity 一退到后台，HyperOS 三秒多就把进程冻住
 * （日志里能看到 visible->invisible(3506ms) -> idle），倒计时都走不完。
 * 前台服务带常驻通知，进程不会被冻，才能一边切到微信一边执行 shell。
 */
class WxTestService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, notif("准备中…"))
        val text = intent?.getStringExtra("text").orEmpty().ifBlank { "测试语音" }
        val secs = (intent?.getIntExtra("secs", 8) ?: 8).coerceIn(3, 30)
        worker.execute { runFlow(text, secs) }
        return START_NOT_STICKY
    }

    private fun notif(title: String): Notification {
        val ch = "vt"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(ch) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(ch, "语音测试", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, VoiceTestActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, ch)
            .setContentTitle("微信语音测试")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun setNotif(t: String) {
        try {
            (getSystemService(NotificationManager::class.java)).notify(NOTIF_ID, notif(t))
        } catch (_: Throwable) {
        }
    }

    private fun maxVolume() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            Log2.add("[audio] 当前媒体音量 ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}（不自动改）")
        } catch (e: Throwable) {
            Log2.add("[audio] 读音量失败：${e.message}")
        }
    }

    /** 播放电脑合成好的中文 wav（系统 TTS 在这台机器上初始化 code=-1，用不了） */
    private fun speak(tag: String) {
        val candidates = listOfNotNull(
            File(filesDir, "voice.wav"),
            getExternalFilesDir(null)?.let { File(it, "voice.wav") }
        )
        val wav = candidates.firstOrNull { it.exists() && it.length() > 2_000 }
        if (wav == null) {
            Log2.add("[audio] 没有 voice.wav —— 先把 wav 推进来")
            return
        }
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(wav.absolutePath)
                prepare()
                setOnCompletionListener { Log2.add("[audio] 播完 $tag") }
                start()
            }
            Log2.add("[audio] 播放 ${wav.name}（${wav.length()} 字节，${player?.duration ?: 0}ms）")
        } catch (e: Throwable) {
            Log2.add("[audio] 播放失败：${e.message}")
        }
    }

    private fun runFlow(text: String, secs: Int) {
        try {
            if (!Shell.connected()) {
                Log2.add("[run] adb 未连接，先连…")
                Shell.autoConnect(applicationContext)
            }
            if (!Shell.connected()) {
                Log2.add("[run] adb 连不上：${Shell.lastReason}")
                done()
                return
            }
            maxVolume()

            val total = 8
            for (i in total downTo 1) {
                Log2.add("[run] $i 秒后开始，现在切到微信的聊天页")
                setNotif("$i 秒后开始，切到微信聊天页")
                Thread.sleep(1000)
            }

            val png = VtScreen.capture()
            if (png == null) {
                Log2.add("[run] 截屏失败")
                done(); return
            }
            val pill = VtScreen.inputPill(png)
            if (pill == null) {
                Log2.add("[run] 屏幕上没找到输入栏（还在微信聊天页吗？）")
                done(); return
            }
            Log2.add("[run] 输入栏 @${pill[0]},${pill[1]} 左=${pill[2]} 右=${pill[3]}")

            val vx = pill[2] + 40
            val vy = pill[1]
            Log2.add("[run] 点语音图标 ($vx,$vy)")
            Shell.run("input tap $vx $vy", 6_000)
            Thread.sleep(800)

            val holdMs = secs * 1000L
            setNotif("按住 ${secs} 秒并放声音…")
            Log2.add("[run] 按住 ${secs} 秒…")
            val t = Thread {
                val r = Shell.run("input swipe ${pill[0]} $vy ${pill[0]} $vy $holdMs", holdMs + 12_000)
                Log2.add("[run] 按住结束 ${r.text.trim().take(40)}")
            }
            t.start()
            Thread.sleep(600)
            Log2.add("[run] 开始放声音（微信此刻正在录）")
            speak("voice-" + System.currentTimeMillis())
            Thread.sleep((holdMs - 800L).coerceAtLeast(600L))
            t.join()
            Log2.add("[run] 松手，等微信把语音发出去")
            Thread.sleep(1500)

            val after = VtScreen.capture()
            if (after != null) {
                try {
                    File("/sdcard/vt_after.png").writeBytes(after)
                } catch (_: Throwable) {
                }
                try {
                    File(filesDir, "vt_after.png").writeBytes(after)
                } catch (_: Throwable) {
                }
                Log2.add("[run] 截图已存（${after.size} 字节）")
            }
            Log2.add("[run] 结束：回微信看有没有多出一条语音气泡")
        } catch (e: Throwable) {
            Log2.add("[run] 出错：${e.javaClass.simpleName} ${e.message}")
        }
        done()
    }

    private fun done() {
        setNotif("结束")
        worker.execute {
            Thread.sleep(1200)
            stopForeground(true)
            stopSelf()
        }
    }

    override fun onDestroy() {
        try {
            player?.release()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 11

        fun start(ctx: Context, text: String, secs: Int) {
            val i = Intent(ctx, WxTestService::class.java)
            i.putExtra("text", text)
            i.putExtra("secs", secs)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }
}