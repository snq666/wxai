package com.wxgate.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * 「看屏幕」这一层：截屏 → 离线中文 OCR → 猜出这页是什么聊天、最后一条对方说了什么。
 *
 * 微信屏蔽了无障碍，所以只能从像素里读。规则是按微信 8.x 的聊天页写的，很朴素但够用：
 * 标题在顶部居中；气泡要么贴左（对方）要么贴右（自己）。
 */
object ScreenChat {

    data class Line(val text: String, val l: Int, val t: Int, val r: Int, val b: Int) {
        val cx: Int get() = (l + r) / 2
    }

    data class Bubble(val text: String, val mine: Boolean, val top: Int, val bottom: Int)

    data class Chat(
        val title: String,
        val bubbles: List<Bubble>,
        val width: Int,
        val height: Int
    ) {
        val lastOther: Bubble? get() = bubbles.lastOrNull { !it.mine }
        val lastMine: Bubble? get() = bubbles.lastOrNull { it.mine }
    }

    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /** 截屏，返回 PNG 字節；失败返回 null。 */
    fun capture(): ByteArray? {
        val png = Shell.png(25_000)
        return if (png != null && isPng(png)) png else null
    }

    private fun isPng(b: ByteArray): Boolean =
        b.size > 4096 && b[0] == 0x89.toByte() && b[1] == 0x50.toByte()

    fun decode(png: ByteArray): Bitmap? = try {
        BitmapFactory.decodeByteArray(png, 0, png.size)
    } catch (e: Throwable) {
        null
    }

