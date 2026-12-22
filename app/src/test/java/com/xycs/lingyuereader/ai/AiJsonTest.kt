package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.StoryDigests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 从 AI 回答里取 JSON 只有一套：前后的话、``` 包裹、话里带的花括号都容忍，各处读法一样。 */
class AiJsonTest {
    /** 回答前后带着花括号的话。 */
    private fun chatty(json: String) = "按 {格式} 整理如下：\n```json\n$json\n```\n（{ref} 是编号}）"

    @Test
    fun bracesInTheChatterDoNotHideTheJson() {
        assertEquals("林月", AiCharacters.parse(chatty("""{"characters":[{"name":"林月","role":"伙计"}]}""")).single().name)
        assertEquals(setOf("竹门"), AiStudy.parseGlosses(chatty("""{"items":[{"word":"竹门","reading":"","gloss":"竹子做的门"}]}"""), setOf("竹门")).keys)
        assertEquals("林月", WritePrompts.parseProposals(chatty("""{"entries":[{"name":"林月","text":"伙计。"}]}"""), emptyList()).single().name)
        assertEquals("渡口", Handoffs.parse(chatty("""{"scene":"渡口"}""")).scene)
        assertEquals("林月等船。", StoryDigests.parse(chatty("""{"story":["林月等船。"]}"""), wantStory = true, wantVolume = false).first)
        assertTrue(EditLearning.parseAi(chatty("""{"rules":[]}"""), emptyList()).isEmpty())
        assertEquals(1, AiJson.find(chatty("""{"a":1}"""))!!.getInt("a"))
    }

    /** 写到一半断了的不能把里面的一小截当成结果：人物表会被整张清空。 */
    @Test
    fun aCutOffObjectIsNotReplacedByAPieceOfIt() {
        val cut = """{"characters":[{"name":"林月","aliases":[]},{"name":"沈"""
        assertTrue(runCatching { AiCharacters.parse(cut) }.isFailure)
        assertEquals(null, AiJson.find(cut))
    }
}
