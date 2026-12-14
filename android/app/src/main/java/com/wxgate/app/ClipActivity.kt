package com.wxgate.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.util.Base64

/**
 * 只做一件事：把文字放进「当前用户」的剪贴板，然后立刻退出。
 *
 * 为什么必须单独一个 Activity：剪贴板按系统用户隔离。分身（user 999）和主空间（user 0）
 * 各有一份剪贴板，所以往分身里粘贴，必须在分身里跑一次这个 Activity。
 * 之后用 `input keyevent 279` 粘贴、`input keyevent 66` 发送。
 *
 * 文字走 base64（参数名 b64），这样中文、引号、换行都不会在 shell 里被拆坏。
 */
class ClipActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b64 = intent?.getStringExtra("b64").orEmpty()
        val plain = intent?.getStringExtra("t").orEmpty()
        val text = if (b64.isNotEmpty()) {
            try {
                String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
        } else plain

        if (text.isNotEmpty()) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("wxgateway", text))
        }
        finish()
    }
}