package com.wxgate.app

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 所有可配置项的单一来源。界面写入、服务读取。
 */
class Prefs private constructor(private val sp: SharedPreferences) {

    companion object {
        private const val FILE = "wxgate"

        @Volatile
        private var cached: Prefs? = null

        fun of(context: Context): Prefs {
            cached?.let { return it }
            synchronized(Prefs::class.java) {
                cached?.let { return it }
                val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                return Prefs(sp).also { cached = it }
            }
        }
    }

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    val wizardPersona: String
        get() = sp.getString("wizard_persona", "").orEmpty()

    val personaCardCount get() = sp.getInt("persona_card_count", 0)
    val activeCardNumber get() = sp.getInt("persona_card_active", 0)
    fun savedPersonaCard(number: Int) = sp.getString("persona_card_$number", null)

    /** Publish the library entry, active indicator and actual reply persona in one edit. */
    fun selectPersonaCard(number: Int, raw: String) {
        val edit = sp.edit().putInt("persona_card_active", number).putString("wizard_persona", raw)
        if (number > 0) {
            edit.putString("persona_card_$number", raw)
            if (number > personaCardCount) edit.putInt("persona_card_count", number)
        }
        edit.apply()
    }

    fun watchPersonaMemory(listener: SharedPreferences.OnSharedPreferenceChangeListener, enabled: Boolean) {
        if (enabled) sp.registerOnSharedPreferenceChangeListener(listener)
        else sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    var wizardRelations: String
        get() = sp.getString("wizard_relations", "").orEmpty()
        set(v) = sp.edit().putString("wizard_relations", v).apply()

    var wizardLastRelation: String
        get() = sp.getString("wizard_last_relation", "").orEmpty()
        set(v) = sp.edit().putString("wizard_last_relation", v).apply()

    var verifiedMemory: String
        get() = sp.getString("verified_memory", "").orEmpty()
        set(v) = sp.edit().putString("verified_memory", v).apply()

    var lastMemoryScope: String
        get() = sp.getString("last_memory_scope", "").orEmpty()
        set(v) = sp.edit().putString("last_memory_scope", v).apply()

    var memoryArchive: String
        get() = sp.getString("memory_archive", "").orEmpty()
        set(v) = sp.edit().putString("memory_archive", v).apply()

    var memoryFormat: Int
        get() = sp.getInt("memory_format", 0)
        set(v) = sp.edit().putInt("memory_format", v).apply()

    /** 引导页（连接手机、通知、后台、常亮）走完才进主界面 */
    var pairCardWanted: Boolean
        get() = sp.getBoolean("pair_card_wanted", false)
        set(v) = sp.edit().putBoolean("pair_card_wanted", v).apply()

    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    /**
     * 这台手机已经配过一次对了。配过之后钥匙就存在 App 私有目录里，
     * 以后只需要「连」，不该再让用户看到配对码输入框。
     */
    /** 只要以前配对成功过（或存过 host），就永不再弹配对框 */
    val pairedBefore: Boolean
        get() = paired || adbHost.isNotBlank()
    var paired: Boolean
        get() = sp.getBoolean("paired", false)
        set(v) = sp.edit().putBoolean("paired", v).apply()

    var baseUrl: String
        get() = sp.getString("base_url", "https://api.deepseek.com/v1") ?: ""
        set(v) = sp.edit().putString("base_url", v.trim()).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = sp.getString("model", "deepseek-chat") ?: ""
        set(v) = sp.edit().putString("model", v.trim()).apply()

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) = sp.edit().putString("name", v).apply()

    var identity: String
        get() = sp.getString("identity", "") ?: ""
        set(v) = sp.edit().putString("identity", v).apply()

    var address: String
        get() = sp.getString("address", "") ?: ""
        set(v) = sp.edit().putString("address", v).apply()

    var style: String
        get() = sp.getString("style", "") ?: ""
        set(v) = sp.edit().putString("style", v).apply()

    /** 0 = 很短, 1 = 适中, 2 = 详细 */
    var lengthIndex: Int
        get() = sp.getInt("length_index", 1)
        set(v) = sp.edit().putInt("length_index", v).apply()

