package com.example.poolaimassist
import org.junit.Assert.*
import org.junit.Test

class TimerColorRegressionTest {
    @Test fun orangeAndGreenTimersRecognized(){
        assertTrue(MatchHud.timerColor(230,130,45))
        assertTrue(MatchHud.timerColor(45,220,45))
        assertFalse(MatchHud.timerColor(170,170,170))
        assertFalse(MatchHud.timerColor(25,30,40))
    }
    @Test fun orangeOwnFrameRecognized(){
        val w=1536;val h=691;val p=IntArray(w*h)
        for(x in 620..700)for(y in 18..25)p[y*w+x]=0xffe6822d.toInt()
        val result=MatchHud.read(p,w,h)
        assertEquals(MatchHud.Layout.EIGHT,result.layout)
        assertEquals(MatchHud.Turn.OWN,result.turn)
    }
}
