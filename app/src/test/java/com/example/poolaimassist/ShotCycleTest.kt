package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.ShotCycle.Decision

class ShotCycleTest {
    @Test fun missingFrameNeverReleasesShotLatch(){
        val c=ShotCycle();c.start(0)
        assertEquals(Decision.WAIT,c.observe(1600,null,false,false))
        assertEquals(Decision.WAIT,c.observe(5000,true,false,true))
        assertEquals(Decision.TIMEOUT,c.observe(12000,true,false,true))
    }
    @Test fun newStableSceneReleasesAfterMinimumDelay(){
        val c=ShotCycle();c.start(0)
        assertEquals(Decision.WAIT,c.observe(500,true,true,true))
        assertEquals(Decision.WAIT,c.observe(1000,true,true,false))
        assertEquals(Decision.READY,c.observe(1400,true,true,true))
    }
    @Test fun opponentTurnCanOutlastTimeout(){
        val c=ShotCycle();c.start(0)
        assertEquals(Decision.WAIT,c.observe(2000,false,false,true))
        assertEquals(Decision.WAIT,c.observe(20000,false,false,true))
        assertEquals(Decision.READY,c.observe(21000,true,false,true))
    }
}
