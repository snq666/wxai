package com.wxgate.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 屏幕读码配对：等系统那个「使用配对码配对设备」窗口出现，截屏认出 6 位码，
 * 再自己找配对端口、配对、连接 —— 用户一个键都不用敲。
 *
 * 用录屏权限而不是浮层，是因为 MIUI 会把后台应用的浮层按策略隐藏掉，
 * 而录屏只要能看见屏幕就够了。
 */
class PairScanService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        @Volatile var running = false
    }

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: android.hardware.display.VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())
    private val done = AtomicBoolean(false)
    private var tries = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) {
            stopSelf(); return START_NOT_STICKY
        }
        running = true
        startForeground(7, notification("正在读取配对码…"))
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projection = mgr.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { finish() }
        }, handler)
        startReader()
        handler.postDelayed({ if (!done.get()) { Log2.add("[scan] 两分钟没读到配对码，放弃"); finish() } }, 120_000)
        return START_NOT_STICKY
    }

    private fun startReader() {
        val p = projection ?: return
        val wm = getSystemService(WindowManager::class.java)
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        val w = dm.widthPixels
        val h = dm.heightPixels
        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = p.createVirtualDisplay(
            "pairscan", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, handler
        )
        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = img.planes[0]
                val rowStride = plane.rowStride
                val pixelStride = plane.pixelStride
                val width = rowStride / pixelStride
                val bmp = Bitmap.createBitmap(width, img.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = if (width > img.width) Bitmap.createBitmap(bmp, 0, 0, img.width, img.height) else bmp
                onFrame(cropped)
            } catch (e: Throwable) {
                Log2.add("[scan] 取帧失败：${e.message}")
            } finally {
                img.close()
            }
        }, handler)
    }

    private fun onFrame(bmp: Bitmap) {
        if (done.get()) return
        tries++
        if (tries % 3 != 0) return          // 每三帧认一次，别把 CPU 吃满
        Thread {
            val text = ScreenChat.allText(bmp)
            val code = Regex("(?<!\\d)(\\d{6})(?!\\d)").findAll(text)
                .map { it.groupValues[1] }
                .firstOrNull { it != "000000" }
            if (code == null) return@Thread
            Log2.add("[scan] 读到配对码 $code，开始配对")
            val ok = Pairer.pairAndConnect(applicationContext, code)
            Log2.add("[scan] 配对" + if (ok) "成功" else "失败：${Shell.state}")
            if (ok) {
                done.set(true)
                handler.post { notifyDone(); finish() }
            }
        }.start()
    }

    private fun notifyDone() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(7, notification("已经连上手机了"))
    }

    private fun finish() {
        handler.removeCallbacksAndMessages(null)
        runCatching { vd?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        vd = null; reader = null; projection = null
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("pair", "配对", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return Notification.Builder(this, "pair")
            .setContentTitle("微信 AI")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .build()
    }
}