package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.MatchHud.Icon

class MatchHudTest {
    @Test fun classifiesRepresentativeIconSamples(){
        assertEquals(Icon.EMPTY,MatchHud.icon(90,0,0,100))
        assertEquals(Icon.SOLID,MatchHud.icon(5,10,70,100))
        assertEquals(Icon.STRIPE,MatchHud.icon(5,40,40,100))
        assertEquals(Icon.BLACK,MatchHud.icon(65,10,0,100))
    }
    @Test fun conflictingOrEmptyGroupIsUnknown(){
        assertNull(MatchHud.group(listOf(Icon.EMPTY,Icon.EMPTY)))
        assertNull(MatchHud.group(listOf(Icon.SOLID,Icon.STRIPE)))
        assertEquals(1,MatchHud.group(listOf(Icon.EMPTY,Icon.SOLID))!!)
        assertEquals(2,MatchHud.group(listOf(Icon.EMPTY,Icon.STRIPE))!!)
        assertEquals(3,MatchHud.group(listOf(Icon.EMPTY,Icon.BLACK))!!)
    }
    @Test fun blankScreenIsNotARecognizedHud(){
        val r=MatchHud.read(IntArray(1536*691),1536,691)
        assertEquals(MatchHud.Layout.UNKNOWN,r.layout)
        assertEquals(MatchHud.Turn.UNKNOWN,r.turn)
        assertNull(r.group)
    }
}
