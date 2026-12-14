package com.wxgate.app

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 把一句话合成成 mp3。
 *
 * 走的是公开的朗读接口（有道词典的发音），不需要 key、不需要额外依赖。
 * 音色是标准女声，谈不上有感情，但清楚、能听懂；后面要更自然可以再换离线模型。
 */
object EdgeTts {

    fun synth(text: String, voice: String = "zh"): ByteArray? {
        val clean = text.trim().replace("\n", " ")
        if (clean.isEmpty()) return null
        val youdao = get("https://dict.youdao.com/dictvoice?le=zh&type=1&audio=" + URLEncoder.encode(clean, "UTF-8"))
        if (youdao != null && isMp3(youdao)) return youdao
        Log2.add("[tts] 主音源没返回音频，试备用")
        val baidu = get(
            "https://tts.baidu.com/text2audio?tex=" + URLEncoder.encode(clean.take(280), "UTF-8") +
                "&cuid=baike&lan=zh&ctp=1&pdt=301&vol=9&rate=32&per=4"
        )
        if (baidu != null && isMp3(baidu)) return baidu
        return null
    }

    private fun isMp3(b: ByteArray): Boolean {
        if (b.size < 2000) return false
        // ID3 头，或 MPEG 帧同步
        val id3 = b[0] == 0x49.toByte() && b[1] == 0x44.toByte() && b[2] == 0x33.toByte()
        val sync = (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xE0) == 0xE0
        return id3 || sync
    }

    private fun get(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 15000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                instanceFollowRedirects = true
            }
            if (conn.responseCode !in 200..299) {
                Log2.add("[tts] HTTP ${conn.responseCode}")
                return null
            }
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                var n: Int
                var total = 0
                while (input.read(buf).also { n = it } > 0) {
                    out.write(buf, 0, n)
                    total += n
                    if (total > 4 * 1024 * 1024) break
                }
            }
            out.toByteArray()
        } catch (e: Throwable) {
            Log2.add("[tts] 请求失败：${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }
}