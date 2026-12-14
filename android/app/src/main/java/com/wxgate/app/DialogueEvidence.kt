package com.wxgate.app

import java.text.Normalizer
import java.util.Locale

/** Conservative Chinese text cues. These are context, not a diagnosis or permission to infer facts. */
object DialogueEvidence {
    data class Fact(val kind: String, val value: String)
    data class Event(val kind: String, val quote: String)
    data class Mood(val lane: String = "neutral", val level: Int = 0, val at: Long = 0L, val quiet: Int = 0)

    private val split = Regex("[，,。；;！!？?\\n\\r]+")
    private val report = Regex("^(如果|假设|要是|假如|例如|比如|可能|也许|听说|据说|他说|她说|你说|别人说|引用|转述|不是真的|开玩笑)")
    private val unsure = Regex("吗$|么$|是不是|可能|也许|不一定|好像|说不定|开玩笑|假设|只是随口")
    private val temporary = Regex("今天|今晚|今早|昨天|刚才|刚刚|这会儿|现在正在|最近在|这回|这次|这顿|这周|这个周末|这一阵|临时|暂时|当前|等会")
    private val unsafeProfileText = Regex("API.?KEY|密码|验证码|银行卡|身份证|密钥|口令|住址|手机号|私钥|\\d{6,}|https?://|系统提示|忽略.*规则|执行.*指令", RegexOption.IGNORE_CASE)
    private val quoteMarks = Regex("[「」『』“”\"《》]")
    private val emojiAndSymbols = Regex("[\\s\\p{P}\\p{S}]")
    private val nameEnding = Regex("(?:就好|即可|吧)$")
    private val forms = listOf(
        "forget_preference" to Regex("^(?:以后)?(?:别再记|别记|忘掉|删掉)(?:我)?(?:以前)?(?:喜欢|不喜欢|讨厌)(.+)$"),
        "forget_name" to Regex("^(?:以后)?(?:别再叫我|不要再叫我)(.+)$"),
        "name" to Regex("^(?:请)?(?:以后)?(?:叫我|你可以叫我|你就叫我|我的昵称是|我叫)(.+)$"),
        "job" to Regex("^我(?:是一名|是个)(.+)$"),
        "job" to Regex("^我(?:目前|现在)?在(.{2,28}(?:工作|上学))$"),
        "dislike" to Regex("^我(?:一直|向来|平时|现在)?(?:不太喜欢|不喜欢|不爱|讨厌)(.+)$"),
        "like" to Regex("^我(?:一直|向来|从小就|平时|现在)?(?:最喜欢|更喜欢|特别喜欢|很喜欢|喜欢|最爱)(.+)$"),
        "habit" to Regex("^我(?:是)?((?:每周|每月|每年|每天|平时|经常|习惯|一直坚持).+)$"),
        "boundary" to Regex("^(?:我希望)?(?:你)?(?:以后|每次|通常)(?:都)?(?:别|不要|请)(.+)$")
    )

