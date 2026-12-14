package com.wxgate.app

import android.content.Context
import android.provider.Settings

/**
 * 把系统的「休眠时间」改成永不，这样微信一直停在会话页也不会熄。
 * 副作用是耗电，回到原来时长要手动关。
 */
object KeepScreen {

    fun on(ctx: Context): Boolean =
        Prefs.of(ctx).keepScreen && Settings.System.canWrite(ctx)

    /** 需要先有 WRITE_SETTINGS 权限，没有就返回 false */
    fun enable(ctx: Context): Boolean {
        if (!Settings.System.canWrite(ctx)) return false
        val p = Prefs.of(ctx)
        val cr = ctx.contentResolver
        val cur = Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 60_000)
        if (!p.keepScreen) p.screenTimeoutOrig = cur
        Settings.System.putInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, Int.MAX_VALUE)
        p.keepScreen = true
        Log2.add("screen", "屏幕已设为常亮（原值 ${cur}ms）")
        return true
    }

    fun disable(ctx: Context): Boolean {
        if (!Settings.System.canWrite(ctx)) return false
        val p = Prefs.of(ctx)
        Settings.System.putInt(
            ctx.contentResolver,
            Settings.System.SCREEN_OFF_TIMEOUT,
            p.screenTimeoutOrig
        )
        p.keepScreen = false
        Log2.add("screen", "已恢复原来的休眠时间")
        return true
    }
}