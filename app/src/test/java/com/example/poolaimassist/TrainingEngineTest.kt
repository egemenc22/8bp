package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.TrainingEngine.V
import com.example.poolaimassist.TrainingEngine.Ball

class TrainingEngineTest {
    @Test fun straightShotIsSelectedAndPlayed(){
        val balls=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0)))
        val shot=TrainingEngine.choose(balls)
        assertNotNull(shot)
        val s=shot!!
        assertTrue(s.power in 1..100)
        val result=TrainingEngine.simulate(balls,s.direction,s.power)
        assertEquals(1,result.firstHit)
        assertTrue(result.pots.containsKey(1))
        assertFalse(result.pots.containsKey(0))
    }
    @Test fun missingCueHasNoPlan(){
        assertNull(TrainingEngine.choose(listOf(Ball(1,V(450.0,170.0)))))
    }
    @Test fun directWhitePocketIsScratch(){
        val r=TrainingEngine.simulate(listOf(Ball(0,V(450.0,180.0))),V(0.0,-1.0),80)
        assertTrue(r.pots.containsKey(0))
    }
    @Test fun animationAndValidationProduceSameOutcome(){
        val balls=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0)))
        val a=TrainingEngine.simulate(balls,V(0.0,-1.0),45)
        val b=TrainingEngine.simulate(balls,V(0.0,-1.0),45,true)
        assertEquals(a.balls,b.balls)
        assertEquals(a.pots,b.pots)
        assertTrue(b.frames.isNotEmpty())
    }

    @Test fun zeroBudgetDoesNotStartSearch(){
        assertNull(TrainingEngine.choose(listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0))),0L))
    }
    @Test fun expiredSimulationIsNotAcceptedAsSettled(){
        val r=TrainingEngine.simulate(listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0))),
            V(0.0,-1.0),50,deadlineNanos=0L)
        assertFalse(r.settled)
        assertTrue(r.pots.isEmpty())
    }
}
