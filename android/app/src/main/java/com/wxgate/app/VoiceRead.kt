package com.wxgate.app

/**
 * 让程序「听懂」对方发来的语音消息。
 *
 * 微信语音气泡里没有文字，OCR 只能读到「8"」这样的时长。这里借微信自己的
 * 「转文字」：长按气泡 → 菜单里点「转文字」 → 气泡下面会出现识别结果，
 * 再把那段文字读出来。全程只用 shell 点击，不需要录音、不需要电脑。
 */
object VoiceRead {

    /** 语音气泡被 OCR 读出来通常是 8" / 12” / 8' 这种「数字 + 引号」。 */
    private val DURATION = Regex("""^\s*(\d{1,3})\s*["'″′’”]{0,3}\s*$""")

    fun looksVoice(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (DURATION.matches(t)) return true
        return t == "语音" || t == "[语音]"
    }

    /** 更宽松的判据：OCR 对语音气泡读不出字（空）、或只读出一两个字符/数字，都当语音试一次。 */
    fun maybeVoice(text: String): Boolean {
        val t = text.trim()
        if (looksVoice(t)) return true
        if (t.isEmpty()) return true
        return t.length <= 4 && t.any { it.isDigit() }
    }

    /**
     * 长按最后一颗对方语音气泡，点「转文字」，把识别出的文字读回来。
     * 失败返回 null（调用方按「没听懂」处理，不会乱回）。
     */
    fun transcribe(chat: ScreenChat.Chat, user: Int): String? {
        val bubble = chat.bubbles.lastOrNull { !it.mine && maybeVoice(it.text) } ?: return null
        val w = chat.width
        val x = (w * 0.30f).toInt()
        val y = ((bubble.top + bubble.bottom) / 2).coerceIn(1, chat.height - 2)

        Log2.add("[voice] 长按语音气泡 @($x,$y)，时长字=${bubble.text.trim()}")
        Shell.run("input swipe $x $y $x $y 800", 8_000)
        Thread.sleep(450)

        val menuPng = ScreenChat.capture()
        if (menuPng == null) {
            Log2.add("[voice] 长按后没截到图")
            return null
        }
        // 菜单项各版本叫法不同：转文字 / 转换为文字 / 识别文字，逐个试
        var hit: Pair<Int, Int>? = null
        var hitName = ""
        for (name in listOf("转文字", "转换", "文字", "识别")) {
            hit = Locate.byText(menuPng, name)
            if (hit != null) {
                hitName = name
                break
            }
        }
        if (hit == null) {
            Log2.add("[voice] 菜单里没找到「转文字」")
            Shell.run("input keyevent 4", 4_000)
            return null
        }
        Shell.run("input tap ${hit.first} ${hit.second}", 6_000)
        Log2.add("[voice] 点了「$hitName」@${hit.first},${hit.second}")

        // 识别结果出现在气泡下方，等它出来（最多试 4 次、约 3 秒）
        var best: String? = null
        repeat(4) {
            Thread.sleep(650)
            val png = ScreenChat.capture() ?: return@repeat
            val bm = ScreenChat.decode(png) ?: return@repeat
            val after = ScreenChat.read(bm) ?: return@repeat
            val band = after.bubbles.filter {
                !it.mine && it.top >= bubble.bottom - 90 && it.top <= bubble.bottom + 620
            }
            val text = band
                .map { it.text.trim() }
                .filter { t ->
                    t.length >= 2 && !looksVoice(t) &&
                        !t.contains("转文字") && !t.contains("取消") &&
                        !t.contains("收藏") && !t.contains("删除")
                }
                .joinToString("")
            if (text.length > (best?.length ?: 0)) best = text
        }

        val heard = best
        if (heard.isNullOrBlank()) {
            Log2.add("[voice] 转文字点了，但没读到识别结果")
            return null
        }
        Log2.add("[voice] 听懂了：${heard.take(40)}")
        return heard
    }
}