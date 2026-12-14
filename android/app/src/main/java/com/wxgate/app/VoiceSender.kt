package com.wxgate.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 语音回复：把一句合成的语音「喂」给微信的录音键。
 *
 * 微信语音是按住 MediaRecorder 录 MIC（AudioSource=1，没开回声消除），
 * 所以我们这边：切到语音模式 → 长按住「按住 说话」→ 同时外放 TTS →
 * 松手，微信就会把这一段当成本人说的语音发出去。
 */
object VoiceSender {

    private var cachedMode = false

    /** 只有插了 USB/3.5mm 回环（声卡）时才发语音：否则声音走扬声器、麦克风录到的是空气，发出去是一条空语音。 */
    private fun loopbackReady(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val names = outs.joinToString(",") { "${it.type}:${it.productName}" }
        val ready = outs.any {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (!ready) {
            Log2.add("[voice] 没插声卡/耳机（当前输出=$names），会录成空语音，这条改成打字")
        } else {
            Log2.add("[voice] 输出设备=$names → 可以录")
        }
        return ready
    }

    fun send(ctx: Context, user: Int, w: Int, h: Int, text: String): Boolean {
        if (!loopbackReady(ctx)) return false
        val audio = PcVoice.synth(ctx, text)
        if (audio == null) {
            Log2.add("[voice] 合成失败，这条改成打字")
            return false
        }
        val f = File(ctx.cacheDir, "reply.wav")
        try {
            f.writeBytes(audio)
        } catch (e: Throwable) {
            Log2.add("[voice] 写文件失败：${e.message}")
            return false
        }
        val durMs = durationOf(ctx, f)
        if (durMs <= 0) {
            Log2.add("[voice] 音频读不出来，改成打字")
            return false
        }
        // 微信要求按住说话至少一秒，太短的合成（比如 AI 只回了「嗯」）会直接弹「说话时间太短」，
        // 与其发一条被拒的空语音，不如退回打字。
        if (durMs < 1_200) {
            Log2.add("[voice] 合成只有 ${durMs}ms，太短会被微信拒，这条改成打字")
            return false
        }

        val png = ScreenChat.capture()
        val pill = png?.let { ScreenChat.inputPill(it) }
        if (pill == null) {
            Log2.add("[voice] 没找到输入栏，改成打字")
            return false
        }
        val cx = pill[0]
        val cy = pill[1]

        // 1. 从文字模式切到语音模式（点左下角那个语音图标，键盘会收起来）
        if (!ensureVoiceMode(cx, cy)) {
            Log2.add("[voice] 没切到语音模式，改成打字")
            return false
        }

        // 2. 长按录音键，同时把声音放出来。按住时长至少 2 秒，否则微信判「说话时间太短」
        val holdMs = maxOf(durMs + 900L, 2_000L)
        // 切到语音模式后输入栏会变高一截，重新定位一次再按住，别按到边上
        val pill2 = rePill()
        val vx = pill2?.get(0) ?: cx
        val vy = pill2?.get(1) ?: cy
        Log2.add("[voice] 音频 ${durMs}ms，按住 ${holdMs}ms @($vx,$vy)")
        val swiper = Thread {
            Shell.run("input swipe $vx $vy $vx $vy $holdMs", holdMs + 8000L)
        }
        swiper.start()
        Thread.sleep(420)
        play(ctx, f, durMs)
        swiper.join(holdMs + 9000)

        // 3. 发完就停在这里，不再去点输入栏「切回文字模式」——
        //    那一下会在屏幕上多出一次「点输入框、键盘弹一下」的无效动作，用户能看见。
        //    下一条要打字时，RunnerService.ensureTextMode() 会认出「按住 说话」再切回键盘。
        cachedMode = true
        Log2.add("[voice] 语音已发（${durMs}ms）")
        return true
    }

    /** 判断当前是不是语音模式：点一下输入栏中间，会弹键盘的是文字模式。 */
    private fun ensureVoiceMode(cx: Int, cy: Int): Boolean {
        if (imeShown()) Shell.run("input keyevent 4", 6_000L)
        Thread.sleep(220)
        if (cachedMode) return true
        val pill = rePill() ?: return false
        val iconX = (pill[2] + 40).coerceAtLeast(24)
        for (attempt in 0 until 2) {
            Shell.run("input tap $iconX $cy", 6_000L)
            Thread.sleep(450)
            // 注意：语音模式下输入栏本身就是「按住 说话」那个键，绝不能再去点中间验证——
            // 那一下等于按了一下录音键就松手，微信会立刻弹「说话时间太短」。
            // 只靠键盘是否收起判断：收起＝已经进了语音模式。
            if (!imeShown()) {
                cachedMode = true
                return true
            }
            // 还是文字模式（键盘还在），先把键盘收起来再点一次图标
            Shell.run("input keyevent 4", 6_000L)
            Thread.sleep(220)
        }
        return false
    }

    private fun rePill(): IntArray? = ScreenChat.capture()?.let { ScreenChat.inputPill(it) }

    private fun imeShown(): Boolean =
        Shell.text("dumpsys input_method | grep -m1 mInputShown", 8_000L).contains("true")

    private fun durationOf(ctx: Context, f: File): Int {
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            val d = mp.duration
            mp.release()
            d
        } catch (e: Throwable) {
            0
        }
    }

    /**
     * 播放合成音。
     *
     * 外置声卡插在 Type-C 口上，插上后系统自动把媒体声音路由到声卡，
     * 再从声卡的耳机孔经对录线回到麦克风口——手机自己一点声音都不出。
     * 所以这里用最普通的 USAGE_MEDIA 播放即可，不要再去抢听筒。
     */
    private fun play(ctx: Context, f: File, durMs: Int) {
        try {
            val done = CountDownLatch(1)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            mp.setVolume(1f, 1f)
            mp.setOnCompletionListener { done.countDown() }
            mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
            mp.start()
            done.await(durMs + 3000L, TimeUnit.MILLISECONDS)
            try { mp.stop(); mp.release() } catch (_: Throwable) {}
            Log2.add("[voice] 走外置声卡播放 ${durMs}ms")
        } catch (e: Throwable) {
            Log2.add("[voice] 播放失败：${e.message}")
        }
    }
}