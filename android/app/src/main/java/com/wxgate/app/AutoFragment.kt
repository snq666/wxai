package com.wxgate.app

import android.os.Bundle
import android.view.View
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.google.android.material.chip.ChipGroup

class AutoFragment : Fragment(R.layout.fragment_auto) {

    private val gaps = listOf(2, 5, 8, 15, 30)
    private val beats = listOf(0, 30, 60, 120, 300)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val p = Prefs.of(requireContext())

        val etWhite = view.findViewById<EditText>(R.id.et_whitelist)
        val chipsGap = view.findViewById<ChipGroup>(R.id.chips_interval)
        val chipsBeat = view.findViewById<ChipGroup>(R.id.chips_beat)
        val chipsVoice = view.findViewById<ChipGroup>(R.id.chips_voice)
        val etPc = view.findViewById<EditText>(R.id.et_pc_url)

        etWhite.setText(p.whitelist)
        etWhite.onChanged { p.whitelist = it }

        chipsGap.bindChoice(
            listOf(R.id.chip_gap_0, R.id.chip_gap_1, R.id.chip_gap_2, R.id.chip_gap_3, R.id.chip_gap_4),
            gaps.indexOf(p.minIntervalSec).let { if (it >= 0) it else 2 }
        ) { p.minIntervalSec = gaps[it] }

        chipsBeat.bindChoice(
            listOf(R.id.chip_beat_0, R.id.chip_beat_1, R.id.chip_beat_2, R.id.chip_beat_3, R.id.chip_beat_4),
            beats.indexOf(p.heartbeatSec).let { if (it >= 0) it else 2 }
        ) {
            p.heartbeatSec = beats[it]
            WxAccessibilityService.instance?.scheduleBeat()
        }

        chipsVoice.bindChoice(
            listOf(R.id.chip_voice_0, R.id.chip_voice_1),
            if (p.voiceReply) 1 else 0
        ) { p.voiceReply = it == 1 }

        etPc.setText(p.pcUrl)
        etPc.onChanged { p.pcUrl = it.trim() }

        val swVoiceRead = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.sw_voice_read)
        swVoiceRead.isChecked = p.voiceRead
        swVoiceRead.setOnCheckedChangeListener { _, on -> p.voiceRead = on }
    }
}