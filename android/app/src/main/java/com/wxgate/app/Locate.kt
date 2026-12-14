package com.wxgate.app

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.TextRecognizer
import java.util.concurrent.TimeUnit
import com.google.android.gms.tasks.Tasks

/**
 * 专门用来在「聊天列表页」上按文字找会话行，取代盲点坐标。
 * 之所以单独放一个文件：ScreenChat 里的识别器是 private，扩展太多容易踩到作用域。
 */
object Locate {

    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    /** 返回命中行的中心点（原图坐标）；找不到返回 null。 */
    fun byText(png: ByteArray, target: String): Pair<Int, Int>? {
        val bmp = ScreenChat.decode(png) ?: return null
        val scale = 0.62f
        val small = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt(),
            (bmp.height * scale).toInt(),
            true
        )
        val res = try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(small, 0)), 25, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            Log2.add("[ocr] 定位失败：${e.message}")
            return null
        }
        val inv = 1f / scale
        val want = target.trim()
        if (want.isEmpty()) return null
        for (block in res.textBlocks) {
            for (ln in block.lines) {
                val box = ln.boundingBox ?: continue
                val t = ln.text.trim()
                if (t.isEmpty()) continue
                // 标题可能被 OCR 认成「大号 15:14」或少了几个字，用包含关系兜底
                if (t == want || t.contains(want) || (t.length >= 2 && want.contains(t))) {
                    return (box.centerX() * inv).toInt() to (box.centerY() * inv).toInt()
                }
            }
        }
        // 兜底：简体/繁体、相似字经常被认错（文件传输助手 → 文件传輸助手）。
        // 按「命中字符占比」找最像的一行，够像才点，免得点到别的会话。
        var best: Triple<Int, Int, Double>? = null
        for (block in res.textBlocks) {
            for (ln in block.lines) {
                val box = ln.boundingBox ?: continue
                val t = ln.text.trim()
                if (t.length < 2) continue
                val hit = want.count { c -> t.contains(c) }
                val score = hit.toDouble() / want.length
                if (score < 0.75) continue
                if (best == null || score > best!!.third) {
                    best = Triple((box.centerX() * inv).toInt(), (box.centerY() * inv).toInt(), score)
                }
            }
        }
        return best?.let { it.first to it.second }
    }
}