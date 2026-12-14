package com.wxgate.app

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Device-local at request time; never persist it as a turn, a memory, or a card trait. */
internal object ReplyTime {
    private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd EEEE HH:mm 'UTC'xxx", Locale.SIMPLIFIED_CHINESE)

    fun context(now: ZonedDateTime = ZonedDateTime.now()): String =
        "回复此刻的手机本地时间：" + now.format(format) + "。" +
        "只在话题需要时参考这个时间，不要例行报时或问候，也不要凭时刻猜测谁正在吃饭、睡觉或工作。" +
        "历史消息、回忆、约定和对方明确提到的异地时间，按各自的时间理解，不当成此刻。"
}
