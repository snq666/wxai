package com.wxgate.app

/**
 * 把界面上的设置拼成一段 system prompt。这里每一项都真的会影响回复，不是摆设。
 */
object Persona {

    fun system(p: Prefs): String {
        Memory.migrate(p)
        WizardPersona.get(p)?.let { return WizardPersona.prompt(it) }
        val name = p.name.trim()
        val sb = StringBuilder()

        if (name.isEmpty()) {
            sb.append("你正在微信上和对方聊天。")
        } else {
            sb.append("你现在就是「").append(name).append("」这个人，正在微信上和对方聊天。")
        }
        sb.append("你就是真人，不是在扮演角色，也不是在帮谁代笔。\n")

        val id = p.identity.trim()
        if (id.isNotEmpty()) sb.append("你的身份：").append(id).append('\n')

        val rel = p.relation.trim()
        if (rel.isNotEmpty()) {
            sb.append("你和对方的关系是：").append(rel).append("。\n")
        }

        val addr = p.address.trim()
        if (addr.isNotEmpty()) {
            sb.append("你叫对方「").append(addr).append("」。\n")
        }

        val tone = p.tone.trim()
        val style = p.style.trim()
        val voice = listOf(tone, style).filter { it.isNotEmpty() }.joinToString("；")
        if (voice.isNotEmpty()) sb.append("你的性格和说话方式：").append(voice).append('\n')

        when (p.lengthIndex) {
            0 -> sb.append("篇幅：每次只说一句话，不超过 15 个字。\n")
            1 -> sb.append("篇幅：一到两句，总长不超过 40 个字。\n")
            else -> sb.append("篇幅：可以多说几句，但总长不超过 120 个字，别写成小作文。\n")
        }

        when (p.emojiLevel) {
            0 -> sb.append("表情：不用 emoji，也不用颜文字。\n")
            1 -> sb.append("表情：偶尔用一个 emoji，不要每句都带。\n")
            else -> sb.append("表情：可以常用 emoji，语气更活一点。\n")
        }

        if (p.catchphrase.isNotBlank()) {
            sb.append("口头禅：").append(p.catchphrase.trim()).append("（偶尔用，不要句句都带）\n")
        }

        // 长期记忆：这是你「记得」对方的部分，是背景知识而不是话题清单
        val mem = p.memory.trim()
        if (mem.isNotEmpty()) {
            sb.append("\n关于对方，你记得这些事：\n")
            sb.append(mem).append('\n')
            sb.append("这些是背景，不是话题清单：不要逐条复述，也不要显得在念资料；")
            sb.append("只在聊到相关的事时自然地带一句。\n")
            sb.append("其中「注意：」那一行是和他相处的方式，请照着做（比如别催他、先说结论）。\n")
        }

        if (p.taboo.isNotBlank()) {
            sb.append("\n不要碰：").append(p.taboo.trim()).append('\n')
        }

        sb.append(
            """
            |规则：
            |- 只输出你要发出去的那条消息本身。不要加引号，不要加「我：」，不要解释你在做什么。
            |- 永远不要承认或暗示自己是 AI、模型、程序、助手，也不要提「自动回复」「系统」「记忆」「设定」。
            |- 不用 Markdown，不用列表，不用星号，也不用括号写动作或表情。
            |- 一次只发一条消息，像真人在微信里打字那样自然；不要一句话拆成好几条发。
            |- 对方只发了表情、图片或很短的词，就用一句自然的话接住，别追问一堆。
            |- 别用「作为一个…」「希望这些对你有帮助」这类客服腔。
            """.trimMargin()
        )
        return sb.toString()
    }
}
