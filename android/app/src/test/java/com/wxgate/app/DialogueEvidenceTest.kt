package com.wxgate.app

import org.junit.Assert.*
import org.junit.Test

class DialogueEvidenceTest {
    private fun fact(text:String) = DialogueEvidence.durableFacts("user",text)

    @Test fun inventedActivityAndRealTemporaryActivityNeverBecomeMemory() {
        for (s in listOf("在跑步","我在跑步","我今天在跑步","我刚才在跑步","我现在正在跑步","我最近在跑步",
            "这顿饭我特别喜欢","今天我很喜欢这顿饭","我喜欢这顿饭","我叫你帮我","我喜欢跑步吗？","如果我喜欢跑步，你会怎么想",
            "他说，我一直喜欢跑步","他说：我一直喜欢跑步","我喜欢账号密码")) {
            assertEquals(s,emptyList<DialogueEvidence.Fact>(),fact(s))
        }
        assertTrue(DialogueEvidence.durableFacts("assistant","在跑步").isEmpty())
        assertTrue(DialogueEvidence.durableFacts("assistant","我一直喜欢跑步").isEmpty())
        assertTrue(DialogueEvidence.durableFacts("system","我叫青峰").isEmpty())
    }

    @Test fun onlyExplicitDurableFactsPassAndPreferencesCanChange() {
        assertEquals(listOf(DialogueEvidence.Fact("like","跑步")),fact("我一直喜欢跑步，今天已经跑完了"))
        assertEquals(listOf(DialogueEvidence.Fact("habit","每周跑一次步")),fact("我每周跑一次步"))
        assertEquals(listOf(DialogueEvidence.Fact("name","小哈")),fact("你可以叫我小哈"))
        assertEquals(listOf(DialogueEvidence.Fact("boundary","追问我家里的事")),fact("以后别追问我家里的事"))
        val initial=fact("我喜欢跑步") + fact("我喜欢看电影")
        val changed=Memory.merge(initial,fact("我现在不喜欢跑步了"))
        assertTrue(DialogueEvidence.Fact("like","跑步") !in changed)
        assertTrue(DialogueEvidence.Fact("dislike","跑步") in changed)
        assertTrue(DialogueEvidence.Fact("like","看电影") in changed)
        val forgotten=Memory.merge(changed,fact("以后别记我不喜欢跑步"))
        assertFalse(forgotten.any { it.value=="跑步" })
    }

    @Test fun relationshipRequiresAddressedEvidenceRatherThanExternalMood() {
        fun kind(s:String)=DialogueEvidence.relationship(s).map { it.kind }
        assertTrue("friction" !in kind("今天上司让我有点不舒服"))
        assertTrue(kind("嗯").isEmpty())
        assertTrue(kind("我和你意见不同").isEmpty())
        assertTrue(kind("他说，你刚才那句让我不舒服").isEmpty())
        assertEquals(listOf("friction"),kind("你刚才这句让我有点不舒服"))
        assertEquals(listOf("repair"),kind("我接受你的道歉"))
        assertEquals(listOf("confide"),kind("这件事我只敢和你讲"))
        assertEquals(listOf("boundary"),kind("以后别叫我小朋友"))
        assertEquals(listOf("distrust"),kind("我不敢再信你了"))
    }

    @Test fun momentToneChangesAndDecaysWithoutAnyRelationshipEvent() {
        val t=10_000_000L
        val bright=DialogueEvidence.nextMood(DialogueEvidence.Mood(),"好开心，我通过了",t)
        assertEquals("bright",bright.lane)
        val gentle=DialogueEvidence.nextMood(bright,"我很难过，今天不知道怎么办",t+10_000)
        assertEquals("gentle",gentle.lane)
        assertEquals(3,gentle.level)
        val a=DialogueEvidence.nextMood(gentle,"嗯",t+20_000)
        val b=DialogueEvidence.nextMood(a,"知道了",t+25_000)
        assertEquals(2,b.level)
        assertEquals("neutral",DialogueEvidence.decay(b,t+120*60_000L).lane)
        assertEquals("neutral",DialogueEvidence.nextMood(DialogueEvidence.Mood(),"我其实不是很难过",t).lane)
    }
}
