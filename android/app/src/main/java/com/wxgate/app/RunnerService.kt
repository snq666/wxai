package com.wxgate.app

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * 自动回复的主循环。
 *
 * 和 1.x 最大的不同：不再依赖无障碍（微信不给），改成
 *   截屏 → 离线 OCR → 调模型 → 剪贴板粘贴 → 发送
 * 全程通过 Shizuku 的 shell 身份执行，所以分身（user 999）里的微信也能操作。
 */
class RunnerService : Service() {

    companion object {
        @Volatile
        var running = false
            private set

        /** 调试开关：跳过「最后一条是我发的」和判重，强行再回一次。 */
        @Volatile
        var forceNext = false

        /** 微信此刻是不是在前台。不在前台时引擎什么也看不到 —— 界面要把这句话说出来，别让人干等。 */
        @Volatile var wxInFront = false

        /** 最近一轮看到的对话（给「现在整理一次」用） */
        @Volatile var lastHistory: List<ApiClient.Msg> = emptyList()
        data class PartnerTurn(val scope:String,val text:String)
        @Volatile var lastPartnerTurn: PartnerTurn? = null
            private set

        /** 调试用：下一轮不发接口，直接把这个字符串打进输入框发出去（验证打字节奏用）。 */
        @Volatile
        var debugText: String? = null

        /** 调试用：假装对方刚说了这句话，走完整的「接口 → 打字 → 发送」流程。 */
        @Volatile
        var debugAsk: String? = null

        @Volatile
        private var instance: RunnerService? = null

        /** 立刻跑一轮，不用等心跳。 */
        fun wake() {
            instance?.let { s ->
                // 正在打字/发送时不要打断：一打断就会出现「字停在输入框里没发出去」
                if (s.busySending) return
                try {
                    s.worker.interrupt()
                } catch (_: Throwable) {
                }
            }
        }

        const val ACTION_START = "com.wxgate.app.action.START"
        const val ACTION_STOP = "com.wxgate.app.action.STOP"

        fun start(ctx: Context) {
            val i = Intent(ctx, RunnerService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, RunnerService::class.java).setAction(ACTION_STOP))
        }

