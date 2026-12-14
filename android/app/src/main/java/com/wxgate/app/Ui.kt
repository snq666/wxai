package com.wxgate.app

import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 控件与 Prefs 的直连：改一下就写盘，没有「保存」按钮，也不会出现改了忘了存。
 * 载入时 setText 会再触发一次写回，值不变，无害。
 */

fun EditText.onChanged(block: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            block(s?.toString() ?: "")
        }
    })
}

fun MaterialSwitch.onChanged(block: (Boolean) -> Unit) {
    setOnCheckedChangeListener { _, checked -> block(checked) }
}

/** 单选 Chip：按索引映射，回调只在用户切换时给。 */
fun ChipGroup.bindChoice(chips: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    check(chips.getOrElse(selected) { chips.first() })
    setOnCheckedStateChangeListener { _, checked ->
        val id = checked.firstOrNull() ?: return@setOnCheckedStateChangeListener
        val i = chips.indexOf(id)
        if (i >= 0) onPick(i)
    }
}