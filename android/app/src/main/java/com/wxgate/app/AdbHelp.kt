package com.wxgate.app

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 「连不上手机」的说明框。
 *
 * 之前点「连接手机」是在后台闷头重连，失败什么都不说 —— 用户看到的就是「点了没反应」。
 * 这里把原因和下一步都摆出来：要么去把无线调试打开，要么重新配一次码。
 */
object AdbHelp {

    fun show(ctx: Context, message: String, onRetry: () -> Unit = {}) {
        MaterialAlertDialogBuilder(ctx)
            .setTitle("连不上手机")
            .setMessage(message.ifBlank { "手机那边没连上。去开发者选项看一眼「无线调试」。" })
            .setPositiveButton("去开发者选项") { _, _ ->
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
            .setNeutralButton("重新配对") { _, _ ->
                AdbDialog.show(ctx) { onRetry() }
            }
            .setNegativeButton("知道了") { _, _ -> }
            .show()
    }
}