    var catchphrase: String
        get() = sp.getString("catchphrase", "") ?: ""
        set(v) = sp.edit().putString("catchphrase", v).apply()

    var emojiHabit: String
        get() = sp.getString("emoji_habit", "") ?: ""
        set(v) = sp.edit().putString("emoji_habit", v).apply()

    var taboo: String
        get() = sp.getString("taboo", "") ?: ""
        set(v) = sp.edit().putString("taboo", v).apply()

    var whitelist: String
        get() = sp.getString("whitelist", "") ?: ""
        set(v) = sp.edit().putString("whitelist", v).apply()

    /** 长期记忆：关于对方的、跨对话保留的事实。 */
    var memory: String
        get() = sp.getString("memory", "") ?: ""
        set(v) = sp.edit().putString("memory", v).apply()

    /** 是否自动整理记忆 */
    var memoryAuto: Boolean
        get() = sp.getBoolean("memory_auto", true)
        set(v) = sp.edit().putBoolean("memory_auto", v).apply()

    /** 上次整理记忆的时间（毫秒） */
    var memoryAt: Long
        get() = sp.getLong("memory_at", 0L)
        set(v) = sp.edit().putLong("memory_at", v).apply()

    /** 关系的「温度」0..100，随聊天上下浮动，不是单调递增 */
    var warmth: Int
        get() = sp.getInt("warmth", 20)
        set(v) = sp.edit().putInt("warmth", v.coerceIn(0, 100)).apply()

    /** 她现在的关系阶段（自己写的，可为空 → 由温度推） */
    var stage: String
        get() = sp.getString("stage", "") ?: ""
        set(v) = sp.edit().putString("stage", v).apply()

    /** 她这会儿的心情与强度 1..5 */
    var mood: String
        get() = sp.getString("mood", "平静") ?: "平静"
        set(v) = sp.edit().putString("mood", v).apply()

    var moodLevel: Int
        get() = sp.getInt("mood_level", 2)
        set(v) = sp.edit().putInt("mood_level", v.coerceIn(1, 5)).apply()

    var moodAt: Long
        get() = sp.getLong("mood_at", 0L)
        set(v) = sp.edit().putLong("mood_at", v).apply()

    /** 关系/情绪是否随聊天自己变 */
    var evolveOn: Boolean
        get() = sp.getBoolean("evolve_on", true)
        set(v) = sp.edit().putBoolean("evolve_on", v).apply()

    var evolveAt: Long
        get() = sp.getLong("evolve_at", 0L)
        set(v) = sp.edit().putLong("evolve_at", v).apply()

    /** 最近一次算出来的「下一句什么口气」，只给日志/调试看，也顺手塞进 prompt */
    var lastTone: String
        get() = sp.getString("last_tone", "") ?: ""
        set(v) = sp.edit().putString("last_tone", v).apply()

    /** 最短回复间隔，秒 */
    var minIntervalSec: Int
        get() = sp.getInt("min_interval_sec", 8)
        set(v) = sp.edit().putInt("min_interval_sec", v).apply()

    /** 空闲巡检间隔，0 = 关闭（纯事件驱动） */
    var heartbeatSec: Int
        get() = sp.getInt("heartbeat_sec", 60)
        set(v) = sp.edit().putInt("heartbeat_sec", v).apply()

    /** 语音回复：短句发语音气泡，长句还是打字。 */
    var voiceReply: Boolean
        get() = sp.getBoolean("voice_reply", false)
        set(v) = sp.edit().putBoolean("voice_reply", v).apply()

    /** 超过这个字数就不发语音（按住录音太久很怪）。 */
    var voiceLenMax: Int
        get() = sp.getInt("voice_len_max", 32)
        set(v) = sp.edit().putInt("voice_len_max", v).apply()

    /** 听懂语音：对方发语音时，长按气泡点「转文字」再把文字读出来。 */
    var voiceRead: Boolean
        get() = sp.getBoolean("voice_read", false)
        set(v) = sp.edit().putBoolean("voice_read", v).apply()

    /** 电脑端语音合成服务的地址，例如 http://192.168.137.1:3910 */
    var pcUrl: String
        get() = sp.getString("pc_url", "") ?: ""
        set(v) = sp.edit().putString("pc_url", v).apply()