    /**
     * 输入栏是不是「按住 说话」的语音模式。
     * 语音模式下输入栏是个按住才录音的按钮，点它永远不会弹键盘 —— 必须先切回键盘模式。
     */
    fun holdToTalk(png: ByteArray): Boolean {
        val bmp = decode(png) ?: return false
        val h = bmp.height
        return try {
            val bar = Bitmap.createBitmap(bmp, 0, (h * 0.90f).toInt(), bmp.width, (h * 0.09f).toInt())
            val small = Bitmap.createScaledBitmap(bar, (bar.width * 0.62f).toInt(), (bar.height * 0.62f).toInt(), true)
            val r = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)), 8, TimeUnit.SECONDS)
            val t = r.text.replace(" ", "")
            t.contains("按住") || t.contains("说话")
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * 键盘弹着时，输入栏（键盘正上方那条）里现在写着什么。
     * 用来避免「AI 把你自己正在打的草稿清掉」：框里有字又不是我们放的，就让这一轮先等着。
     */
    fun inputBarText(png: ByteArray): String {
        val bmp = decode(png) ?: return ""
        val h = bmp.height
        return try {
            // 输入栏在键盘正上方，位置随键盘高度浮动：取 0.56~0.68 这一条（够宽，能盖住大多数输入法高度）
            val y0 = (h * 0.56f).toInt()
            val band = Bitmap.createBitmap(bmp, 0, y0, bmp.width, (h * 0.12f).toInt())
            val small = Bitmap.createScaledBitmap(
                band, (band.width * 0.72f).toInt(), (band.height * 0.72f).toInt(), true
            )
            val r = Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)), 8, TimeUnit.SECONDS)
            r.text.replace(" ", "").replace("\n", "").trim()
        } catch (e: Throwable) {
            ""
        }
    }

    /**
     * 一次 OCR 同时判断「这句话发出去了没有」：
     * 整屏文字里出现这段话、且输入栏那一条里已经没有它（或者输入栏是空的），就算发出去了。
     * 以前这里要截两次屏、跑两次 OCR（allText + inputBarText），一条消息光确认就花 3 秒。
     */
    fun sentCheck(png: ByteArray, key: String): Boolean {
        val bmp = decode(png) ?: return false
        val scale = 0.62f
        val small = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt(),
            (bmp.height * scale).toInt(),
            true
        )
        val result = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)), 20, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            Log2.add("[ocr] 发送确认失败：${e.message}")
            return false
        }
        val h = small.height.toFloat()
        val barTop = h * 0.56f
        val barBottom = h * 0.68f
        val full = StringBuilder()
        val bar = StringBuilder()
        for (block in result.textBlocks) {
            for (ln in block.lines) {
                val t = ln.text.replace(" ", "")
                full.append(t)
                val cy = ln.boundingBox?.centerY()?.toFloat() ?: -1f
                if (cy in barTop..barBottom) bar.append(t)
            }
        }
        val whole = full.toString().filter { it.isLetterOrDigit() }
        val inBar = bar.toString().filter { it.isLetterOrDigit() }
        if (key.length >= 2) {
            if (!inBar.contains(key) && whole.contains(key)) return true
            return inBar.isEmpty()
        }
        return inBar.isEmpty()
    }

    /** 整屏文字（配对码这类系统界面用），返回所有行拼成的文本 */
    fun allText(bitmap: Bitmap): String {
        val scale = 0.8f
        val small = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt(),
            (bitmap.height * scale).toInt(),
            true
        )
        val img = InputImage.fromBitmap(small, 0)
        val result = try {
            Tasks.await(recognizer.process(img), 20, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            Log2.add("[ocr] 识别失败：${e.message}")
            return ""
        }
        val sb = StringBuilder()
        for (block in result.textBlocks) for (ln in block.lines) sb.append(ln.text).append('\n')
        return sb.toString()
    }
    fun read(bitmap: Bitmap, bottomRatio: Float = 0.93f): Chat? {
        // 缩到 62% 再认字：字够大，识别快一倍多（1440 宽 → 892 宽），耗时从 ~740ms 降到 ~300ms
        val scale = 0.62f
        val small = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt(),
            (bitmap.height * scale).toInt(),
            true
        )
        val img = InputImage.fromBitmap(small, 0)
        val result = try {
            Tasks.await(recognizer.process(img), 25, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            Log2.add("[ocr] 识别失败：${e.message}")
            return null
        }
        val inv = 1f / scale

        val w = bitmap.width
        val h = bitmap.height
        val lines = ArrayList<Line>()
        for (block in result.textBlocks) {
            for (ln in block.lines) {
                val box = ln.boundingBox ?: continue
                val txt = ln.text.trim()
                if (txt.isEmpty()) continue
                lines.add(Line(txt, (box.left * inv).toInt(), (box.top * inv).toInt(), (box.right * inv).toInt(), (box.bottom * inv).toInt()))
            }
        }
        if (lines.isEmpty()) return null

        val title = pickTitle(lines, w, h) ?: return null
        val bubbles = pickBubbles(lines, w, h, bitmap, bottomRatio)
        return Chat(title, bubbles, w, h)
    }

    private fun pickTitle(lines: List<Line>, w: Int, h: Int): String? {
        // 标题栏固定在顶部 3%~8%；再往下是系统「已连接到无线调试」之类的横幅，不能当标题
        val top = lines.filter { it.b < h * 0.085 && it.t > h * 0.02 }
        if (top.isEmpty()) return null
        // 标题是顶部最靠中间的那一行；右侧「…」和左侧返回键不会被误选
        return top.minByOrNull { kotlin.math.abs(it.cx - w / 2) }?.text
    }

    private fun pickBubbles(lines: List<Line>, w: Int, h: Int, bmp: Bitmap, bottom: Float): List<Bubble> {
        // 键盘弹起时它自己的按键也会被 OCR 读成文字（"符 123中类 发送" 这种），把正文区截短
        val body = lines.filter { it.t > h * 0.10 && it.b < h * bottom }
        if (body.isEmpty()) return emptyList()

        val out = ArrayList<Bubble>()
        for (ln in body.sortedBy { it.t }) {
            // 系统提示（时间、撤回、进群提示）居中，且窄
            val centered = kotlin.math.abs(ln.cx - w / 2) < w * 0.06
            if (centered) continue
            if (ln.text.matches(Regex("^\\d{1,2}:\\d{2}$"))) continue

            // 谁的泡泡：靠颜色判，不靠位置。
            // 以前按「文字左边缘 > 屏宽 30%」猜自己，结果长回复明明靠右、却因为字太长而起点偏左，
            // 被当成对方说的 —— 于是它对着自己的话一直回，一句「你在干嘛」能刷出二十条。
            val mine = isGreenBubble(bmp, ln)
            // 对方的气泡一定是白底；图片（截图、表情包）里的字不带白底。
            // 不然聊天里发过的截图会被 OCR 当成「对方说的话」，AI 会去回一张图里的「190119」。
            if (!mine && !isWhiteBubble(bmp, ln)) continue
            // 聊天里发过的截图会被 OCR 读成字（配对码「190119」、设置页的「无线调试」）。
            // 纯数字串和这些界面词不当消息看，否则 AI 会去回一张图。
            if (!mine) {
                val t = ln.text.trim()
                if (t.matches(Regex("^\\d{4,10}$"))) continue
                if (t in setOf("无线调试", "已连接", "已连接到无线调试", "取消", "确定", "配对", "IP 地址和端口")) continue
                if (t.contains("无线调试")) continue
            }
            val prev = out.lastOrNull()
            val gap = ln.t - (prev?.bottom ?: -10_000)
            if (prev != null && prev.mine == mine && gap < (ln.b - ln.t) * 2) {
                out[out.size - 1] = prev.copy(
                    text = prev.text + ln.text,
                    bottom = ln.b
                )
            } else {
                out.add(Bubble(ln.text, mine, ln.t, ln.b))
            }
        }
        // 太短的多半是头像旁的昵称/符号，噪音
        return out.filter { it.text.length >= 1 }
    }

    /**
     * 微信自己的气泡是浅绿（#95EC69 一类），对方的是白/浅灰。
     *
     * 不看位置、也不只看文字左边那一列：长句换行后第二行的左边缘几乎贴着气泡边，
     * 往左取 12px 早就出界了，于是回落到「左边缘 > 屏宽 30%」的几何判断 —— 这正是
     * 「自己回自己、一句能刷二十条」的根源。改成扫描这一整行的底色，绿像素够多就是自己的。
     */
    /**
     * 对方的气泡是纯白（#FFFFFF），聊天背景是浅灰（#EDEDED 左右）。
     * 只认「非常白」的像素，就能把截图、图片消息里的字挡在外面。
     */
    private fun isWhiteBubble(bmp: Bitmap, ln: Line): Boolean {
        val y0 = (ln.t - 4).coerceAtLeast(0)
        val y1 = (ln.b + 4).coerceAtMost(bmp.height - 1)
        val x0 = (ln.l - 12).coerceAtLeast(0)
        val x1 = (ln.r + 12).coerceAtMost(bmp.width - 1)
        var white = 0
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r > 248 && g > 248 && b > 248) white++
                x += 3
            }
            y += 3
        }
        // 白底像素占比够高才算气泡；截图/图片只有零星白点
        val total = ((x1 - x0) / 3 + 1) * ((y1 - y0) / 3 + 1)
        return white > (total * 0.08).toInt() && white > 30
    }

    private fun isGreenBubble(bmp: Bitmap, ln: Line): Boolean {
        val y0 = (ln.t - 4).coerceAtLeast(0)
        val y1 = (ln.b + 4).coerceAtMost(bmp.height - 1)
        val x1 = (bmp.width * 0.94).toInt()
        var green = 0
        var y = y0
        while (y <= y1) {
            var x = 2
            while (x < x1) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (g > 170 && g - r > 25 && g - b > 35) green++
                x += 4
            }
            y += 4
        }
        // 绿像素足够多就是自己发的；偶尔取样落在气泡外（气泡被顶栏挡住、截图时机不对）时，
        // 用「文字右边缘贴近屏幕右侧」兜底 —— 微信把自己的消息靠在右边、对方的靠在左边。
        return green > 40 || (green == 0 && ln.r > bmp.width * 0.80)
    }

    /**
     * 找「输入栏」这条浅色长条，返回 intArrayOf(中心x, 中心y, 左边缘, 右边缘)。
     * 判据：一行里最长的连续近白像素段，宽度落在 0.55w..0.92w（太短是气泡，太长是底部手势白条）。
     * 输入栏永远在气泡下面，所以取「最靠下」的那一条。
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

    /** 底部是不是首页的四宫格 tab 栏（微信/通讯录/发现/我）。 */
    fun bottomTabs(png: ByteArray): Boolean {
        val bmp = decode(png) ?: return false
        val w = bmp.width
        val h = bmp.height
        val y0 = (h * 0.93f).toInt().coerceIn(0, h - 2)
        val hh = (h - y0).coerceAtLeast(2)
        val band = try {
            Bitmap.createBitmap(bmp, 0, y0, w, hh)
        } catch (e: Throwable) {
            return false
        }
        val small = Bitmap.createScaledBitmap(
            band,
            (w * 0.5f).toInt().coerceAtLeast(8),
            (hh * 0.5f).toInt().coerceAtLeast(4),
            true
        )
        val t = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)), 8, TimeUnit.SECONDS).text
        } catch (e: Throwable) {
            ""
        }
        return t.contains("通讯录") || t.contains("发现") || t.contains("微信")
    }
}