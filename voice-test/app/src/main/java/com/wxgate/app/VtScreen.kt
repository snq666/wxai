package com.wxgate.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * 语音测试用的一点点屏幕能力：截屏、输入栏定位。
 * （刻意做得很小：这个 App 只验证「能不能用回环线把 TTS 声音送进微信的麦克风」。）
 */
object VtScreen {

    fun capture(): ByteArray? {
        val png = Shell.png(25_000)
        return if (png != null && png.size > 4096 && png[0] == 0x89.toByte() && png[1] == 0x50.toByte()) png else null
    }

    fun decode(png: ByteArray): Bitmap? = try {
        BitmapFactory.decodeByteArray(png, 0, png.size)
    } catch (e: Throwable) {
        null
    }

    /**
     * 找输入栏那条浅色长条：返回 intArrayOf(中心x, 中心y, 左边缘, 右边缘)。
     * 判据和主程序一致：最长的连续近白像素段，宽度 0.55w..0.92w，取最靠下的一条。
     */
    fun inputPill(png: ByteArray): IntArray? {
        val bmp = decode(png) ?: return null
        val w = bmp.width
        val h = bmp.height
        val minLen = (w * 0.55).toInt()
        val maxLen = (w * 0.92).toInt()
        var bestLen = 0
        var bestY = 0
        var bestL = 0
        var y = (h * 0.55).toInt()
        val yEnd = (h * 0.995).toInt()
        while (y < yEnd) {
            var run = 0
            var startX = -1
            var rowBest = 0
            var rowL = 0
            var x = 0
            while (x < w) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val light = r > 243 && g > 243 && b > 243 &&
                    Math.abs(r - g) < 8 && Math.abs(g - b) < 8
                if (light) {
                    if (startX < 0) startX = x
                    run += 3
                } else {
                    if (run > rowBest) {
                        rowBest = run
                        rowL = startX
                    }
                    run = 0
                    startX = -1
                }
                x += 3
            }
            if (run > rowBest) {
                rowBest = run
                rowL = startX
            }
            if (rowBest in minLen..maxLen && rowL > (w * 0.02).toInt()) {
                bestLen = rowBest
                bestY = y
                bestL = rowL
            }
            y += 3
        }
        if (bestLen < minLen) return null
        return intArrayOf(bestL + bestLen / 2, bestY, bestL, bestL + bestLen)
    }
}