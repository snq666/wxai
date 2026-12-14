package com.wxgate.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput

/**
 * 常驻通知：自动回复的开关在这里，比回 App 里点方便。
 * 也是保活的一部分——前台通知能降低被系统清掉的概率。
 */
object Notif {

    private const val CHANNEL = "wxgate_state"
    const val ID = 41

    private fun channel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "运行状态", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                enableVibration(false)
            }
        )
    }

    private fun action(ctx: Context, action: String, label: String, code: Int): PendingIntent {
        val i = Intent(ctx, ActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            ctx, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun build(ctx: Context): Notification {
        channel(ctx)
        val p = Prefs.of(ctx)
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (p.enabled) "微信 AI 已开启" else "微信 AI 已暂停"
        val body = if (p.enabled) {
            "今天已回 ${p.countToday()} 条 · 每 ${p.heartbeatSec} 秒看一次屏幕"
        } else {
            "点通知里的「开启」继续"
        }
        return NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_app)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .addAction(0, if (p.enabled) "暂停" else "开启", action(ctx, ActionReceiver.TOGGLE, "toggle", 2))
            .addAction(0, "看一眼", action(ctx, ActionReceiver.DUMP, "dump", 3))
            .build()
    }


    /** 配对码就地输入：用通知栏的「直接回复」，不切走设置页。 */
    const val PAIR_ID = 42
    const val CODE_KEY = "pair_code"
    private const val CHANNEL_PAIR = "wxgate_pair"

    private fun pairChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val old = nm.getNotificationChannel(CHANNEL_PAIR)
        if (old != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PAIR, "配对", NotificationManager.IMPORTANCE_HIGH).apply {
                setShowBadge(true)
                enableVibration(false)
                setSound(null, null)
            }
        )
    }

    fun pairPrompt(ctx: Context) {
        pairChannel(ctx)
        val i = Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.CODE)
        val pi = PendingIntent.getBroadcast(
            ctx, 7, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val remote = RemoteInput.Builder(CODE_KEY)
            .setLabel("6 位配对码")
            .setAllowFreeFormInput(true)
            .build()
        val act = NotificationCompat.Action.Builder(R.drawable.ic_key, "回复", pi)
            .addRemoteInput(remote)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()

        // MIUI 只在「消息类」通知上给原地回复框（语义必须是 REPLY），所以用 MessagingStyle 包一层；
        // 这条通知走独立的高优先级通道，发出来就是横幅，点开就能打字。
        val me = androidx.core.app.Person.Builder().setName("配对").setKey("pair").build()
        // HyperOS 只对「会话通知」（带快捷方式的通知）给原地回复框，所以注册一个动态快捷方式
        runCatching {
            val sc = androidx.core.graphics.drawable.IconCompat
                .createWithResource(ctx, R.drawable.ic_key)
            val shortcut = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, "pair")
                .setShortLabel("配对码")
                .setLongLabel("输入手机上的 6 位配对码")
                .setIcon(sc)
                .setLongLived(true)
                .setPerson(me)
                .setCategories(setOf("com.wxgate.app.category.PAIR"))
                .setRank(0)
                .setIntent(Intent(ctx, OnboardingActivity::class.java).setAction(Intent.ACTION_VIEW))
                .build()
            androidx.core.content.pm.ShortcutManagerCompat.pushDynamicShortcut(ctx, shortcut)
            Log2.add("adb", "快捷方式已注册：pair")
        }.onFailure { Log2.add("adb", "快捷方式注册失败：${it.message}") }
        val style = NotificationCompat.MessagingStyle(me)
            .addMessage(
                "6 位码出来后，直接在这里回复，不用切回 App。",
                System.currentTimeMillis(),
                me
            )

        val n = NotificationCompat.Builder(ctx, CHANNEL_PAIR)
            .setSmallIcon(R.drawable.ic_app)
            .setContentTitle("在这里填配对码")
            .setContentText("下拉通知栏，点「输入配对码」，填 6 位数字")
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setShortcutId("pair")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setAutoCancel(false)
            .setGroup("wxgate_pair")
            .setGroupSummary(false)
            .setAllowSystemGeneratedContextualActions(true)
            .addAction(act)
            .build()
        ctx.getSystemService(NotificationManager::class.java)?.notify(PAIR_ID, n)
    }

    fun pairPromptDone(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(PAIR_ID)
        nm.notify(
            PAIR_ID,
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_app)
                .setContentTitle("已经连上手机了")
                .setContentText("回到 App 继续下一步")
                .setAutoCancel(true)
                .build()
        )
    }
    fun update(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(ID, build(ctx))
    }

    fun cancel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(ID)
    }
}