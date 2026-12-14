package com.wxgate.app

import android.app.Activity
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * 语音发送技术的独立验证 App（包名 com.wxgate.voicetest，和主程序共存、互不影响）。
 *
 * 验证的链路：
 *   手机耳机口 → 回环线 → 手机麦克风口
 *   我们放一段 TTS 声音出去，微信同时在「按住 说话」录音，
 *   于是微信把这段合成音频当成「你说话的录音」录进去并发出去。
 *
 * 所以这个 App 只做三件事：会截屏找输入栏、会往耳机口放声音、会替你在「按住 说话」上按住 N 秒。
 */
class VoiceTestActivity : Activity() {

    private lateinit var sayEdit: EditText
    private lateinit var secEdit: EditText
    private lateinit var logView: TextView
    private lateinit var statusView: TextView
    private lateinit var resultView: TextView
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        Log2.onChanged { runOnUiThread { renderLog() } }

        tts = TextToSpeech(this) { code ->
            ttsReady = code == TextToSpeech.SUCCESS
            if (ttsReady) {
                val r = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                val ok = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                if (!ok) {
                    Log2.add("[tts] 系统没有中文语音包，只能放出杂音/英文")
                }
                tts?.setSpeechRate(1.0f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        Log2.add("[tts] 开始播放 $utteranceId")
                    }

                    override fun onDone(utteranceId: String?) {
                        Log2.add("[tts] 播放结束 $utteranceId")
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        Log2.add("[tts] 播放出错 $utteranceId")
                    }
                })
                Log2.add("[tts] 语音引擎就绪（${tts?.engines?.joinToString() ?: "?"}）")
            } else {
                Log2.add("[tts] 语音引擎初始化失败 code=$code")
            }
            runOnUiThread { updateStatus() }
        }
        runOnUiThread { updateStatus() }
        Log2.add("[ui] 语音测试准备好了。用法：先连 adb，再点「完整测试」，然后在倒计时里切到微信聊天页")

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Log2.add("[ui] 申请麦克风权限…")
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7)
        }

        // 外部用广播下指令：am broadcast -a com.wxgate.voicetest.DO --es do SEND
        // 好处是微信可以一直在前台，不用把测试 App 叫到前面来
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context?, it: android.content.Intent?) {
                val what = it?.getStringExtra("do").orEmpty().uppercase(Locale.ROOT)
                it?.getStringExtra("say")?.takeIf { s -> s.isNotBlank() }?.let { s ->
                    runOnUiThread { sayEdit.setText(s) }
                }
                it?.getStringExtra("sec")?.toIntOrNull()?.let { s ->
                    runOnUiThread { secEdit.setText(s.toString()) }
                }
                Log2.add("[ui] 广播指令：$what")
                when (what) {
                    "SEND", "FULL" -> fullTest()
                    "ECHO" -> echoCheck()
                    "DEVICES" -> worker.execute { dumpDevices() }
                    "PLAY" -> worker.execute { maxVolume(); speakNow(sayEdit.text.toString(), "manual") }
                    "CONNECT" -> doConnect()
                }
            }
        }
        val filter = android.content.IntentFilter("com.wxgate.voicetest.DO")
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(rx, filter)
        }

        // 让脚本能指挥这个 App：am start -n com.wxgate.voicetest/com.wxgate.app.VoiceTestActivity --es do ECHO
        val what = intent?.getStringExtra("do")?.uppercase(Locale.ROOT).orEmpty()
        if (what.isNotEmpty()) {
            Log2.add("[ui] 收到指令：$what")
            when (what) {
                "CONNECT" -> doConnect()
                "ECHO" -> echoCheck()
                "FULL" -> fullTest()
                "PLAY" -> worker.execute { maxVolume(); speakNow(sayEdit.text.toString(), "manual") }
                "DEVICES" -> worker.execute { dumpDevices() }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val what = intent.getStringExtra("do")?.uppercase(Locale.ROOT).orEmpty()
        if (what.isEmpty()) return
        Log2.add("[ui] 收到指令：$what")
        when (what) {
            "CONNECT" -> doConnect()
            "ECHO" -> echoCheck()
            "FULL" -> fullTest()
            "PLAY" -> worker.execute { maxVolume(); speakNow(sayEdit.text.toString(), "manual") }
            "DEVICES" -> worker.execute { dumpDevices() }
        }
    }

    // ---------- 界面 ----------

    private fun buildUi(): ViewGroup {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(12))
            setBackgroundColor(Color.WHITE)
        }
        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#333333"))
            text = "adb：未连接"
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(statusView)

        resultView = TextView(this).apply {
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#B00020"))
            text = ""
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(resultView)

        root.addView(label("要说的话"))
        sayEdit = EditText(this).apply {
            setText("这是一条用回环线送进微信的语音，听到就说明通了")
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(false)
        }
        root.addView(sayEdit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72)))

        root.addView(label("按住几秒（建议比语音长 2 秒以上）"))
        secEdit = EditText(this).apply {
            setText("8")
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(secEdit)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(button("连接 adb") { doConnect() }, weight())
        row.addView(button("试听") { speakOnly() }, weight())
        row.addView(button("完整测试") { fullTest() }, weight())
        root.addView(row)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        row2.addView(button("回声自检（关键）") { echoCheck() }, weight())
        row2.addView(button("看看音频设备") { dumpDevices() }, weight())
        root.addView(row2)

        root.addView(label("日志（同时写进 logcat，tag=WxGate）"))
        logView = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#222222"))
            setBackgroundColor(Color.parseColor("#F4F4F4"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this)
        scroll.addView(logView)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 12f
        setTextColor(Color.parseColor("#777777"))
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        textSize = 14f
        setOnClickListener {
            Log2.add("[ui] 点了「$t」")
            onClick()
        }
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun updateStatus() {
        val adb = if (Shell.connected()) "已连接 ${Shell.host}:${Shell.port}" else "未连接（${Shell.state}）"
        val t = if (ttsReady) "就绪" else "未就绪"
        statusView.text = "adb：$adb　语音引擎：$t"
    }

    private fun renderLog() {
        logView.text = Log2.dump()
        (logView.parent as? ScrollView)?.post {
            (logView.parent as? ScrollView)?.fullScroll(ScrollView.FOCUS_DOWN)
        }
        updateStatus()
    }

    /** 大字结论 + 追加落盘（耳机占着 USB 口时拿不到 adb，只能靠屏幕和文件） */
    private fun showResult(t: String) {
        Log2.add("[结果] $t")
        runOnUiThread { resultView.text = t }
        try {
            val f = File(getExternalFilesDir(null) ?: filesDir, "result.txt")
            f.appendText("${java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(java.util.Date())} $t\n")
        } catch (_: Throwable) {
        }
    }

    // ---------- 动作 ----------

    private fun doConnect() {
        worker.execute {
            try {
                Log2.add("[adb] 开始自动连接…")
                val ok = Shell.autoConnect(applicationContext)
                Log2.add("[adb] 结果=$ok ${Shell.describe()}")
            } catch (e: Throwable) {
                Log2.add("[adb] 连接异常：${e.message}")
            }
            runOnUiThread { renderLog() }
        }
    }

    /** 只放声音，不动微信：用来先确认「回环线有没有把声音送回来」 */
    private fun speakOnly() {
        val text = sayEdit.text.toString().ifBlank { "试听" }
        Log2.add("[try] 只试听：$text")
        worker.execute {
            maxVolume()
            speakNow(text, "try-${System.currentTimeMillis()}")
        }
    }

    /**
     * 完整流程：
     * 1. 连 adb（切到微信后也要能执行 shell）
     * 2. 倒计时 6 秒，让你把微信切到聊天页
     * 3. 截屏找输入栏 → 点左边「语音」图标切到「按住 说话」
     * 4. 在「按住 说话」上按住 N 秒，按下去 0.5 秒后开始放 TTS
     * 5. 松手，微信自动把这段录音发出去
     */
    private fun fullTest() {
        val text = sayEdit.text.toString().ifBlank { "测试语音" }
        val secs = (secEdit.text.toString().toIntOrNull() ?: 8).coerceIn(3, 30)
        // Activity 一退到后台三秒多就被 HyperOS 冻住，倒计时都走不完，
        // 所以整套动作交给带常驻通知的前台服务去做。
        Log2.add("[run] 交给前台服务执行：8 秒后开始，请切到微信聊天页")
        renderLog()
        WxTestService.start(this, text, secs)
        if (true) return
        worker.execute {
            try {
                if (!Shell.connected()) {
                    Log2.add("[adb] 未连接，先连…")
                    Shell.autoConnect(applicationContext)
                }
                if (!Shell.connected()) {
                    Log2.add("[adb] 连不上：${Shell.lastReason}（先去开发者选项确认无线调试开着）")
                    return@execute
                }
                maxVolume()
                Log2.add("[run] 6 秒后开始，现在切到微信的聊天页（文件传输助手最安全）")
                for (i in 6 downTo 1) {
                    Log2.add("[run] $i…")
                    Thread.sleep(1000)
                }

                val png = VtScreen.capture()
                if (png == null) {
                    Log2.add("[run] 截屏失败")
                    return@execute
                }
                val pill = VtScreen.inputPill(png)
                if (pill == null) {
                    Log2.add("[run] 屏幕上没找到输入栏（现在还不在聊天页？）")
                    return@execute
                }
                Log2.add("[run] 输入栏 @${pill[0]},${pill[1]} 左边缘=${pill[2]} 右边缘=${pill[3]}")

                val vx = pill[2] + 40
                val vy = pill[1]
                Log2.add("[run] 点语音图标 ($vx,$vy)")
                Shell.run("input tap $vx $vy", 6_000)
                Thread.sleep(700)
                Log2.add("[run] 已点语音图标，现在应该是「按住 说话」")

                val holdMs = secs * 1000L
                val t = Thread {
                    val r = Shell.run("input swipe ${pill[0]} $vy ${pill[0]} $vy $holdMs", holdMs + 12_000)
                    Log2.add("[run] 按住结束：${r.text.trim().take(60)}")
                }
                t.start()
                Thread.sleep(500)
                Log2.add("[run] 开始放声音（麦克风这时正在被微信录）")
                speakNow(text, "voice-${System.currentTimeMillis()}")
                Thread.sleep((holdMs - 900L).coerceAtLeast(800L))
                t.join()
                Log2.add("[run] 松手，等微信把这条语音发出去")
                Thread.sleep(1200)

                val after = VtScreen.capture()
                if (after != null) {
                    File(filesDir, "vt_after.png").writeBytes(after)
                    Log2.add("[run] 截图已存 files/vt_after.png（${after.size} 字节）")
                }
                Log2.add("[run] 结束：回微信看有没有多出一条语音气泡")
            } catch (e: Throwable) {
                Log2.add("[run] 出错：${e.javaClass.simpleName} ${e.message}")
            }
            runOnUiThread { renderLog() }
        }
    }

    /**
     * 回声自检：不开微信，自己在 App 里录音，同时用耳机放 TTS，
     * 看麦克风到底有没有「听见」自己放出去的声音。
     * 输出：噪声底 dB、播放期间峰值 dB、两者差值（>12dB 基本就够微信录清楚了）。
     */
    private fun echoCheck() {
        val text = sayEdit.text.toString().ifBlank { "这是一条测试语音，听到请回答" }
        worker.execute {
            try {
                maxVolume()
                dumpDevices()
                val rate = 16_000
                val minBuf = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) {
                    Log2.add("[echo] 这台机器的录音参数不支持")
                    return@execute
                }
                val rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 4
                )
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    Log2.add("[echo] 录音器初始化失败（可能被别的 App 占着麦克风）")
                    rec.release()
                    return@execute
                }
                Log2.add("[echo] 开始录音 6 秒，第 1.5 秒开始放声音…")
                // 关键：默认 AudioSource.MIC 录的是内置麦；插着耳机时要显式指定耳机麦，
                // 否则声音进了耳塞、内置麦听不见，自检必然判「听不到」（假阴性）。
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val headMic = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE
                }
                if (headMic != null) {
                    val ok = rec.setPreferredDevice(headMic)
                    Log2.add("[echo] 改录耳机麦：${headMic.productName} type=${headMic.type} (setPreferredDevice=$ok)")
                } else {
                    Log2.add("[echo] 没找到耳机麦克风，继续用内置麦录")
                }
                rec.startRecording()
                val chunk = ShortArray(1_600) // 100ms
                val levels = ArrayList<Double>()
                val all = ArrayList<ShortArray>()
                var spoke = false
                for (i in 0 until 60) {
                    val n = rec.read(chunk, 0, chunk.size)
                    val take = if (n > 0) n else 0
                    val copy = ShortArray(take)
                    System.arraycopy(chunk, 0, copy, 0, take)
                    all.add(copy)
                    var sum = 0.0
                    for (v in copy) sum += v.toDouble() * v
                    levels.add(if (take > 0) sqrt(sum / take) else 0.0)
                    if (!spoke && i == 15) {
                        spoke = true
                        speakNow(text, "echo-${System.currentTimeMillis()}")
                        Log2.add("[echo] 开始放声音")
                    }
                }
                rec.stop()
                rec.release()
                saveWav(all, rate)
                val base = levels.subList(0, 10).average()
                val peak = levels.subList(20, 60).maxOrNull() ?: 0.0
                val dbBase = 20 * Math.log10((base.coerceAtLeast(1.0)) / 32768.0)
                val dbPeak = 20 * Math.log10((peak.coerceAtLeast(1.0)) / 32768.0)
                val margin = dbPeak - dbBase
                if (margin < 12) {
                    showResult("回声：底 ${"%.0f".format(dbBase)}dB 峰 ${"%.0f".format(dbPeak)}dB 余量 ${"%.0f".format(margin)}dB —— 听不到，这条路不通")
                } else {
                    showResult("回声：底 ${"%.0f".format(dbBase)}dB 峰 ${"%.0f".format(dbPeak)}dB 余量 ${"%.0f".format(margin)}dB —— 听得到！去点「完整测试」")
                }
            } catch (e: Throwable) {
                Log2.add("[echo] 出错：${e.javaClass.simpleName} ${e.message}")
            }
            runOnUiThread { renderLog() }
        }
    }

    private fun saveWav(chunks: List<ShortArray>, rate: Int) {
        try {
            val total = chunks.sumOf { it.size }
            val out = java.io.ByteArrayOutputStream()
            fun le32(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
                out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
            }
            fun le16(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray()); le32(36 + total * 2); out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray()); le32(16); le16(1); le16(1)
            le32(rate); le32(rate * 2); le16(2); le16(16)
            out.write("data".toByteArray()); le32(total * 2)
            for (c in chunks) for (s in c) le16(s.toInt())
            val f = File(filesDir, "echo.wav")
            f.writeBytes(out.toByteArray())
            Log2.add("[echo] 录音已存 files/echo.wav（${f.length()} 字节）")
        } catch (e: Throwable) {
            Log2.add("[echo] 存录音失败：${e.message}")
        }
    }

    private fun dumpDevices() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val ins = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val outTxt = outs.joinToString { devName(it) }
            val inTxt = ins.joinToString { devName(it) }
            Log2.add("[audio] 输出设备：$outTxt")
            Log2.add("[audio] 输入设备：$inTxt")
            @Suppress("DEPRECATION")
            Log2.add("[audio] 有线耳机插着？${am.isWiredHeadsetOn}")
            showResult("输出：$outTxt　｜　输入：$inTxt")
        } catch (e: Throwable) {
            Log2.add("[audio] 读设备失败：${e.message}")
        }
    }

    private fun devName(d: AudioDeviceInfo): String {
        val t = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "扬声器"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "听筒"
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "内置麦"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "线控耳机(带麦)"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "耳机(无麦)"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB耳机"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB设备"
            AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB配件"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "蓝牙A2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "蓝牙SCO"
            else -> "type=${d.type}"
        }
        return t
    }

    /** 只报告当前音量，绝不动它。之前一上来就拉满，把人吓着了。 */
    private fun maxVolume() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            Log2.add("[audio] 当前媒体音量 ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}（不自动改）")
        } catch (e: Throwable) {
            Log2.add("[audio] 读音量失败：${e.message}")
        }
    }

    private var player: MediaPlayer? = null

    /**
     * 放一段声音到耳机口。
     * 优先播 files/voice.wav（用电脑合成好推进来的，中文最自然），
     * 没有这个文件才退回系统 TTS（这台小米的 TTS 引擎对外不给用，实测初始化 code=-1）。
     */
    private fun speakNow(text: String, tag: String) {
        val candidates = listOfNotNull(
            File(filesDir, "voice.wav"),
            getExternalFilesDir(null)?.let { File(it, "voice.wav") }
        )
        val wav = candidates.firstOrNull { it.exists() && it.length() > 2_000 }
        if (wav != null) {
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
                Log2.add("[audio] 播放 wav 失败：${e.message}")
            }
            return
        }
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, tag)
            Log2.add("[audio] 用系统 TTS 播放 $tag")
            return
        }
        Log2.add("[audio] 既没有 voice.wav，系统 TTS 也不可用 —— 先推一个 wav 进来")
    }

    override fun onDestroy() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}