        /** 通知栏「看一眼」：截一屏、认一下，结果直接弹出来。 */
        fun lookOnce(ctx: Context): String {
            if (!Shell.connected()) return "还没连上手机（设置 → 连接手机）"
            if (!Shell.granted()) return "还没连上手机（设置 → 连接手机）"
            val focus = Shell.text("dumpsys window 2>/dev/null").lines().firstOrNull { it.contains("mCurrentFocus=") }?.substringAfter("mCurrentFocus=")?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: ""
            val png = ScreenChat.capture() ?: return "截屏失败"
            val bmp = ScreenChat.decode(png) ?: return "图片解码失败"
            val ime = Shell.text("dumpsys input_method 2>/dev/null | grep -m1 mInputShown").contains("true")
            val chat = ScreenChat.read(bmp, if (ime) 0.55f else 0.93f) ?: return "没认出文字（是不是不在聊天页）"
            val last = chat.lastOther
            val head = "「${chat.title}」气泡 ${chat.bubbles.size} 条"
            val tail = if (last != null) "；最后一句：${last.text.take(30)}" else "；没有对方消息"
            Log2.add("[look] $head$tail")
            return if (focus.contains(WxTree.WECHAT_PKG)) head + tail else head + tail + "（微信不在前台）"
        }
    }

    private val worker = Thread(null, { loop() }, "wx-runner")
    private val alive = AtomicBoolean(true)
    private var wake: PowerManager.WakeLock? = null

    private var lastHandledKey = ""
    private var lastScreenHash = 0

    /** 上一次真正发出去的那句话，用来兜底：万一 OCR 把自己的气泡认成对方的，也能认出来 */
    private var lastSentText = ""
    private var lastReplyAt = 0L

    /** 第一次看见这条新消息的时刻，用来算「从看到到开始打字」用了多久 */
    private var newSeenAt = 0L

    /** 回完一条后的硬冷却；期间除非对方又发新消息，否则不再回 */
    private var noReplyUntil = 0L
    private var lastPerfAt = 0L
    private var statusAt = 0L
    private var pendingCount = -1
    private var pendingNorm = ""
    private var quietSince = 0L
    private var quietUntil = 0L
    private var failKey = ""
    private var failCount = 0
    private var traceAt = 0L

    /** 上一轮 OCR 时还剩几条对方消息没回；有欠账时不能因为「画面没变」就跳过认字 */
    private var lastUnanswered = 0
    private var hbAt = 0L

    /** 「正在聊」窗口：有新消息或刚回完时，往这里推 90 秒，期间按 1.5 秒的节奏巡检 */
    private var activeUntil = 0L

    /** 上次把「没连上」的原因写进日志的时刻 */
    private var connectFailAt = 0L

    /** 发送失败重试：同一条消息最多试 3 次，避免偶发键盘没起来就永久吞掉一条 */
    private var retryKey = ""
    private var retryCount = 0

    /** 已经想好但还没发出去的回复；重试时直接复用，不再打一次接口 */
    private var cachedReplyKey = ""
    private var cachedReply = ""

    /** 默认输入法缓存：一条消息要切两次输入法，每次读 settings 都是一次 shell 往返 */
    private var imeDefault = ""
    private var imeDefaultAt = 0L
    /** 本进程内是否已经确认过能切到 TypeIme（确认过一次就不再重复校验） */
    private var imeVerified = false

    /** 本轮生效的最短间隔与随机浮动，每次回复后重新抽一次。 */
    private var minIntervalSec = 8
    private var jitterMs = 0L

    /** 输入框里是不是还有我们粘进去、没发出去的字。只有这种时候才需要清空。 */
    private var boxDirty = false

    /** 正在执行「点输入框 → 打字 → 发送」这一整段：这段期间外部广播不许打断。 */
    @Volatile
    private var busySending = false

    /** 最近一屏里聊天区出现过的文字：输入栏取样带太宽，会把聊天内容误当成你的草稿 */
    @Volatile
    private var recentBubbles: List<String> = emptyList()

    /** 这一轮因为「检测到你在手动打字」而被放弃：调用方要直接收手，不要退回去粘贴。 */
    @Volatile
    private var userBusy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        val pm = getSystemService(PowerManager::class.java)
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wxgate:runner").apply {
            setReferenceCounted(false)
            acquire(10 * 60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shooDown()
            return START_NOT_STICKY
        }
        startForeground(41, buildNotification())
        if (!worker.isAlive) worker.start()
        return START_STICKY
    }

    override fun onDestroy() {
        shooDown()
        super.onDestroy()
    }

    private fun shooDown() {
        alive.set(false)
        running = false
        if (instance === this) instance = null
        try {
            wake?.release()
        } catch (_: Throwable) {
        }
        wake = null
        stopForeground(true)
        stopSelf()
    }

    private fun buildNotification(): Notification = Notif.build(this)

    private fun loop() {
        while (alive.get()) {
            val p = Prefs.of(this)
            var sleep = (p.heartbeatSec.coerceAtLeast(3)) * 1000L
            try {
                // 手机重启、App 被杀后重装、Wi-Fi 换了，都要能自己接回去
                if (p.enabled && !Shell.connected()) Shell.autoConnect(this)
                if (p.enabled && Shell.granted()) {
                    sleep = tick(p)
                    connectFailAt = 0L
                } else if (p.enabled) {
                    // 没连上时绝不能跟着心跳一起睡 30 秒：用户看到的就是「一条都不回、屏幕没反应」。
                    // 每 2.5 秒重试一次连接，并且每 15 秒把原因写进日志（界面上也看得到）。
                    sleep = 2_500L
                    val nowc = SystemClock.elapsedRealtime()
                    if (nowc - connectFailAt > 15_000L) {
                        connectFailAt = nowc
                        val why = Shell.lastReason.ifBlank { Shell.state }
                        Log2.add("[adb] 还没连上：${why.replace("\n", " ").take(80)}")
                        Notif.update(this)
                    }
                }
            } catch (e: Throwable) {
                Log2.add("[run] ${e.javaClass.simpleName}: ${e.message}")
                // 被 wake() 打断时不要沿用上一轮的长时间休眠，否则「看一眼/强制回」要等半分钟
                sleep = 600L
            }
            try {
                Thread.interrupted() // 清掉打断标记，别让下一轮立即再抛
                Thread.sleep(sleep.coerceIn(250L, 30_000L))
            } catch (e: InterruptedException) {
                if (!alive.get()) break
                // 被 wake() 叫醒：立刻再跑一轮
            }
        }
    }

    /** 跑一轮；返回下一轮该等多久。 */
    private fun tick(p: Prefs): Long {
        val nowT = SystemClock.elapsedRealtime()
        // 排障用：每 4 秒最多留一条「这一轮走到哪了」，不然出问题只能瞎猜
        var lastTrace = traceAt
        fun trace(msg: String) {
            if (nowT - lastTrace > 4_000) {
                lastTrace = nowT
                traceAt = nowT
                Log2.add("[t] $msg")
            }
        }

        val pm = getSystemService(PowerManager::class.java)
        // 巡检节奏分两种：正在聊的时候 1.5 秒看一次屏，闲下来才退到「心跳」那么久（默认 30 秒）。
        // 以前不分场合一律按心跳走，聊到一半一条消息能被拖到半分钟后才看见，表现就是「不回了」。
        val activeChat = nowT < activeUntil
        val idleMs = (p.heartbeatSec.coerceAtLeast(3) * 1000L).coerceIn(3_000L, 60_000L)
        val pauseMs = if (activeChat) 1_500L else idleMs
        if (!pm.isInteractive) {
            trace("屏幕灭着")
            return pauseMs
        }

        val focus = Shell.text("dumpsys window 2>/dev/null").lines().firstOrNull { it.contains("mCurrentFocus=") }?.substringAfter("mCurrentFocus=")?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: ""
        wxInFront = focus.contains(WxTree.WECHAT_PKG)
        // 每 30 秒留一条心跳：日志里长时间空白时，能立刻分清「引擎死了」还是「画面没变在跳过」
        val nowHb = SystemClock.elapsedRealtime()
        if (nowHb - hbAt > 30_000L) {
            hbAt = nowHb
            Log2.add("[s] 心跳 前台=" + (if (wxInFront) "微信" else "其他") + " 已回${p.replyCount} 欠${lastUnanswered} 连" + (if (Shell.connected()) "着" else "断了") + " 节奏=" + (if (activeChat) "聊天1.5s" else "空闲${idleMs / 1000}s"))
        }
        if (!wxInFront) {
            trace("前台不是微信：" + focus.trim().take(70))
            return pauseMs
        }

        val user = Regex("""u(\d+)\s+""").find(focus)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        // 键盘如果还开着，它会把屏幕下半截盖住；正文只取到 55%，最新几条消息就看不见了，
        // 结果就是「消息明明来了却一直不回」。所以抓屏前先把键盘收掉。
        if (imeShown()) {
            sh("input keyevent 4", 8_000, "抓屏前收键盘")
            Thread.sleep(260)
        }

        val capT0 = SystemClock.elapsedRealtime()
        val png = ScreenChat.capture()
        val capMs = SystemClock.elapsedRealtime() - capT0
        if (png == null) {
            trace("截屏失败")
            return 2000
        }
        // 画面没变就跳过 OCR。屏幕 1 秒看一次也不心疼，因为没变化时几乎不耗 CPU。
        // 但如果上一轮还欠着一条没回，就必须继续认字重试 —— 否则一条偶发失败会静默拖成「再也不回」。
        val screenHash = png.contentHashCode()
        if (screenHash == lastScreenHash && lastUnanswered <= 0 &&
            debugText == null && debugAsk == null && !forceNext
        ) {
            // 画面一个字都没变：正在聊也别一秒抓一次屏了，退到聊天节奏；闲置就等到心跳
            return if (activeChat) 1_600L else pauseMs
        }
        lastScreenHash = screenHash

        val bmp = ScreenChat.decode(png)
        if (bmp == null) {
            trace("解图失败 ${png.size}B")
            return 2000
        }
        val ocrT0 = SystemClock.elapsedRealtime()
        val chat = ScreenChat.read(bmp, if (imeShown()) 0.55f else 0.93f)
        chat?.let { c0 -> recentBubbles = c0.bubbles.map { b -> b.text } }
        val ocrMs = SystemClock.elapsedRealtime() - ocrT0
        val nowPerf = SystemClock.elapsedRealtime()
        if (chat != null && nowPerf - lastPerfAt > 60_000L) { lastPerfAt = nowPerf; Log2.add("[perf] 抓屏 ${capMs}ms + 认字 ${ocrMs}ms") }
        if (chat == null) {
            trace("没认出聊天页 ${bmp.width}x${bmp.height}")
            return 2000
        }

        // 微信首页（会话列表 / 通讯录 / 发现 / 我）也有一堆「气泡」，但那里没有输入框。
        // 以前会当成聊天页，白等十秒键盘、还差点往列表里发字，必须挡掉。
        val head = chat.title.trim()
        if (head == "微信" || head.startsWith("微信(") || head.startsWith("微信（") ||
            head == "通讯录" || head == "发现" || head == "我"
        ) {
            trace("不在聊天页：$head")
            return 1200
        }

        // 调试用：ASKS 广播塞进来的「对方那句话」
        val ask = debugAsk
        if (ask != null) debugAsk = null
        val last = chat.lastOther ?: ask?.let { ScreenChat.Bubble(it, false, chat.height, chat.height) }

        // 调试入口：广播带了一段话就直接发，不判重、不调接口（验证「等键盘 → 粘贴 → 停顿 → 发送」）
        val dbgOnly = debugText
        if (dbgOnly != null) {
            debugText = null
            Log2.add("[dbg] 测试发送：${dbgOnly.take(30)}")
            val ok = typeAndSend(user, chat.width, chat.height, dbgOnly)
            lastSentText = dbgOnly
            Log2.add("[dbg] 发送" + if (ok) "完成" else "失败")
            return 8000
        }

        if (last == null) {
            trace("u$user 气泡${chat.bubbles.size} 没有对方消息")
            return 900
        }
        val key = last.text
        val norm = key.filter { it.isLetterOrDigit() }
        val otherCount = chat.bubbles.count { !it.mine }
        val answeredCount = otherCount - p.replyCount
        // 「最后一条是我发的」不等于「已经回过了」：OCR 会把左右认反、把顺序认反，
        // 我这条也可能是上轮失败重试留下的残影。只有账上也对得上才算真回过。
        if (!forceNext && last.text.trim() == lastSentText &&
            answeredCount <= 0 && norm == p.lastKeyNorm
        ) {
            trace("读到自己刚发的那句，跳过")
            return 1200
        }
        val lastMine = chat.lastMine
        if (!forceNext && lastMine != null && lastMine.bottom > last.bottom) {
            val settled = answeredCount <= 0 && norm == p.lastKeyNorm
            if (settled) {
                trace("最后一条是我发的，确实回过了")
                return 1200
            }
            Log2.add("[t] 末尾像是我发的，但对方还剩 $answeredCount 条没回过，照样回")
        }

        if (!allowed(p, chat.title)) {
            trace("不在白名单：${chat.title}")
            return 3000
        }

        // 判重：同一条消息只回一次。四道闸门，任一道拦下就等下一轮。
        // ① 内存里的上一次 key；② 持久化 key + 5 分钟窗口；
        // ③ 同会话 + 同一句话 + 对方气泡数没变（OCR 把字认花了也能拦住）；
        // ④ 回复后的硬冷却（除非对方又发了新的一条）。
        val now0 = SystemClock.elapsedRealtime()
        // 每 10 秒留一行现场：标题、对方条数、已回条数、气泡总数、键盘状态。
        // 「为什么不回」基本都能从这一行读出来。
        if (now0 - statusAt > 10_000L) {
            statusAt = now0
            Log2.add("[s] ${chat.title} 对方$otherCount 已回${p.replyCount} 共${chat.bubbles.size}条 键盘${if (imeShown()) "开" else "关"}")
        }
        // 第一次跑（刚装好 / 刚清过数据）先只记住进度，不去追几小时前的旧消息。
        // 注意：只有「从来没记录过」才算首次。以前只要 OCR 把标题多认/少认一个字
        // （大号 → 大号A）就重设基线，那条正在等的消息被直接吞掉，表现就是「聊着聊着突然不回了」。
        if (!forceNext && p.replyTitle.isEmpty() && p.replyCount == 0) {
            p.lastKey = key
            p.lastKeyNorm = norm
            p.lastKeyAt = now0
            p.replyCount = otherCount
            p.replyTitle = chat.title.trim()
            lastUnanswered = 0
            trace("先记住当前进度，不追旧消息")
            return 1500
        }
        // 真的换了会话说（标题对不上且不像同一个名字）：只同步进度，不清判重 key，
        // 这样新会话里刚来的那条仍然算新消息，不会被基线吞掉。
        if (!forceNext && !sameTitle(p.replyTitle, chat.title)) {
            Log2.add("[s] 换了会话：${p.replyTitle} → ${chat.title.trim()}，同步进度")
            p.replyTitle = chat.title.trim()
            p.replyCount = otherCount
            lastUnanswered = 0
            return 900
        }

        // 是不是「新消息」：对方条数变多，或者最后一句的**正文**变了，都算。
        // 用去标点版比较：OCR 每次都会多认或少认几个「?」「。」，拿原字符串比会永远判成新消息。
        val unanswered = otherCount - p.replyCount
        lastUnanswered = unanswered.coerceAtLeast(0)
        // 记账比对方条数还多（重装/切页/OCR 漏数都会这样）：先对齐，别拿半截话去回
        if (!forceNext && unanswered < 0) {
            Log2.add("[t] 进度回溯（对方${otherCount} / 已回${p.replyCount}），按对方条数重新对齐")
            p.replyCount = otherCount
            p.lastKey = last.text
            p.lastKeyNorm = norm
            return 900
        }
        val isNew = forceNext || unanswered > 0 ||
                (norm.length >= 2 && norm != p.lastKeyNorm)
        if (!forceNext) {
            if (!isNew) {
                trace("这句刚回过")
                return if (activeChat) 1_500L else pauseMs
            }
            // 有新消息：进入「正在聊」窗口，接下来 90 秒每 1.5 秒看一眼
            activeUntil = now0 + 90_000L
            if (newSeenAt == 0L) newSeenAt = now0
            if (now0 < noReplyUntil) {
                trace("刚回完，等一下")
                return 500
            }
        }

        // 只有「一口气来了两条以上」才等一下让他说完；单独一条立刻回。
        if (!forceNext && unanswered >= 2) {
            if (otherCount != pendingCount || norm != pendingNorm) {
                pendingCount = otherCount
                pendingNorm = norm
                quietUntil = SystemClock.elapsedRealtime() + 800L
                if (quietSince == 0L) quietSince = SystemClock.elapsedRealtime()
                trace("对方连发，等一下")
                return 400
            }
            if (SystemClock.elapsedRealtime() < quietUntil &&
                SystemClock.elapsedRealtime() - quietSince < 4000L
            ) return 300
        }
        quietSince = 0L

        val now = SystemClock.elapsedRealtime()
        minIntervalSec = p.minIntervalSec
        val waitMs = minIntervalSec * 1000L + jitterMs - (now - lastReplyAt)
        if (!forceNext && lastReplyAt > 0 && waitMs > 0) {
            // 还不够间隔，下次再看（别一次睡太久，新消息才能插进来）
            return minOf(waitMs + 60L, 1200L)
        }

        // 调试用：广播里带了要发的话，就跳过接口，直接发这句
        val dbg = debugText
        debugText = null

        val history = buildHistory(chat, 8)
        lastHistory = history
        // 对方一次发了好几条：把它们并成一段一起理解
        val incoming = chat.bubbles.filter { !it.mine }
        val batchText = if (otherCount > p.replyCount) incoming.takeLast(otherCount - p.replyCount).joinToString("\n") { it.text } else ""

        // 语音消息在 OCR 里只有「8"」这样的时长，听不懂就等于没听见。
        // 打开「听懂对方的语音」后，先长按气泡点「转文字」，把识别结果当正文。
        var heardText = batchText
        // 只要「最后一条对方消息」像语音（时长如 8"、或 OCR 读不出东西），就去长按转文字。
        // 不再依赖条数计数：计数偶尔会错位，但最后一条是不是语音不会错。
        val lastIncoming = incoming.lastOrNull()
        if (p.voiceRead && !last.mine && lastIncoming != null) {
            Log2.add("[voice] 末尾是对方消息：「${lastIncoming.text.trim().take(14)}」，像不像语音=${VoiceRead.maybeVoice(lastIncoming.text)}")
            if (VoiceRead.maybeVoice(lastIncoming.text)) {
                val heard = VoiceRead.transcribe(chat, user)
                if (!heard.isNullOrBlank()) {
                    // 待回的可能不止一条，把语音那一条换成识别结果，其余原样
                    heardText = if (batchText.isBlank()) heard
                    else batchText.split("\n").joinToString("\n") { line ->
                        if (VoiceRead.maybeVoice(line)) heard else line
                    }
                } else {
                    Log2.add("[voice] 语音没转出文字，这条先不猜，等下一轮")
                    heardText = ""
                }
            }
        }

        // 正文为空（或只剩 OCR 碎片，比如「3"(」）时绝不能去问模型：
        // 模型会顺着空输入吐一个「(」出来，然后被当成正常回复发进聊天——这就是「一直发括号」。
        // 语音没转出来时退一步用气泡上的文字：「转文字」的结果本来就会印在气泡下面。
        val bubbleText = if (!last.mine) stripDurationPrefix(last.text) else ""
        val effective = heardText.ifBlank { bubbleText }
        if (ask == null && dbg == null && !looksLikeWords(effective)) {
            Log2.add("[t] 对方这条没读出人话（语音没转出来？），这一轮不回")
            return 1_600L
        }

        // 先点开输入框、敲两下，对面的「对方正在输入…」立刻亮起来；
        // 接口那边想两三秒，这期间继续补按键，输入状态不会掉。
        val t0 = SystemClock.elapsedRealtime()
        if (newSeenAt > 0L) {
            Log2.add("[rt] 从看见新消息到开始回应 ${t0 - newSeenAt}ms")
            newSeenAt = 0L
        }
        val personaSnapshot = p.wizardPersona
        val wizardActive = WizardPersona.decode(personaSnapshot) != null
        val wizardDraft = AtomicReference<WizardPersona.Draft?>(null)
        // While a model request is running, don't touch the keyboard for a wizard persona.
        val keyboardUp = !wizardActive && openKeyboard(user, chat.width, chat.height)
        if (keyboardUp) nudgeTyping()
        Log2.add("[perf] 键盘 ${SystemClock.elapsedRealtime() - t0}ms")

        val text = if (dbg != null) {
            Log2.add("[dbg] 测试发送：${dbg.take(30)}")
            dbg
        } else if (key.isNotEmpty() && cachedReplyKey == key && cachedReply.isNotEmpty()) {
            // 上一轮想好了但没发出去：直接复用，别为同一句再打一次接口
            Log2.add("[send] 复用上一轮想好的回复，不再打接口")
            cachedReply
        } else {
            var outcome: ApiClient.Outcome? = null
            val asker = Thread {
                // Only use the partner bubble(s) as this turn, never the assistant's own output.
                val incomingText = ask ?: effective.ifBlank {
                    // 兜底：最后一句是语音且没转出字，就别把「3"(」这种碎片当人话喂给模型
                    if (!last.mine && VoiceRead.maybeVoice(last.text)) "" else if (last.mine) "" else last.text
                }
                val draft = WizardPersona.answer(p,user,chat.title,history.dropLast(1),incomingText,ask==null && !forceNext)
                wizardDraft.set(draft)
                outcome = draft.outcome
            }
            asker.isDaemon = true
            asker.start()

            var waited = 0
            while (asker.isAlive && waited < 30_000) {
                Thread.sleep(300)
                waited += 300
                // 每 1.2 秒补一次按键，让「正在输入」一直亮着
                if (keyboardUp && waited % 1200 == 0) nudgeTyping()
            }

            Log2.add("[perf] 接口 ${waited}ms")
            val o = outcome
            if (o == null || !o.ok) {
                if (failKey != key) {
                    failKey = key
                    failCount = 0
                }
                failCount++
                // 同一条消息连续失败只提醒前两次，之后退避到 60 秒一次，别刷屏也别狂打接口
                if (failCount <= 2) Log2.add("[api] 失败：" + (o?.error ?: "超时"))
                return minOf(10_000L * failCount, 60_000L)
            }
            failKey = ""
            failCount = 0
            o.text
        }

        if (p.wizardPersona != personaSnapshot ||
                !alive.get() || !p.enabled || !allowed(p, chat.title) || !sameChatBeforeSending(user, chat.title)) {
            lastScreenHash = 0
            Log2.add("[send] 人格、会话或开关变化，未发送")
            return 1000L
        }
        Log2.add("[ai] ${chat.title} ← ${text.take(40)}")
        // 模型偶尔在没内容可回时吐一个孤零零的标点（「(」「…」「。」），发出去就是「一直发括号」。
        // 这种直接丢弃、记成已处理，不再重试——重试只会再吐一次。
        if (ask == null && dbg == null && !looksLikeWords(text)) {
            Log2.add("[ai] 这句只有标点（${text.take(4)}），丢掉不发")
            cachedReplyKey = ""
            cachedReply = ""
            lastHandledKey = key
            p.lastKey = key
            p.lastKeyNorm = norm
            p.lastKeyAt = SystemClock.elapsedRealtime()
            p.replyTitle = chat.title.trim()
            p.replyNorm = norm
            p.replyCount = otherCount
            lastUnanswered = 0
            return 2_000L
        }
        cachedReplyKey = key
        cachedReply = text
        val t1 = SystemClock.elapsedRealtime()
        // 语音回复：短句才发语音，太长的还是打字（免得按住几十秒）
        val useVoice = p.voiceReply && text.length <= p.voiceLenMax
        val sent = if (useVoice) {
            val ok = VoiceSender.send(this, user, chat.width, chat.height, text)
            if (!ok) typeAndSend(user, chat.width, chat.height, text, keyboardUp) else true
        } else {
            typeAndSend(user, chat.width, chat.height, text, keyboardUp)
        }
        Log2.add("[perf] 发送 ${SystemClock.elapsedRealtime() - t1}ms，合计 ${SystemClock.elapsedRealtime() - t0}ms")
        forceNext = false
        if (sent) {
            lastHandledKey = key
            p.lastKey = key
            p.lastKeyNorm = norm
            p.lastKeyAt = SystemClock.elapsedRealtime()
            p.replyTitle = chat.title.trim()
            p.replyNorm = norm
            p.replyCount = otherCount
            lastSentText = text
            noReplyUntil = SystemClock.elapsedRealtime() + 1_200L
            lastReplyAt = SystemClock.elapsedRealtime()
            retryKey = ""
            retryCount = 0
            cachedReplyKey = ""
            cachedReply = ""
            lastUnanswered = 0
            activeUntil = SystemClock.elapsedRealtime() + 90_000L
            // 每回一条都换一个新的随机间隔，别让人看出「每 8 秒准点回一次」
            minIntervalSec = p.minIntervalSec
            jitterMs = Random.nextLong(0L, (minIntervalSec * 120L).coerceAtLeast(400L))
            p.bumpToday()
            Notif.update(this)
            wizardDraft.get()?.let {
                if (it.mayLearn) {
                    lastPartnerTurn = PartnerTurn(it.scope,it.incoming)
                    WizardPersona.sent(p,it)
                }
            }
        } else {
            Log2.add("[send] 粘贴或发送失败")
            if (retryKey == key) retryCount++ else {
                retryKey = key
                retryCount = 1
            }
            if (retryCount < 3) {
                // 键盘偶发弹不出来、或者刚切完输入法——这类是瞬时的，重试两次基本都能过。
                // 这里**不写判重字段**，下一轮这条消息仍然算新的，会再走一遍发送。
                Log2.add("[send] 这条没发出去（第 ${retryCount} 次），下一轮重试")
                activeUntil = SystemClock.elapsedRealtime() + 30_000L
                return 1_600L
            }
            Log2.add("[send] 连续 ${retryCount} 次没发出去，先放弃这条，免得同一句刷屏")
            // 三次都没发出去也必须记一笔：否则每轮都在同一句上死循环、无限打接口。
            lastHandledKey = key
            p.lastKey = key
            p.lastKeyNorm = norm
            p.lastKeyAt = SystemClock.elapsedRealtime()
            p.replyTitle = chat.title.trim()
            p.replyNorm = norm
            lastUnanswered = 0
        }
        return 350L
    }

    private fun sameChatBeforeSending(user: Int, title: String): Boolean {
        val focus = Shell.text("dumpsys window 2>/dev/null").lines().firstOrNull { it.contains("mCurrentFocus=") }?.substringAfter("mCurrentFocus=")?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: ""
        if (!focus.contains(WxTree.WECHAT_PKG)) return false
        val currentUser = Regex("""u(\d+)\s+""").find(focus)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (currentUser != user) return false
        val current = ScreenChat.capture()?.let { ScreenChat.decode(it) }
            ?.let { ScreenChat.read(it, if (imeShown()) 0.55f else 0.93f) }
        return current?.title?.trim() == title.trim()
    }

    /** 语音气泡 OCR 出来常带时长前缀：「2"」/「リ2"」/「小 12"」，把引号前面那截剪掉，只留后面的话。 */
    private fun stripDurationPrefix(s: String): String {
        val t = s.trim()
        val q = t.indexOfFirst { it == '"' || it == '“' || it == '”' }
        if (q in 0..8) {
            val rest = t.substring(q + 1).trimStart('"', '“', '”', ' ', '\u00a0')
            if (looksLikeWords(rest)) return rest
        }
        // 没有引号但有「3"」这种纯时长碎片的，直接当没有人话
        return t
    }

    /** 这段文字里有没有「人话」：去掉空白和标点后至少还剩一个字。
     *  OCR 碎片（「3"(」「8"」）和模型吐的孤立标点都会被这里挡掉。 */
    private fun looksLikeWords(s: String?): Boolean {
        if (s == null) return false
        val t = s.filterNot { it.isWhitespace() || it.isDigit() || it in "()（）[]【】\"'“”‘’`·.,，。、；;:：!！?？…—-~～/\\|" }
        return t.isNotEmpty()
    }

    /** 两个标题是不是同一个会话。OCR 会在名字后面多认一个字母、少认一个字，直接字符串比会来回「换会话」。 */
    private fun sameTitle(a: String, b: String): Boolean {
        val x = a.filter { it.isLetterOrDigit() }.lowercase()
        val y = b.filter { it.isLetterOrDigit() }.lowercase()
        if (x.isEmpty() || y.isEmpty()) return true
        if (x == y) return true
        // 一个是另一个的前缀（大号 / 大号A / 大号(3)）就算同一个
        if (x.startsWith(y) || y.startsWith(x)) return true
        // 长度接近时允许一个字的差异
        if (kotlin.math.abs(x.length - y.length) > 2) return false
        var diff = 0
        val n = minOf(x.length, y.length)
        for (i in 0 until n) if (x[i] != y[i]) diff++
        return diff <= 1 && kotlin.math.abs(x.length - y.length) <= 1
    }

    private fun allowed(p: Prefs, title: String): Boolean {
        val wl = p.whitelistEntries()
        if (wl.isEmpty()) return true
        return wl.any { title.contains(it, ignoreCase = true) }
    }

    private fun buildHistory(chat: ScreenChat.Chat, count: Int): List<ApiClient.Msg> {
        val tail = chat.bubbles.takeLast(count.coerceIn(2, 30))
        if (tail.isEmpty()) return emptyList()
        return tail.map {
            ApiClient.Msg(if (it.mine) "assistant" else "user", it.text)
        }
    }

    private fun imeShown(): Boolean {
        val out = sh("dumpsys input_method 2>/dev/null | grep -m1 mInputShown", 8_000, "键盘状态")
        return out.contains("true")
    }

    private fun waitIme(): Boolean {
        for (i in 0 until 6) {
            if (imeShown()) return true
            Thread.sleep(150)
        }
        return false
    }
    /** 点输入框直到键盘真的弹出来。键盘不出来时，粘贴的字不会进微信的输入框，对面也看不到输入状态。 */
    private fun openKeyboard(user: Int, w: Int, h: Int): Boolean {
        if (imeShown()) return true
        ensureTextMode(w, h)
        repeat(3) { round ->
            val png = ScreenChat.capture()
            val pill = png?.let { ScreenChat.inputPill(it) }
            if (pill == null) {
                Log2.add("[send] 屏幕上没找到输入框" + if (round == 0) "，收一次面板再来" else "")
                if (round == 0) { sh("input keyevent 4", 8_000, "收起面板"); Thread.sleep(240) }
                return@repeat
            }
            // 微信的输入框对「瞬间点击」不敏感，用 90ms 的原地 swipe 才稳定触发
            sh("input swipe ${pill[0]} ${pill[1]} ${pill[0]} ${pill[1]} ${if (round == 0) 90 else 130}", 10_000, "点输入框")
            if (waitIme()) return true
            Thread.sleep(180 + round * 160L)
        }
        // 最后一招：连按两次返回键把「+」面板/表情面板彻底收掉，再点一次
        sh("input keyevent 4", 8_000, "收面板")
        Thread.sleep(200)
        sh("input keyevent 4", 8_000, "再收面板")
        Thread.sleep(260)
        val png = ScreenChat.capture()
        val pill = png?.let { ScreenChat.inputPill(it) }
        if (pill != null) {
            sh("input swipe ${pill[0]} ${pill[1]} ${pill[0]} ${pill[1]} 140", 10_000, "最后再点一次输入框")
            if (waitIme()) return true
        }
        Log2.add("[send] 键盘没弹出来，这轮不动")
        return false
    }

    /**
     * 如果输入栏现在是「按住 说话」，先按左侧那个小图标切回键盘。
     * 只有真的认出这四个字才去点，否则会把正常的键盘模式切走 —— 之前就是这么把用户手机点成语音模式的。
     */
    private fun ensureTextMode(w: Int, h: Int) {
        val png = ScreenChat.capture() ?: return
        if (!ScreenChat.holdToTalk(png)) return
        val pill = ScreenChat.inputPill(png)
        val x = if (pill != null) (pill[2] - 34).coerceAtLeast(24) else (w * 0.055).toInt()
        val y = pill?.get(1) ?: (h * 0.966).toInt()
        sh("input swipe $x $y $x $y 90", 10_000, "切回键盘")
        Thread.sleep(340)
        Log2.add("[send] 输入栏是「按住说话」，已切回键盘")
    }

    /**
     * 制造一次真实按键：敲一个字母再退格。
     * 空格不算「在打字」，微信不会给对面推提示；字母是真字符，敲完立刻删掉，内容净变化为零，
     * 所以既不会污染粘贴进去的正文，又能靠这一次次按键让对面的「对方正在输入…」一直亮着。
     */
    private fun nudgeTyping() {
        sh("input text a", 6_000, "敲字")
        sh("input keyevent 67", 6_000, "退格")
    }

    /** 复制到剪贴板 → 点输入框 → 等键盘真的弹出来 → 清空并粘贴 → 停一会装作在打字 → 发送。 */
    private fun typeAndSend(user: Int, w: Int, h: Int, text: String, keyboardReady: Boolean = false): Boolean {
        busySending = true
        try {
            return typeAndSendInner(user, w, h, text, keyboardReady)
        } finally {
            busySending = false
        }
    }

    private fun typeAndSendInner(user: Int, w: Int, h: Int, text: String, keyboardReady: Boolean = false): Boolean {
        // 首选：临时把输入法换成我们自己的 TypeIme，让它 commitText 逐字敲进去 —— 对面看到的是真人打字。
        userBusy = false
        if (typeByIme(user, w, h, text)) {
            boxDirty = false
            Thread.sleep(Random.nextLong(150, 260))
            return true
        }
        // 发现是你在打字：直接放弃这一轮，绝不能拿粘贴去盖掉你的草稿
        if (userBusy) return false

        // 回落：剪贴板粘贴。
        // 对面在微信里只能看到「对方正在输入…」，看不到我们输入框里的字；
        // 而每次换剪贴板都得起一次 ClipActivity 抢走焦点、键盘会收起来 —— 分段反而把「正在输入」打断。
        // 所以：一次粘贴 + 全程补按键 + 按长度停顿，效果是键盘一直亮着、字一次性进框、过一会儿才发出去。
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        sh("am start --user $user -n com.wxgate.app/.ClipActivity --es b64 $b64", 15_000, "剪贴板")
        Thread.sleep(180)

        // ClipActivity 起来后微信退到后台、焦点没了：回到微信再点输入框
        sh("am start --user $user -n com.tencent.mm/.ui.LauncherUI", 12_000, "回微信")
        Thread.sleep(200)
        if (!openKeyboard(user, w, h)) {
            Log2.add("[send] 键盘没弹出来，这条先不发，下一轮再试")
            return false
        }

        // 只有上一轮确实没发出去（框里可能还有字）才清空。
        // 正常情况微信发完会把输入框清干净，这一步就省掉了 —— 120 次退格本身要花一两秒。
        if (boxDirty) {
            sh("input keyevent 123", 6_000, "移光标")
            sh("input keyevent " + "67 ".repeat(40).trim(), 12_000, "清空")
        }
        sh("input keyevent 279", 10_000, "粘贴")
        boxDirty = true
        nudgeTyping()

        // 字进去之后一直补按键，再按字数停一会儿：对面的「对方正在输入…」从头亮到尾
        keepTyping((text.length * Random.nextLong(28, 45)).coerceIn(400L, 1500L))

        val sent = sendAndConfirm(user, w, h, text)
        endTyping()
        if (!sent) Log2.add("[send] 粘贴这条路也没发出去，下一轮再试")
        return sent
    }

    /**
     * 按回车发送，然后**回读屏幕确认到底发出去没有**。
     * 之前只按一次回车就当成功：有时回车被输入法吞掉，字停在框里，用户得自己点发送。
     */
    private fun sendAndConfirm(user: Int, w: Int, h: Int, text: String): Boolean {
        // 判「发出去了没有」最可靠的信号：**我这边的气泡数 +1**。
        // 以前靠「整屏能不能认出这句话」+「输入框空了没」，两个都会误判：
        // 小气泡 OCR 认不出、输入框在键盘上方取不准 → 明明发出去了却当失败，
        // 于是又敲一遍再发一遍，聊天里就出现同一个「(」连发三四条。
        val before = mineCountFrom(ScreenChat.capture())
        repeat(3) { attempt ->
            // 第 1 次让输入法自己按发送：TypeIme 停在前台时，adb 的 ENTER 会被 IME 窗口吞掉
            // （TypeIme 里那条 ACTION_ENTER 分支就是为这个写的，之前一直没接上）。
            if (attempt == 0) {
                sh("am broadcast -a ${TypeIme.ACTION_ENTER} -p com.wxgate.app", 8_000, "让输入法按发送")
            } else {
                sh("input keyevent 66", 10_000, "发送")
            }
            Thread.sleep(520)
            val png = ScreenChat.capture()
            val key = text.filter { it.isLetterOrDigit() }.take(12)
            val after = mineCountFrom(png)
            val grew = before >= 0 && after > before
            if (grew || (png != null && ScreenChat.sentCheck(png, key))) {
                if (attempt > 0) Log2.add("[send] 第 ${attempt + 1} 次才发出去（我的气泡 $before → $after）")
                return true
            }
            Log2.add("[send] 第 ${attempt + 1} 次回车没动静（我的气泡 $before → $after），重开键盘再试")
            // 输入法可能已经把键盘收掉了：重新点开输入框再回车
            openKeyboard(user, w, h)
            Thread.sleep(240)
        }
        // 回车一直不吃：多半是键盘没起来，或者被「+」面板/表情面板顶掉了（点输入栏右侧会点到「+」）
        sh("input keyevent 4", 8_000, "收起面板")
        Thread.sleep(240)
        if (openKeyboard(user, w, h)) {
            sh("input keyevent 66", 10_000, "再回车")
            Thread.sleep(620)
            val png = ScreenChat.capture()
            val key = text.filter { it.isLetterOrDigit() }.take(12)
            val after = mineCountFrom(png)
            if ((before >= 0 && after > before) || (png != null && ScreenChat.sentCheck(png, key))) {
                Log2.add("[send] 键盘重开后回车才发出去")
                return true
            }
        }
        // 真发不出去就把我们自己塞进去的字清掉，别留一串残字
        sh("input keyevent 123", 6_000, "光标到末尾")
        sh("input keyevent " + "67 ".repeat(60).trim(), 10_000, "清空输入框")
        boxDirty = false
        Log2.add("[send] 没发出去，输入框已清空，下一轮再来")
        return false
    }

    /** 数一数屏幕上有几个「我」的气泡；读不出来返回 -1。 */
    private fun mineCountFrom(png: ByteArray?): Int {
        if (png == null) return -1
        val bmp = ScreenChat.decode(png) ?: return -1
        val chat = ScreenChat.read(bmp, if (imeShown()) 0.55f else 0.93f) ?: return -1
        return chat.bubbles.count { it.mine }
    }
    private fun looksSent(text: String): Boolean {
        // 判「发出去」= 这段文字在整屏上出现过，且输入栏里已经没有它。
        // 不能只比自己气泡：气泡会被裁切、绿泡颜色判定偶尔失手，误报「没发出去」会导致重复回复。
        val key = text.filter { it.isLetterOrDigit() }.take(12)
        val png = ScreenChat.capture() ?: return false
        return ScreenChat.sentCheck(png, key)
    }

    /** 发完把输入状态收干净：键盘不收，对面会一直显示「对方正在输入…」。 */
    private fun endTyping() {
        boxDirty = false
        Thread.sleep(Random.nextLong(180, 320))
        if (imeShown()) sh("input keyevent 4", 5_000, "收键盘")
    }
    /**
     * 借用输入法逐字敲：把输入法临时切到 TypeIme → 广播正文 → 它用 commitText 一个字一个字打进去
     * → 打完按回车 → 再切回用户原来的输入法。
     *
     * 为什么不用 `input text`：系统那条命令只吃 ASCII，中文直接抛
     * `NullPointerException: Attempt to get length of null array`（InputShellCommand.sendText）。
     * 为什么不用剪贴板：粘贴是一瞬间的事，对面看不到「对方正在输入…」。
     */
    private fun typeByIme(user: Int, w: Int, h: Int, text: String): Boolean {
        if (text.isBlank()) return false
        val t0 = SystemClock.elapsedRealtime()
        val p = Prefs.of(this)

        // 关键：分身（u999）里的微信用的是 **user 0 的输入法服务**（dumpsys 里 session 的 userId=0），
        // 所以这里切的是 u0 的默认输入法，不能带 --user 999。
        // 读一次 settings 要走一个 shell 往返（≈0.5s），一分钟内不会变，缓存着用。
        val mono = SystemClock.elapsedRealtime()
        val cur = if (imeDefault.isNotEmpty() && mono - imeDefaultAt < 60_000L) {
            imeDefault
        } else {
            Shell.text("settings get secure default_input_method").trim().also {
                if (it.isNotEmpty()) {
                    imeDefault = it
                    imeDefaultAt = mono
                }
            }
        }
        if (cur.isEmpty()) return false
        if (cur != TypeIme.ID) {
            p.prevIme = cur
            sh("ime enable ${TypeIme.ID}", 10_000, "启用打字输入法")
            sh("ime set ${TypeIme.ID}", 10_000, "切到打字输入法")
            imeDefault = TypeIme.ID
            imeDefaultAt = mono
            Thread.sleep(320)
            // 每台机第一次切的时候验一下；后面同一个进程内不再来回读 settings，每条消息省 1 秒
            if (!imeVerified) {
                val nowIme = Shell.text("settings get secure default_input_method").trim()
                if (!nowIme.contains("wxgate")) {
                    Log2.add("[ime] 输入法没切过去（$nowIme），改用粘贴")
                    restoreIme(p)
                    return false
                }
                imeVerified = true
            }
        }

        if (!openKeyboard(user, w, h)) {
            // 这里一定要把输入法还回去：否则用户手机上就只剩一个空白键盘，打字全废
            restoreIme(p)
            return false
        }
        Thread.sleep(160)

        // （原来这里会再截一次屏、跑一次 OCR 判断「你是不是自己在打字」，
        //  这条保护早就关了，却在每条消息上白花 1.5 秒 —— 直接删掉。）

        // 敲之前先把框里可能残留的字删干净：不然新字会插在旧字中间（上一版就出过
        // 「你好呀，今天过得我用输入法…怎么样」这种缝合怪）。
        sh("input keyevent 123", 5_000, "光标到末尾")
        sh("input keyevent " + "67 ".repeat(40).trim(), 10_000, "清空输入框")
        Thread.sleep(120)

        TypeIme.committed = 0
        val b64 = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        sh("am broadcast -a ${TypeIme.ACTION_TYPE} -p com.wxgate.app --es b64 $b64", 12_000, "广播正文")

        // 等它真的把字敲完：commitText 是逐字的，committed 由 TypeIme 自己加（同一个进程，能直接读）
        val deadline = SystemClock.elapsedRealtime() + (text.length * 260L).coerceIn(1_500L, 15_000L)
        while (SystemClock.elapsedRealtime() < deadline && TypeIme.committed < text.length) {
            Thread.sleep(60)
        }
        if (TypeIme.committed == 0) {
            Log2.add("[ime] 一个字都没敲进去，改用粘贴")
            restoreIme(p)
            return false
        }
        Thread.sleep(Random.nextLong(150, 300))

        // 回车发送 + 回读屏幕确认（有时回车会被输入法吞掉，字就停在框里）
        // 实测：TypeIme 自己的输入窗口在前台时，回车会被它吞掉，连按三次都不发；
        // 先按一次返回把输入法窗口收掉、再重新点开输入框（此时键由微信接管），回车一次就发。
        sh("input keyevent 4", 8_000, "收起输入法窗口")
        Thread.sleep(240)
        openKeyboard(user, w, h)
        Thread.sleep(300)
        val sent = sendAndConfirm(user, w, h, text)
        boxDirty = !sent

        // 切回原输入法，别把键盘留成我们的空面板
        restoreIme(p)
        // 发完收键盘：不收的话对面会一直看到「对方正在输入…」
        endTyping()
        Log2.add("[ime] 逐字敲 ${TypeIme.committed} 字，用了 ${SystemClock.elapsedRealtime() - t0}ms，${if (sent) "已发出" else "没发出去"}")
        return sent
    }

    /** 把输入法切回用户原来那个。已经在上面或没记录过就什么都不做，重复调用无害。 */
    private fun restoreIme(p: Prefs) {
        val prev = p.prevIme
        if (prev.isEmpty() || prev == TypeIme.ID) return
        // imeDefault 记的是「当前默认输入法」最近一次观测值：已经是我们切回去的那个就不用再切
        if (imeDefault == prev) return
        sh("ime set $prev", 10_000, "切回原输入法")
        imeDefault = prev
        imeDefaultAt = SystemClock.elapsedRealtime()
    }

    /** 在等待期间持续补按键，让「对方正在输入…」一直亮着，而不是闪一下就消失。 */
    private fun keepTyping(ms: Long) {
        val until = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < until) {
            nudgeTyping()
            Thread.sleep(320)
        }
    }

    /** 把一段字放进剪贴板并粘贴到输入框。ClipActivity 会把焦点抢走，所以贴完要回微信、重新点输入框。 */
    private fun pastePart(user: Int, w: Int, h: Int, part: String, first: Boolean) {
        val b64 = Base64.encodeToString(part.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        sh("am start --user $user -n com.wxgate.app/.ClipActivity --es b64 $b64", 15_000, "剪贴板")
        Thread.sleep(160)

        // 回到微信（同一个任务，不会重启页面），把焦点还给它
        sh("am start --user $user -n com.tencent.mm/.ui.LauncherUI", 12_000, "回微信")
        Thread.sleep(180)

        // 输入框贴着屏幕底边，实测中心在 h 的 97% 附近；点高了会落到气泡上，键盘不会弹。
        if (!imeShown()) openKeyboard(user, w, h)

        // 第一段之前先清空上一轮可能残留的文字（空框按了也无害）
        if (first) {
            sh("input keyevent 123", 6_000, "移光标")
            sh("input keyevent " + "67 ".repeat(120).trim(), 20_000, "清空")
        }
        sh("input keyevent 279", 10_000, "粘贴")
        nudgeTyping()
    }

    /** 按句号/问号切，再合并成 2–3 段；太短就一段。 */
    private fun splitParts(text: String): List<String> {
        if (text.length < 14) return listOf(text)
        val chunks = ArrayList<String>()
        val sb = StringBuilder()
        for (ch in text) {
            sb.append(ch)
            if (ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '；' || ch == '\n') {
                chunks.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.isNotBlank()) chunks.add(sb.toString())
        if (chunks.size <= 1) return listOf(text)
        val groups = if (chunks.size <= 3) chunks.size else 3
        val per = (chunks.size + groups - 1) / groups
        return chunks.chunked(per).map { it.joinToString("") }.filter { it.isNotBlank() }
    }
    /** 跑命令，失败时把退出码和输出记进日志，方便对着真机查。 */
    private fun sh(cmd: String, ms: Long, label: String): String {
        val out = Shell.run(cmd, ms)
        if (out.code != 0) {
            Log2.add("[send] $label 退出码 ${out.code}: ${out.text.trim().take(120)}")
        }
        return out.text
    }
}
