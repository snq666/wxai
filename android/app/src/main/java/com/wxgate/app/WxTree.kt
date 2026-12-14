package com.wxgate.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 从无障碍树里把「一个聊天窗口」读出来：标题、气泡、输入框、发送按钮。
 *
 * 微信不同版本的控件 id 会变，所以这里一律按结构和位置判断，不写死 id。
 * 解析不出来的情况由「导出界面结构」兜底，把真实节点树拿出来再调。
 */
object WxTree {

    const val WECHAT_PKG = "com.tencent.mm"

    data class Bubble(val text: String, val mine: Boolean, val top: Int, val bottom: Int)

    data class Snapshot(
        val pkg: String?,
        val title: String?,
        val input: AccessibilityNodeInfo?,
        val sendButton: AccessibilityNodeInfo?,
        val bubbles: List<Bubble>,
        val screenW: Int,
        val screenH: Int
    ) {
        fun last(): Bubble? = bubbles.lastOrNull()
    }

    private val TIME_ONLY = Regex("""^(\d{1,2}[:：]\d{2}|(昨天|前天|今天|星期[一二三四五六日天])?\s*(上午|下午|凌晨|晚上)?\s*\d{1,2}[:：]\d{2})$""")
    private val DATE_ONLY = Regex("""^(\d{4}年)?\d{1,2}月\d{1,2}日.*$""")
    private val SYSTEM_TEXTS = setOf(
        "以下为新消息", "查看更多消息", "该消息已撤回", "你撤回了一条消息",
        "对方正在输入", "消息已发出，但被对方拒收了", "发送"
    )

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<Pair<AccessibilityNodeInfo, Int>>, depth: Int) {
        if (node == null || out.size > 6000) return
        out.add(node to depth)
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), out, depth + 1)
        }
    }

    fun nodes(root: AccessibilityNodeInfo?): List<Pair<AccessibilityNodeInfo, Int>> {
        val out = ArrayList<Pair<AccessibilityNodeInfo, Int>>(512)
        walk(root, out, 0)
        return out
    }

    private fun rectOf(node: AccessibilityNodeInfo): Rect {
        val r = Rect()
        node.getBoundsInScreen(r)
        return r
    }

    fun snapshot(service: AccessibilityService): Snapshot? {
        val root = service.rootInActiveWindow ?: return null
        val dm = service.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val all = nodes(root)

        val input = all.firstOrNull { (n, _) ->
            n.isEditable && (n.className?.toString()?.contains("EditText") == true)
        }?.first ?: all.firstOrNull { (n, _) -> n.isEditable }?.first

        val inputTop = input?.let { rectOf(it).top } ?: (h * 0.88).toInt()

        val titleNode = detectTitle(all, w, h, inputTop)
        val titleRect = titleNode?.let { rectOf(it) }
        val messageTop = (titleRect?.bottom ?: (h * 0.10).toInt()) + 2
        val messageBottom = inputTop - 2

        val bubbles = collectBubbles(all, w, messageTop, messageBottom)

        val send = all.firstOrNull { (n, _) ->
            val t = n.text?.toString()?.trim()
            val cd = n.contentDescription?.toString()?.trim()
            n.isClickable && (t == "发送" || cd == "发送" || cd == "Send")
        }?.first

        return Snapshot(
            pkg = root.packageName?.toString(),
            title = titleNode?.text?.toString()?.trim(),
            input = input,
            sendButton = send,
            bubbles = bubbles,
            screenW = w,
            screenH = h
        )
    }

    private fun detectTitle(
        all: List<Pair<AccessibilityNodeInfo, Int>>,
        w: Int,
        h: Int,
        inputTop: Int
    ): AccessibilityNodeInfo? {
        val topBand = (h * 0.13).toInt()
        return all.asSequence()
            .map { it.first }
            .filter { n ->
                val t = n.text?.toString()?.trim()
                if (t.isNullOrEmpty()) return@filter false
                if (t.length > 24) return@filter false
                if (isNoiseText(t)) return@filter false
                val r = rectOf(n)
                r.width() > 0 && r.top >= 0 && r.bottom <= topBand && r.bottom <= inputTop
            }
            .maxByOrNull { rectOf(it).width() }
    }

    private fun collectBubbles(
        all: List<Pair<AccessibilityNodeInfo, Int>>,
        w: Int,
        messageTop: Int,
        messageBottom: Int
    ): List<Bubble> {
        val raw = ArrayList<Bubble>(64)
        for ((n, _) in all) {
            val cls = n.className?.toString() ?: continue
            if (!cls.contains("TextView") && !cls.contains("EditText")) continue
            if (n.isEditable) continue
            val text = n.text?.toString()?.trim() ?: continue
            if (text.isEmpty()) continue
            if (text in SYSTEM_TEXTS) continue
            if (isNoiseText(text)) continue

            val r = rectOf(n)
            if (r.width() <= 0 || r.height() <= 0) continue
            if (r.top < messageTop || r.bottom > messageBottom) continue

            val distLeft = r.left
            val distRight = w - r.right
            // 贴在中间多半是时间/系统提示，不当成气泡
            if (Math.abs(distLeft - distRight) < (w * 0.05).toInt() && text.length <= 20) continue
            val mine = distRight < distLeft

            // 同一个气泡可能被内外两层节点重复暴露
            val dup = raw.any { it.text == text && Math.abs(it.top - r.top) < 8 }
            if (dup) continue

            raw.add(Bubble(text, mine, r.top, r.bottom))
        }
        raw.sortBy { it.top }
        return raw
    }

    private fun isNoiseText(text: String): Boolean {
        if (TIME_ONLY.matches(text)) return true
        if (DATE_ONLY.matches(text) && text.length <= 10) return true
        if (text == "发送" || text == "更多" || text == "返回") return true
        return false
    }

    /** 把当前界面结构导成文本，用来对着真实节点调解析规则。 */
    fun dump(root: AccessibilityNodeInfo?): String {
        if (root == null) return "(root 为空)"
        val all = nodes(root)
        val sb = StringBuilder()
        sb.append("package=").append(root.packageName).append('\n')
        sb.append("nodes=").append(all.size).append('\n')
        sb.append("---\n")
        for ((n, depth) in all) {
            val r = rectOf(n)
            val flags = StringBuilder()
            if (n.isClickable) flags.append("C")
            if (n.isEditable) flags.append("E")
            if (n.isScrollable) flags.append("S")
            if (n.isCheckable) flags.append("K")
            if (n.isFocusable) flags.append("F")
            val text = n.text?.toString()?.replace("\n", "\\n")?.take(80) ?: ""
            val cd = n.contentDescription?.toString()?.replace("\n", "\\n")?.take(40) ?: ""
            sb.append("  ".repeat(depth.coerceAtMost(24)))
                .append(n.className?.toString()?.substringAfterLast('.') ?: "?")
                .append(" [").append(r.left).append(',').append(r.top).append(',')
                .append(r.right).append(',').append(r.bottom).append(']')
            if (flags.isNotEmpty()) sb.append(" {").append(flags).append('}')
            val id = n.viewIdResourceName
            if (id != null) sb.append(" id=").append(id.substringAfterLast('/'))
            if (text.isNotEmpty()) sb.append(" t=\"").append(text).append('"')
            if (cd.isNotEmpty()) sb.append(" cd=\"").append(cd).append('"')
            sb.append('\n')
        }
        return sb.toString()
    }
}