package com.wxgate.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 浮在手机「使用配对码配对设备」窗口上面的输入框。
 *
 * 为什么非得浮层：那个配对窗口一离开就作废，所以只能让输入框盖在它上面 ——
 * 用户眼睛盯着手机上的码，手指在同一个屏幕的浮层里敲，全程不切走。
 * Shizuku 也是这么干的。
 *
 * 只占屏幕上方一条，其余地方照常能点（配对窗口还得在上面操作）。
 */
object PairOverlay {

    private var root: LinearLayout? = null

    fun canShow(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    fun show(ctx: Context, onCode: (String) -> Unit) {
        val app = ctx.applicationContext
        if (!canShow(app)) {
            Toast.makeText(app, "先允许「显示在其他应用上层」", Toast.LENGTH_LONG).show()
            return
        }
        dismiss(app)

        val d = app.resources.displayMetrics.density
        val card = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = 20f * d
                setColor(Color.WHITE)
                setStroke((3 * d).toInt(), Color.parseColor("#4D5258"))
            }
        }

        // 深色标题条：白底设置页上也不会看成“什么都没有”
        val head = TextView(app).apply {
            text = "配对码填这里"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding((18 * d).toInt(), (10 * d).toInt(), (18 * d).toInt(), (10 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(20f * d, 20f * d, 20f * d, 20f * d, 0f, 0f, 0f, 0f)
                setColor(Color.parseColor("#4D5258"))
            }
        }
        card.addView(head)

        val body = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }

        val input = EditText(app).apply {
            hint = "6 位数字"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 24f
            setTextColor(Color.parseColor("#111111"))
            setHintTextColor(Color.parseColor("#999999"))
            maxLines = 1
            setBackgroundColor(Color.parseColor("#F2F2F2"))
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }
        body.addView(input, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val row = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        row.addView(Button(app).apply {
            text = "关闭"
            setOnClickListener { dismiss(app) }
        })
        row.addView(Button(app).apply {
            text = "配对"
            setOnClickListener {
                val code = input.text.toString().filter { it.isDigit() }.take(6)
                if (code.length != 6) {
                    Toast.makeText(app, "要 6 位数字", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dismiss(app)
                Handler(Looper.getMainLooper()).post { onCode(code) }
            }
        })
        body.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (6 * d).toInt() })

        card.addView(body)

        val wm = app.getSystemService(WindowManager::class.java) ?: return
        val params = WindowManager.LayoutParams(
            (app.resources.displayMetrics.widthPixels - (24 * d).toInt()).coerceAtLeast((240 * d).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (56 * d).toInt()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        }
        runCatching {
            wm.addView(card, params)
            root = card
            input.requestFocus()
            Log2.add("[pair] 配对码小框已显示")
        }.onFailure {
            Log2.add("[pair] 小框显示失败：${it.message}")
            Toast.makeText(app, "小框没能显示：${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun dismiss(ctx: Context) {
        val v = root ?: return
        root = null
        runCatching {
            ctx.applicationContext.getSystemService(WindowManager::class.java)?.removeView(v)
        }
    }
}