package com.example.poolaimassist
import org.junit.Assert.*
import org.junit.Test

class MatchVisualsTest {
    @Test fun referenceColorsRecognized(){
        assertEquals(3,MatchVisuals.number(244.0,0.0,16.0,.05))
        assertEquals(6,MatchVisuals.number(18.0,144.0,38.0,.05))
        assertEquals(9,MatchVisuals.number(255.0,174.0,1.0,.35))
        assertEquals(1,MatchVisuals.number(255.0,174.0,1.0,.05))
    }
    @Test fun unchangingOrAmbiguousPocketNotConfirmed(){
        val before=listOf(0,0,0,0,0,0)
        assertFalse(MatchVisuals.confirmed(before,before,2))
        assertFalse(MatchVisuals.confirmed(before,listOf(0,0,20,0,15,0),2))
        assertTrue(MatchVisuals.confirmed(before,listOf(0,0,20,0,0,0),2))
    }
    @Test fun gaugeMustBeVisible(){
        val w=1536;val h=691;val p=IntArray(w*h)
        assertNull(MatchVisuals.slider(p,w,h))
        for(y in 240..560)for(x in 126..132)p[y*w+x]=0xffd39650.toInt()
        val gauge=MatchVisuals.slider(p,w,h)!!
        assertTrue(gauge.bottom>gauge.top)
        assertEquals(gauge.top+(gauge.bottom-gauge.top)*.5f,gauge.stroke(50).last().second,1e-5f)
    }
}
