package com.wxgate.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PersonaWizardActivity : AppCompatActivity() {
    private val modelWorker = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private lateinit var web: WebView
    private lateinit var prefs: Prefs
    private var opened = true
    private var editingNumber = 0
    private var exportText: String? = null

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val parsed = runCatching {
            val content = contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    require(out.size() + n <= 170_000)
                    out.write(chunk, 0, n)
                }
                out.toString("UTF-8").removePrefix("\uFEFF")
            } ?: error("empty file")
            WizardPersona.decode(content) ?: error("invalid card")
        }.getOrNull()
        if (parsed == null) toast("不是可导入的人格卡，或文件过大")
        else emit("personaImported", parsed.toString(), false)
    }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val content = exportText
        exportText = null
        if (uri == null || content == null) return@registerForActivityResult
        val saved = runCatching {
            contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) } ?: error("missing file")
        }.isSuccess
        toast(if (saved) "人格卡已保存（不含接口密钥）" else "无法保存人格卡")
    }

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs.of(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = MaterialToolbar(this).apply {
            title = "创建专属人格"
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationContentDescription = "返回"
            setNavigationOnClickListener { finish() }
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val url = request.url
                    val path = url.path.orEmpty().removePrefix("/")
                    val file = if (path.isEmpty()) "index.html" else path
                    val mime = files[file]
                    if (url.scheme != "https" || url.host != HOST || url.port != -1 ||
                        request.method != "GET" || mime == null) return denied()
                    return runCatching {
                        WebResourceResponse(mime, "utf-8", 200, "OK",
                            mapOf(
                                "Content-Security-Policy" to "default-src 'self'; connect-src 'none'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-src 'none'; form-action 'none'",
                                "X-Content-Type-Options" to "nosniff",
                                "Cache-Control" to "no-store"
                            ), assets.open("persona/" + file))
                    }.getOrElse { denied() }
                }
            }
            addJavascriptInterface(PageBridge(), "WxPersona")
        }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        web.loadUrl("https://" + HOST + "/index.html")
    }

    private fun denied() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(),
        ByteArrayInputStream(ByteArray(0)))

    private fun emit(target: String, vararg values: Any) {
        runOnUiThread {
            if (!opened || isFinishing) return@runOnUiThread
            val json = values.joinToString(",") {
                when (it) {
                    is JSONObject -> it.toString()
                    is Boolean -> it.toString()
                    else -> JSONObject.quote(it.toString())
                }
            }
            web.evaluateJavascript("window." + target + " && window." + target + "(" + json + ")", null)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun showApiSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset, 4, inset, 0)
        }
        fun field(label: String, value: String, type: Int): EditText = EditText(this).also {
            it.hint = label
            it.inputType = type
            it.setSingleLine(true)
            it.setText(value)
            layout.addView(it)
        }
        val base = field("接口地址（Base URL）", prefs.baseUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val model = field("模型 ID", prefs.model, InputType.TYPE_CLASS_TEXT)
        val key = field("API Key（只在 App 内使用）", prefs.apiKey, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        MaterialAlertDialogBuilder(this).setTitle("接口设置").setView(layout)
            .setMessage("与微信 AI 设置共用。出题和试聊只会请求这里配置的接口。")
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                prefs.baseUrl = base.text.toString()
                prefs.model = model.text.toString()
                prefs.apiKey = key.text.toString()
                emit("personaConfigChanged")
                toast("接口已保存，可以继续操作")
            }.show()
    }

    inner class PageBridge {
        @JavascriptInterface fun info(): String = JSONObject()
            .put("configured", prefs.baseUrl.isNotBlank() && prefs.model.isNotBlank() && prefs.apiKey.isNotBlank())
            .put("active", WizardPersona.get(prefs) != null).toString()

        @JavascriptInterface fun analyze(raw:String):String {
            if (raw.length>8_000) return "{}"
            val data=runCatching { JSONObject(raw) }.getOrNull() ?: return "{}"
            val current=data.optString("message").take(600)
            val previous=data.optJSONObject("mood")
            val now=System.currentTimeMillis()
            val old=DialogueEvidence.Mood(previous?.optString("lane","neutral") ?: "neutral",
                (previous?.optInt("level") ?: 0).coerceIn(0,4),
                (previous?.optLong("at") ?: 0).coerceIn(0L,now),
                (previous?.optInt("quiet") ?: 0).coerceIn(0,2))
            val next=DialogueEvidence.nextMood(old,current,now)
            val events=DialogueEvidence.relationship(current).map { JSONObject().put("type",it.kind).put("quote",it.quote) }
            return JSONObject().put("events",JSONArray(events))
                .put("mood",JSONObject().put("lane",next.lane).put("level",next.level).put("at",next.at).put("quiet",next.quiet)
                    .put("label",DialogueEvidence.moodLabel(next)).put("hint",DialogueEvidence.tone(next))).toString()
        }

        @JavascriptInterface fun configure() = runOnUiThread { if (opened && !isFinishing) showApiSettings() }

        @JavascriptInterface fun activeCard() = runOnUiThread {
            WizardPersona.library(prefs).firstOrNull { it.active }?.let {
                editingNumber = it.number
                emit("personaImported", it.data.toString(), true, it.number.toString())
            }
                ?: toast("还没有应用过创建器人格")
        }

        @JavascriptInterface fun applyCard(content: String) = runOnUiThread {
            val card = WizardPersona.decode(content)
            if (card == null) {
                toast("人格卡格式不正确")
                return@runOnUiThread
            }
            MaterialAlertDialogBuilder(this@PersonaWizardActivity).setTitle("应用为当前微信 AI 人格？")
                .setMessage("自动回复会使用这张人格卡。原来的手填设置不会被覆盖；这个操作不会发送消息，也不会自动打开自动回复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("应用") { _, _ ->
                    val origin = card.optInt("_editingLocalCard", 0).takeIf { it == editingNumber } ?: 0
                    card.remove("_editingLocalCard")
                    val number = WizardPersona.install(prefs, card, origin)
                    setResult(RESULT_OK)
                    toast("人格卡${number}已应用")
                    finish()
                }.show()
        }

        @JavascriptInterface fun importFile() = runOnUiThread {
            if (opened && !isFinishing) importLauncher.launch(arrayOf("application/json", "text/plain"))
        }

        @JavascriptInterface fun exportFile(content: String) = runOnUiThread {
            if (opened && !isFinishing && WizardPersona.decode(content) != null) {
                exportText = content
                exportLauncher.launch("wxai-persona.json")
            }
        }

        @JavascriptInterface fun copyText(text: String) = runOnUiThread {
            if (text.length <= 100_000) {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("微信 AI 人格", text))
            }
        }

        @JavascriptInterface fun model(id: String, body: String) {
            fun finishWith(ok: Boolean, message: String) =
                emit("personaModelResult", id, JSONObject().put("ok", ok).put(if (ok) "text" else "error", message))
            if (!Regex("^[a-zA-Z0-9_-]{1,40}$").matches(id) || body.length > 72_000) return
            val input = runCatching { JSONObject(body) }.getOrNull()
            if (input == null || input.optString("system").length !in 1..52_000 || input.optString("user").length !in 1..64_000) {
                finishWith(false, "请求数据无效")
                return
            }
            if (!busy.compareAndSet(false, true)) {
                finishWith(false, "还有一个请求正在运行")
                return
            }
            if (modelWorker.isShutdown) { busy.set(false); return }
            runCatching {
                modelWorker.execute {
                    val result = try {
                        ApiClient.chat(prefs.baseUrl,prefs.apiKey,prefs.model,input.optString("system"),emptyList(),
                            input.optString("user"),timeoutMs=input.optInt("timeout",55_000).coerceIn(5_000,100_000),
                            rawOutput=true,maxTokens=input.optInt("tokens",500),protectedRequest=true,
                            forReply=input.optBoolean("forReply",false))
                    } finally { busy.set(false) }
                    val key = prefs.apiKey
                    val answer = if (key.isNotBlank()) result.text.replace(key,"[已隐藏]") else result.text
                    finishWith(result.ok, if (result.ok) answer else result.error ?: "接口请求失败")
                }
            }.onFailure { busy.set(false) }
        }
    }

    override fun onDestroy() {
        opened = false
        modelWorker.shutdownNow()
        if (::web.isInitialized) {
            web.removeJavascriptInterface("WxPersona")
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val HOST = "appassets.androidplatform.net"
        private val files = mapOf(
            "index.html" to "text/html", "style.css" to "text/css", "app.mjs" to "text/javascript",
            "quiz.mjs" to "text/javascript", "variety.mjs" to "text/javascript",
            "relationship.mjs" to "text/javascript", "mobile-api.mjs" to "text/javascript"
        )
    }
}
