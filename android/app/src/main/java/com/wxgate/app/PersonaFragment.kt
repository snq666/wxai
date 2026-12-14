package com.wxgate.app

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

class PersonaFragment : Fragment(R.layout.fragment_persona) {

    private lateinit var p: Prefs
    private lateinit var etName: EditText
    private lateinit var etRelation: EditText
    private lateinit var etIdentity: EditText
    private lateinit var etAddress: EditText
    private lateinit var etTone: EditText
    private lateinit var etStyle: EditText
    private lateinit var etCatch: EditText
    private lateinit var etTaboo: EditText
    private lateinit var etMemory: EditText
    private lateinit var tvMemoryAt: TextView
    private lateinit var tvVerifiedMemory: TextView
    private lateinit var btnMemoryArchive: View
    private lateinit var tvEvolve: TextView
    private lateinit var tvWizard: TextView
    private lateinit var tvEvolveDetails: TextView
    private lateinit var btnWizardOff: View
    private lateinit var chipsLength: ChipGroup
    private lateinit var chipsEmoji: ChipGroup
    private lateinit var cardList: LinearLayout
    private var expandedNumber = 0
    private var activeSummary: TextView? = null
    private var activeDescription = ""
    private val afterWizard = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && view != null) {
            expandedNumber = 0
            refresh()
            view?.post { view?.scrollTo(0, 0) }
        }
    }
    private val memoryChanges = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (view != null && !isHidden && key in listOf("verified_memory", "last_memory_scope", "wizard_relations")) {
            renderMemoryAt()
            tvEvolve.text = WizardPersona.summary(p)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        p = Prefs.of(requireContext())
        Memory.migrate(p)
        cardList = view.findViewById(R.id.persona_card_list)
        expandedNumber = savedInstanceState?.getInt("expanded_card") ?: 0

        etName = view.findViewById(R.id.et_name)
        etRelation = view.findViewById(R.id.et_relation)
        etIdentity = view.findViewById(R.id.et_identity)
        etAddress = view.findViewById(R.id.et_address)
        etTone = view.findViewById(R.id.et_tone)
        etStyle = view.findViewById(R.id.et_style)
        etCatch = view.findViewById(R.id.et_catch)
        etTaboo = view.findViewById(R.id.et_taboo)
        etMemory = view.findViewById(R.id.et_memory)
        tvMemoryAt = view.findViewById(R.id.tv_memory_at)
        tvVerifiedMemory = view.findViewById(R.id.tv_verified_memory)
        btnMemoryArchive = view.findViewById(R.id.btn_memory_archive)
        tvEvolve = view.findViewById(R.id.tv_evolve_state)
        tvWizard = view.findViewById(R.id.tv_persona_wizard_status)
        tvEvolveDetails = view.findViewById(R.id.tv_evolve_sub)
        btnWizardOff = view.findViewById(R.id.btn_persona_wizard_off)

        chipsLength = view.findViewById(R.id.chips_length)
        chipsEmoji = view.findViewById(R.id.chips_emoji)
        val swMemory = view.findViewById<MaterialSwitch>(R.id.sw_memory)
        val btnClear = view.findViewById<TextView>(R.id.btn_memory_clear)
        val btnNow = view.findViewById<TextView>(R.id.btn_memory_now)
        val btnPreview = view.findViewById<View>(R.id.btn_preview)

        view.findViewById<View>(R.id.btn_persona_wizard).setOnClickListener { openWizard() }
        btnWizardOff.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext()).setTitle("切回原手填人格？")
                .setMessage("手填设置将重新用于回复。人格卡和会话记忆都会保留，之后可在卡片详情中重新应用。")
                .setNegativeButton("取消",null)
                .setPositiveButton("切回") { _,_ -> WizardPersona.deactivate(p); refresh() }.show()
        }

        etName.setText(p.name)
        etRelation.setText(p.relation)
        etIdentity.setText(p.identity)
        etAddress.setText(p.address)
        etTone.setText(p.tone)
        etStyle.setText(p.style)
        etCatch.setText(p.catchphrase)
        etTaboo.setText(p.taboo)
        etMemory.setText(p.memory)
        swMemory.isChecked = p.memoryAuto
        renderMemoryAt()

        val swEvolve = view.findViewById<MaterialSwitch>(R.id.sw_evolve)
        swEvolve.isChecked = p.evolveOn
        swEvolve.onChanged { p.evolveOn = it; renderEvolve() }
        renderEvolve()

        etName.onChanged { p.name = it }
        etRelation.onChanged { p.relation = it }
        etIdentity.onChanged { p.identity = it }
        etAddress.onChanged { p.address = it }
        etTone.onChanged { p.tone = it }
        etStyle.onChanged { p.style = it }
        etCatch.onChanged { p.catchphrase = it }
        etTaboo.onChanged { p.taboo = it }
        etMemory.onChanged { val v = it.trim(); if (v != p.memory) p.memory = v }

        // 只剩长度、表情这两个机械参数还用选；性格、关系全部手填
        chipsLength.bindChoice(LENGTH_IDS, p.lengthIndex.coerceIn(0, 2)) { p.lengthIndex = it }
        chipsEmoji.bindChoice(EMOJI_IDS, p.emojiLevel.coerceIn(0, 2)) { p.emojiLevel = it }

        // 记忆
        swMemory.onChanged { on ->
            p.memoryAuto = on
            renderMemoryAt()
        }

        btnClear.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext()).setTitle("清空最近会话的长期记忆？")
                .setMessage("只清空该会话已核对的长期记忆，不会改变手填备忘、其它会话或旧档案。")
                .setNegativeButton("取消",null)
                .setPositiveButton("清空") { _,_ -> Memory.clearCurrent(p); renderMemoryAt() }.show()
        }

        btnNow.setOnClickListener {
            val turn = RunnerService.lastPartnerTurn
            if (turn == null || turn.scope != p.lastMemoryScope) {
                toast("本次启动还没有可以核对的对方来信")
                return@setOnClickListener
            }
            val ok = Memory.record(p,turn.scope,"user",turn.text,force=true)
            renderMemoryAt()
            toast(if (ok) "已更新明确的长期信息" else "这条来信没有尚未记录的长期信息")
        }
        btnMemoryArchive.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext()).setTitle("旧版自动档案（不再使用）")
                .setMessage("旧版没有区分来信和 AI 回复，以下内容只供核对，不会送入模型：\n\n"+p.memoryArchive)
                .setPositiveButton("知道了",null).show()
        }

        btnPreview.setOnClickListener {
            preview()
        }
    }

    private fun openWizard() = afterWizard.launch(Intent(requireContext(),PersonaWizardActivity::class.java))

    /** 拿当前设置试生成一句话，让用户立刻看到效果 */
    private fun preview() {
        val ctx = requireContext()
        val prefs = Prefs.of(ctx)
        val system = WizardPersona.get(prefs)?.let(WizardPersona::prompt) ?: Persona.system(prefs)
        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("人格回复示例")
            .setMessage("正在想…")
            .setPositiveButton("知道了", null)
            .setNeutralButton("再来一句") { _, _ -> preview() }
            .create()
        dlg.show()

        Thread {
            val out = ApiClient.chat(
                baseUrl = prefs.baseUrl,
                apiKey = prefs.apiKey,
                model = prefs.model,
                system = system,
                history = emptyList(),
                userText = "在干嘛呢",
                timeoutMs = 30_000
            )
            ctx.mainExecutor.execute {
                if (!dlg.isShowing) return@execute
                dlg.setMessage(
                    if (out.ok) out.text
                    else "生成失败：" + (out.error ?: "检查一下接口设置")
                )
            }
        }.start()
    }

    private fun renderMemoryAt() {
        val verified = Memory.display(p)
        tvMemoryAt.text = if (p.memoryAuto) "只记对方明确说过的长期事实 · 各会话分开" else "自动记录已关闭（保留已核对的内容）"
        tvVerifiedMemory.text = if (verified.isBlank()) "最近会话暂无已核对的长期记忆" else "最近会话的长期记忆\n"+verified
        val facts = verified.lines().filter { it.isNotBlank() }
        val preview = when {
            facts.isEmpty() -> "最近会话记忆：暂无已核对的记录"
            else -> "最近会话记忆（${facts.size} 条）\n" + facts.takeLast(2).joinToString("\n")
        }
        activeSummary?.text = activeDescription + "\n" + preview
        btnMemoryArchive.visibility = if (p.memoryArchive.isBlank()) View.GONE else View.VISIBLE
    }

    private fun renderEvolve() {
        val card = WizardPersona.get(p)
        tvEvolve.text = WizardPersona.summary(p)
        tvEvolveDetails.text = "只从对方明确来信更新关系。语气跟随当前情境，随时间或平常对话回落，不扣关系分。"
        btnWizardOff.visibility = if (card == null) View.GONE else View.VISIBLE
        tvWizard.text = if (card != null) "已使用上方人格卡回复；原手填设置保留。会话记忆按聊天对象保存。"
            else "当前使用手填设置；也可以通过答题创建人格卡。"
    }

    private fun refresh() {
        val screen = view ?: return
        val cards = WizardPersona.library(p)
        val usingCard = cards.any { it.active }
        for (id in listOf(R.id.manual_identity_label, R.id.manual_identity_block,
            R.id.manual_style_label, R.id.manual_style_block, R.id.manual_boundary_label,
            R.id.manual_boundary_block, R.id.manual_memo_block)) {
            screen.findViewById<View>(id).visibility = if (usingCard) View.GONE else View.VISIBLE
        }
        cardList.removeAllViews()
        activeSummary = null
        for (c in cards) {
            val row = layoutInflater.inflate(R.layout.item_persona_card, cardList, false)
            val title = "人格卡${c.number}" + if (c.active) "·应用中" else ""
            row.findViewById<TextView>(R.id.card_title).text = title
            val summary = row.findViewById<TextView>(R.id.card_summary)
            val desc = c.data.optString("description").replace(Regex("\\s+")," ").trim()
            val excerpt = if (desc.length <= 68) desc else desc.take(68) + "…"
            summary.text = excerpt
            if (c.active) {
                activeDescription = excerpt
                activeSummary = summary
            }
            val toggle = row.findViewById<View>(R.id.card_toggle)
            val expanded = expandedNumber == c.number
            row.findViewById<TextView>(R.id.card_disclosure).text = if (expanded) "收起 ▴" else "详情 ▾"
            toggle.setOnClickListener {
                expandedNumber = if (expanded) 0 else c.number
                refresh()
            }
            val body = row.findViewById<View>(R.id.card_body)
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            if (expanded) {
                row.findViewById<TextView>(R.id.card_details).text = WizardPersona.details(c.data)
                row.findViewById<View>(R.id.card_use).apply {
                    visibility = if (c.active) View.GONE else View.VISIBLE
                    setOnClickListener {
                        WizardPersona.activate(p, c.number)
                        expandedNumber = 0
                        refresh()
                        screen.scrollTo(0, 0)
                        toast("人格卡${c.number}已应用")
                    }
                }
            }
            cardList.addView(row)
        }
        renderEvolve()
        renderMemoryAt()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("expanded_card", expandedNumber)
    }
    override fun onStart() {
        super.onStart()
        p.watchPersonaMemory(memoryChanges,true)
    }
    override fun onStop() {
        p.watchPersonaMemory(memoryChanges,false)
        super.onStop()
    }
    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null && ::tvEvolve.isInitialized) refresh()
    }
    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun toast(s: String) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val LENGTH_IDS = listOf(R.id.chip_len_0, R.id.chip_len_1, R.id.chip_len_2)
        private val EMOJI_IDS = listOf(R.id.chip_emoji_0, R.id.chip_emoji_1, R.id.chip_emoji_2)
    }
}
