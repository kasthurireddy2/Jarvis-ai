package com.kasthuri.jarvis

import com.kasthuri.jarvis.agent.QuickCommand
import com.kasthuri.jarvis.model.Dir
import com.kasthuri.jarvis.model.Move
import com.kasthuri.jarvis.model.MoveCodec
import com.kasthuri.jarvis.model.MoveStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MovesTest {
    @Test fun decodesEachKind() {
        assertEquals(Move.Tap(7), MoveCodec.decode("""{"do":"tap","id":7}"""))
        assertEquals(Move.TapAt(512, 880, sensitive = true), MoveCodec.decode("""{"do":"tap","x":512,"y":880,"sensitive":true}"""))
        assertEquals(Move.Type("hi there", submit = true), MoveCodec.decode("""{"do":"type","text":"hi there","submit":true}"""))
        assertEquals(Move.Scroll(Dir.DOWN), MoveCodec.decode("""{"do":"scroll","dir":"down"}"""))
        assertEquals(Move.Launch("YouTube"), MoveCodec.decode("""{"do":"launch","app":"YouTube"}"""))
        assertEquals(Move.Split("YouTube"), MoveCodec.decode("""{"do":"split","app":"YouTube"}"""))
        assertEquals(Move.Back, MoveCodec.decode("""{"do":"back"}"""))
        assertEquals(Move.Recents, MoveCodec.decode("""{"do":"recents"}"""))
        assertEquals(Move.Finish("ok"), MoveCodec.decode("""{"do":"finish","note":"ok"}"""))
    }

    @Test fun rejectsBadObjects() {
        assertNull(MoveCodec.decode("""{"do":"tap"}"""))
        assertNull(MoveCodec.decode("""{"do":"fly"}"""))
        assertNull(MoveCodec.decode("not json"))
    }

    @Test fun encodeThenDecodeGivesTheSameMove() {
        val moves = listOf(
            Move.Tap(3, sensitive = true), Move.TapAt(10, 20), Move.Type("a\"b", submit = true),
            Move.Scroll(Dir.LEFT), Move.Launch("Maps"), Move.Split("Chrome"), Move.Home, Move.Recents,
            Move.Pause(500), Move.Reply("82%"), Move.Finish("done"),
        )
        for (m in moves) assertEquals(m, MoveCodec.decode(MoveCodec.encode(m)))
    }

    @Test fun streamFindsObjectsAcrossChunksAndNoise() {
        val s = MoveStream()
        assertEquals(emptyList<Move>(), s.push("```json\n{\"do\":\"launch\",\"ap"))
        assertEquals(listOf(Move.Launch("Maps")), s.push("p\":\"Maps\"}\n- "))
        assertEquals(
            listOf(Move.Tap(4), Move.Type("{curly} text")),
            s.push("{\"do\":\"tap\",\"id\":4}{\"do\":\"type\",\"text\":\"{curly} text\"}\n```"),
        )
    }

    @Test fun quickCommands() {
        assertEquals(QuickCommand.STOP, QuickCommand.match("Stop!"))
        assertEquals(QuickCommand.STOP, QuickCommand.match("okay stop stop"))
        assertEquals(QuickCommand.HOME, QuickCommand.match("go home please"))
        assertEquals(QuickCommand.BACK, QuickCommand.match("Go back."))
        assertEquals(QuickCommand.SCROLL_DOWN, QuickCommand.match("scroll down"))
        assertNull(QuickCommand.match("stop the timer"))
    }
}
