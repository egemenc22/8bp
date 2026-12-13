package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.TrainingEngine.V

class LiveSceneTest {
    @Test fun coordinatesRoundTrip(){
        val table=TableGeometry(300f,160f,1234f,630f,14f,emptyList())
        val m=LiveScene.Mapping(table)
        val point=m.toScreen(m.toModel(450f,320f))
        assertEquals(450.0,point.x,1e-6)
        assertEquals(320.0,point.y,1e-6)
    }
    @Test fun allowedTargetsAreRespected(){
        val balls=listOf(TrainingEngine.Ball(0,V(450.0,330.0)),
            TrainingEngine.Ball(1,V(450.0,170.0)))
        assertNull(TrainingEngine.choose(balls,allowed=emptySet()))
    }

    @Test fun pocketRulesAndSafetyAreExplicit(){
        assertFalse(ShotChecklist.needsCall(ShotChecklist.CallRule.NONE,8,1))
        assertTrue(ShotChecklist.needsCall(ShotChecklist.CallRule.BLACK,8,1))
        assertFalse(ShotChecklist.needsCall(ShotChecklist.CallRule.BLACK,1,1))
        assertTrue(ShotChecklist.needsCall(ShotChecklist.CallRule.ALL,1,5))
        assertFalse(ShotChecklist.needsCall(ShotChecklist.CallRule.ALL,1,-1))
    }
    @Test fun aimDifferenceWrapsAcrossHalfTurn(){
        val a=Math.toRadians(179.0);val b=Math.toRadians(-179.0)
        val error=ShotChecklist.difference(V(kotlin.math.cos(a),kotlin.math.sin(a)),V(kotlin.math.cos(b),kotlin.math.sin(b)))
        assertEquals(2.0,error,1e-8)
    }
}
