package com.example.poolaimassist
import org.junit.Assert.*
import org.junit.Test

class FineAimTest{
    @Test fun visibleRibbedWheelNotBlankScreen(){
        val w=1536;val h=691;val p=IntArray(w*h)
        assertNull(FineAim.detect(p,w,h))
        for(y in 214..580)for(x in 1395..1415){
            val v=if(y%6<3)85 else 180
            p[y*w+x]=0xff000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        val wheel=FineAim.detect(p,w,h)!!
        assertTrue(wheel.x in 1395f..1415f)
        assertEquals(10f,wheel.stroke(10.0).last().second-wheel.stroke(10.0).first().second,.01f)
    }
    @Test fun signedGainFromObservedMovement(){
        val r=FineAim.Response()
        r.observe(3.0,2.0,10.0)
        assertEquals(.1,r.gain!!,1e-8)
        assertEquals(10.0,r.pixels(1.0),1e-8)
        r.observe(2.0,3.0,10.0)
        assertEquals(-.1,r.gain!!,1e-8)
        assertEquals(-10.0,r.pixels(1.0),1e-8)
    }
    @Test fun noMovementDoesNotInventGain(){
        val r=FineAim.Response()
        repeat(3){r.observe(2.0,2.0,15.0)}
        assertNull(r.gain)
        assertEquals(3,r.misses)
    }
}