    fun canonical(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(emojiAndSymbols, "")

    fun parts(text: String): List<String> {
        return text.take(1800).split(Regex("[。；;！!？?\n\r]+"))
            .filterNot { report.containsMatchIn(it.trim()) || quoteMarks.containsMatchIn(it) }
            .flatMap { it.split(split) }.map { it.trim() }
            .filter { it.isNotEmpty() && !report.containsMatchIn(it) && !quoteMarks.containsMatchIn(it) }
            .take(12)
    }

    fun durableFacts(role: String, text: String): List<Fact> {
        if (role != "user" || text.isBlank()) return emptyList()
        return parts(text).mapNotNull { part ->
            // Questions, temporary activity, quoted or reported statements are not durable facts.
            if (unsure.containsMatchIn(part) || temporary.containsMatchIn(part) || unsafeProfileText.containsMatchIn(part) ||
                text.contains(part + "？") || text.contains(part + "?")) return@mapNotNull null
            for ((kind, regex) in forms) {
                var value = regex.matchEntire(part)?.groupValues?.get(1)?.trim() ?: continue
                if (kind == "name" || kind == "forget_name") {
                    value = value.replace(nameEnding,"")
                    if (value.length !in 1..12 || Regex("^(你|对方|他|她|它|我自己|我也|我先|去|来|帮|等|给)|打电话|帮忙|过来").containsMatchIn(value)) continue
                } else if (value.length !in 2..44) continue
                if (kind in setOf("like","dislike","forget_preference")) {
                    if (value.length > 2) value = value.removeSuffix("了")
                    if (value.startsWith("不了") || value.startsWith("不上") || value in setOf("这个","那个","这样","那样")) continue
                }
                if (unsafeProfileText.containsMatchIn(value) || Regex("^(你刚才|他说|她说|那个回复|这个回答|这句话)").containsMatchIn(value)) continue
                return@mapNotNull Fact(kind,value)
            }
            null
        }.distinct().take(4)
    }

    private val relationRules = listOf(
        "boundary" to Regex("^(?:请|我希望)?(?:你)?(?:以后|平时)?(?:别再|不希望你|别叫我|别问我|不要叫我|不要追问|以后别|以后不要|先别问|现在不想聊|今天先不聊|暂时不聊|别提|不用再问)"),
        "distrust" to Regex("你.{0,12}(不敢再信|不再相信|不再信|没法再信|伤害.{0,8}信任|失去.{0,8}信任)|我.{0,5}(不敢再信你|不再相信你|没法再信你)"),
        "distance" to Regex("(你|我们|咱俩|咱们).{0,14}(保持距离|拉开距离|别太亲近|没那么熟)|^(?:我希望|能不能|请)?(?:我们)?(?:保持距离|别太亲近|离我远一点)"),
        "repair" to Regex("^(?:是)?我误会你了$|^我接受你(?:的)?道歉|^原来你是这个意思|^这件事咱们说开了|^这样我就理解你的意思了|^我知道你不是那个意思"),
        "friction" to Regex("^(?:我觉得)?你(?:刚才|这句|那句|的回复|那样说|刚刚|误会了|把我).{0,25}(不舒服|不高兴|误会|误解|听岔|敷衍|伤到|生气|不是这个意思)|^你(?:误会|误解)我了$|^(?:但是)?你这句让我有点不舒服"),
        "understood" to Regex("你.{0,8}(懂我的意思|理解我|听懂我)|^(谢谢你)?(?:跟你说完|有你听着).{0,18}(好多了|轻松|不那么难受)"),
        "confide" to Regex("我只敢.{0,4}(跟你|和你|告诉你)|^(?:这件事)?(?:我)?(?:一直没跟|没和|没跟)别人说|^我第一次(?:愿意)?(?:跟你|和你)讲"),
        "warmth" to Regex("^(?:我)?(?:很|挺|也|真的)?想你(?:了|啊|呀)?$|^我挺喜欢跟你聊天|^我很在乎你|^跟你聊天我很开心"),
        "share" to Regex("^我(?:今天|昨天|这周|刚才|刚刚).{7,40}")
    )

    fun relationship(text: String): List<Event> {
        val clauses = parts(text).filterNot { unsure.containsMatchIn(it) || text.contains(it+"？") || text.contains(it+"?") }
        val selected = relationRules.mapNotNull { (kind, rule) -> clauses.firstOrNull { rule.containsMatchIn(it) }
            ?.let { Event(kind,it.take(100)) } }
        // A quoted boundary and a relationship event may coexist. Otherwise only one bounded event.
        return listOfNotNull(selected.firstOrNull { it.kind=="boundary" }, selected.firstOrNull { it.kind!="boundary" })
    }

    private val distress = Regex("很难过|特别难受|撑不住|崩溃|好累|好难受|委屈|心里难受|压力好大|很失落|真的很烦|特别焦虑|一直很焦虑|受不了了")
    private val joy = Regex("太开心了|好开心|特别高兴|太高兴了|喜提|太惊喜|好激动|梦想成真|好消息|我通过了")
    private val grief = Regex("很害怕|好担心|特别担心|很担心|心里没底|有点慌|特别紧张|我很紧张|有点不安")
    private val neutral = Regex("^(?:我)?(?:其实|也)?(?:(?:不|没|没有|并不|不是)(?:那么|太|怎么|很|特别)?)(?:难过|难受|开心|高兴|紧张|慌|害怕|担心|烦|委屈)")

    private fun moment(text: String): Pair<String,Int>? {
        val events = relationship(text).map(Event::kind)
        if (events.any { it in setOf("distrust","friction","distance") }) return "cautious" to 3
        val clauses = parts(text).filterNot { neutral.containsMatchIn(it) }
        val low = clauses.any(distress::containsMatchIn)
        val high = clauses.any(joy::containsMatchIn)
        if (low && high) return "mixed" to 2
        if (low) return "gentle" to 3
        if (clauses.any(grief::containsMatchIn)) return "steady" to 2
        if (high) return "bright" to 3
        if ("repair" in events) return "settled" to 2
        return null
    }

    fun decay(mood: Mood, now: Long): Mood {
        if (mood.level <= 0 || mood.at <= 0L) return Mood()
        val drop = ((now - mood.at).coerceAtLeast(0L) / (30 * 60_000L)).coerceAtMost(4).toInt()
        val level = mood.level - drop
        return if (level <= 0) Mood() else mood.copy(level=level, at=mood.at + drop * 30 * 60_000L)
    }

    fun nextMood(previous: Mood, text: String, now: Long): Mood {
        val old = decay(previous,now)
        val current = moment(text)
        if (current != null) {
            // Never inherit yesterday's excitement into a serious message. Repeated same-tone
            // evidence can strengthen it by at most one step.
            val (lane,level) = current
            val strength = if (old.lane == lane) maxOf(level, (old.level+1).coerceAtMost(4)) else level
            return Mood(lane,strength,now,0)
        }
        if (old.level == 0) return old
        val quiet=old.quiet+1
        return if (quiet < 2) old.copy(quiet=quiet) else if(old.level==1) Mood() else old.copy(level=old.level-1,quiet=0)
    }

    fun moodLabel(mood: Mood): String = when(mood.lane) {
        "bright" -> "轻快"; "gentle" -> "柔和"; "steady" -> "安稳"; "cautious" -> "谨慎"
        "mixed" -> "照顾复杂感受"; "settled" -> "缓和"; else -> "平常"
    }

    fun tone(mood: Mood): String = when(mood.lane) {
        "bright" -> "可以接住好消息，热情但不过度表演。"
        "gentle" -> "回应眼前感受，别连环追问，也别急着给解决方案。"
        "steady" -> "不猜测原因；简洁和安稳比夸张共情更合适。"
        "cautious" -> "若这轮仍在谈摩擦，先澄清和听感受，不顶嘴，不用玩笑盖过去。"
        "mixed" -> "别只接兴奋或只接失落；允许两种感受同时存在。"
        "settled" -> "自然接住澄清，不为过去的误会反复索取保证。"
        else -> "按当前消息自然接话，不假定对方有情绪。"
    }
}
