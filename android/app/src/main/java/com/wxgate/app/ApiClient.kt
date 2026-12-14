package com.wxgate.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * OpenAI 兼容的 /chat/completions 调用。不引第三方库：HttpURLConnection + org.json 够用。
 */
object ApiClient {

    data class Msg(val role: String, val content: String)

    data class Outcome(val ok: Boolean, val text: String, val error: String? = null)

    fun endpoint(baseUrl: String): String {
        val b = baseUrl.trim()
        if (b.isEmpty()) return ""
        if (b.endsWith("/chat/completions")) return b
        return if (b.endsWith("/")) b + "chat/completions" else "$b/chat/completions"
    }

    fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        system: String,
        history: List<Msg>,
        userText: String,
        timeoutMs: Int = 60_000,
        rawOutput: Boolean = false,
        maxTokens: Int = 400,
        protectedRequest: Boolean = false,
        forReply: Boolean = true
    ): Outcome {
        val url = endpoint(baseUrl)
        if (url.isEmpty()) return Outcome(false, "", "接口地址没填")
        if (apiKey.isEmpty()) return Outcome(false, "", "API Key 没填")
        if (model.isEmpty()) return Outcome(false, "", "模型名没填")

        val messages = JSONArray()
        val instructions = if (forReply) system + "\n\n" + ReplyTime.context() else system
        messages.put(JSONObject().put("role", "system").put("content", instructions))
        history.forEach { messages.put(JSONObject().put("role", it.role).put("content", it.content)) }
        messages.put(JSONObject().put("role", "user").put("content", userText))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.85)
            .put("max_tokens", maxTokens.coerceIn(64, 6000))
            .put("stream", false)
            .toString()

        var conn: HttpURLConnection? = null
        return try {
            val parsed = URL(url)
            val loopback = parsed.host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]")
            if (protectedRequest && (parsed.userInfo != null || parsed.query != null || parsed.ref != null ||
                    !(parsed.protocol == "https" || (parsed.protocol == "http" && loopback)))) {
                return Outcome(false, "", "接口地址必须使用 HTTPS（手机本机接口可使用 HTTP）")
            }
            conn = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = timeoutMs
                doOutput = true
                if (protectedRequest) instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (protectedRequest && code !in 200..299) return Outcome(false, "", "接口 HTTP $code，请检查地址、模型和密钥")
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r ->
                    if (!protectedRequest) r.readText() else buildString {
                        val buf = CharArray(8192)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            if (length + n > 256_000) throw IllegalStateException("oversized response")
                            append(buf, 0, n)
                        }
                    }
                }
            } ?: ""

            if (code !in 200..299) {
                return Outcome(false, "", "HTTP $code: ${raw.take(300)}")
            }

            val json = JSONObject(raw)
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return Outcome(false, "", if (protectedRequest) "接口没有返回聊天内容" else "返回里没有 choices: ${raw.take(200)}")
            }
            val msg = choices.getJSONObject(0).optJSONObject("message")
            val content = msg?.optString("content") ?: ""
            val cleaned = if (rawOutput) content.trim().take(80_000) else clean(content)
            if (cleaned.isEmpty()) Outcome(false, "", "模型返回了空内容")
            else Outcome(true, cleaned)
        } catch (e: Exception) {
            Outcome(false, "", if (protectedRequest) "模型请求失败：${e.javaClass.simpleName}" else "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /** 模型偶尔会自带引号或换行，清一遍再发出去。 */
    private fun clean(raw: String): String {
        var s = raw.trim()
        s = s.removePrefix("\"").removeSuffix("\"")
        s = s.removePrefix("“").removeSuffix("”")
        s = s.removePrefix("「").removeSuffix("」")
        s = s.removePrefix("我：").removePrefix("我:")
        s = s.replace("\r\n", "\n").trim()
        // 多段落压成一行，避免在微信里出现一堆空行
        s = s.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        return s.take(600)
    }
}