    /** 是否已把系统「休眠时间」调成永不熄灭 */
    var keepScreen: Boolean
        get() = sp.getBoolean("keep_screen", false)
        set(v) = sp.edit().putBoolean("keep_screen", v).apply()

    /** 改之前系统原本的屏幕超时，恢复时用 */
    var screenTimeoutOrig: Int
        get() = sp.getInt("screen_timeout_orig", 60_000)
        set(v) = sp.edit().putInt("screen_timeout_orig", v).apply()

    /** 外观：system / light / dark */
    var themeMode: String
        get() = sp.getString("theme_mode", "system") ?: "system"
        set(v) = sp.edit().putString("theme_mode", v).apply()

    var repliedToday: Int
        get() = sp.getInt("replied_today", 0)
        set(v) = sp.edit().putInt("replied_today", v).apply()

    var lastKey: String
        get() = sp.getString("last_key", "") ?: ""
        set(v) = sp.edit().putString("last_key", v).apply()

    /** 上一次回过的那句话的「去标点版」。OCR 每次都会多认/少认几个标点，用它比才稳。 */
    var lastKeyNorm: String
        get() = sp.getString("last_key_norm", "") ?: ""
        set(v) = sp.edit().putString("last_key_norm", v).apply()

    var lastKeyAt: Long
        get() = sp.getLong("last_key_at", 0L)
        set(v) = sp.edit().putLong("last_key_at", v).apply()

    /** 上一次回复的是哪个会话、哪句话（去掉标点后）、当时对方气泡有几条 —— 防重复回复的三重保险 */
    var replyTitle: String
        get() = sp.getString("reply_title", "") ?: ""
        set(v) = sp.edit().putString("reply_title", v).apply()

    var replyNorm: String
        get() = sp.getString("reply_norm", "") ?: ""
        set(v) = sp.edit().putString("reply_norm", v).apply()

    var replyCount: Int
        get() = sp.getInt("reply_count", 0)
        set(v) = sp.edit().putInt("reply_count", v).apply()

    var repliedDay: String
        get() = sp.getString("replied_day", "") ?: ""
        set(v) = sp.edit().putString("replied_day", v).apply()

    /** 打字前记下用户原本的输入法 id，用完之后切回去 */
    var prevIme: String
        get() = sp.getString("prev_ime", "") ?: ""
        set(v) = sp.edit().putString("prev_ime", v).apply()

    /** adb 无线调试：电脑/手机 IP（通常就是本机 wlan 地址） */
    var adbHost: String
        get() = sp.getString("adb_host", "") ?: ""
        set(v) = sp.edit().putString("adb_host", v).apply()

    /** adb 调试端口（「无线调试」页上那个 IP:端口 的端口） */
    var adbPort: Int
        get() = sp.getInt("adb_port", 0)
        set(v) = sp.edit().putInt("adb_port", v).apply()

    /** 语气标签，用「、」连接，例如「温柔、慢热」 */
    var tone: String
        get() = sp.getString("tone", "") ?: ""
        set(v) = sp.edit().putString("tone", v).apply()

    /** 和对方的关系，例如「女朋友」 */
    var relation: String
        get() = sp.getString("relation", "") ?: ""
        set(v) = sp.edit().putString("relation", v).apply()

    /** 表情用量：0 不用、1 偶尔、2 常用 */
    var emojiLevel: Int
        get() = sp.getInt("emoji_level", 1)
        set(v) = sp.edit().putInt("emoji_level", v).apply()

    /** 最近一轮对话（u|内容 或 a|内容，一行一条），给「现在整理一次」这类离线操作兜底 */
    var transcript: String
        get() = sp.getString("transcript", "") ?: ""
        set(v) = sp.edit().putString("transcript", v).apply()

    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun countToday(): Int = if (repliedDay == today()) repliedToday else 0

    fun bumpToday() {
        val d = today()
        val n = if (repliedDay == d) repliedToday else 0
        sp.edit().putString("replied_day", d).putInt("replied_today", n + 1).apply()
    }

    fun whitelistEntries(): List<String> =
        whitelist.split('\n', ',', '，').map { it.trim() }.filter { it.isNotEmpty() }
}
