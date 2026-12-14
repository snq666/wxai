package com.wxgate.app

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * 电脑端的语音合成桥：手机把要说的句子 POST 给电脑，电脑用 VoiceStudio 合成 mp3 再回传。
 *
 * 走局域网 HTTP，不经过 USB——因为手机的 Type-C 口被外置声卡占着，数据线插不进去。
 */
object PcVoice {

    private const val DEFAULT_URL = "http://192.168.137.1:3910"

    /**
     * 电脑的候选地址。手机不插线时走热点或局域网，插线时走 adb 反向隧道，
     * 三种情况都可能出现，所以逐个探活，谁先应答就用谁。
     */
    private val FALLBACKS = listOf(
        "http://127.0.0.1:3910",
        "http://192.168.137.1:3910",
        "http://172.26.50.219:3910",
    )

    @Volatile private var goodBase = ""
    @Volatile private var goodAt = 0L

    private fun candidates(ctx: Context): List<String> {
        val pref = Prefs.of(ctx).pcUrl.trim().trimEnd('/')
        val list = ArrayList<String>()
        if (pref.isNotEmpty()) list.add(pref)
        if (System.currentTimeMillis() - goodAt < 120_000 && goodBase.isNotEmpty()) list.add(goodBase)
        FALLBACKS.forEach { if (it !in list) list.add(it) }
        return list
    }

    private fun alive(base: String): Boolean = try {
        val conn = (URL("$base/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1_200
            readTimeout = 1_500
        }
        val ok = conn.responseCode == 200
        conn.disconnect()
        ok
    } catch (_: Throwable) {
        false
    }

    private fun baseUrl(ctx: Context): String {
        val list = candidates(ctx)
        val cached = list.firstOrNull { it == goodBase && System.currentTimeMillis() - goodAt < 120_000 }
        if (cached != null) return cached
        for (b in list) {
            if (alive(b)) {
                goodBase = b
                goodAt = System.currentTimeMillis()
                return b
            }
        }
        return list.first()
    }

    /** 合成一句，拿 wav 字节；失败时立刻重试一次，仍失败返回 null（调用方回落到打字）。 */
    fun synth(ctx: Context, text: String): ByteArray? {
        var last: ByteArray? = null
        for (attempt in 1..2) {
            last = synthOnce(ctx, text, attempt)
            if (last != null) return last
            if (attempt == 1) {
                Log2.add("[voice] 合成失败，马上再试一次")
                goodAt = 0L // 下次重新探活，防止地址变了还死磕旧地址
                try { Thread.sleep(250) } catch (_: InterruptedException) { return null }
            }
        }
        return last
    }

    private fun synthOnce(ctx: Context, text: String, attempt: Int): ByteArray? {
        val base = baseUrl(ctx)
        val body = """{"text":${jsonQuote(text)}}""".toByteArray(Charsets.UTF_8)
        var conn: HttpURLConnection? = null
        return try {
            val t0 = System.currentTimeMillis()
            conn = (URL("$base/say").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8_000
                readTimeout = 120_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "audio/wav")
            }
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code != 200) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(200).orEmpty()
                Log2.add("[voice] 电脑合成失败 HTTP $code（第 $attempt 次）$err")
                null
            } else {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size < 2000) {
                    Log2.add("[voice] 电脑回的音频太小（${bytes.size} 字节，第 $attempt 次），不用")
                    null
                } else {
                    Log2.add("[voice] 电脑合成好了 ${bytes.size / 1024}KB，用了 ${System.currentTimeMillis() - t0}ms（第 $attempt 次）")
                    bytes
                }
            }
        } catch (e: Throwable) {
            Log2.add("[voice] 连不上电脑（$base，第 $attempt 次）：${e.message}")
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /** 探一下电脑在不在，给设置页用。 */
    fun ping(ctx: Context): String {
        val base = baseUrl(ctx)
        return try {
            val conn = (URL("$base/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 6_000
            }
            val code = conn.responseCode
            val body = if (code == 200) conn.inputStream.bufferedReader().use { it.readText() } else ""
            conn.disconnect()
            if (code == 200) "电脑在：$body" else "电脑回了 HTTP $code"
        } catch (e: Throwable) {
            "连不上 $base：${e.message}"
        }
    }

    private fun jsonQuote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}