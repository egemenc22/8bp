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

    @Test fun positionEvaluationRewardsClearNextShot(){
        val clear=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0)))
        assertTrue(TrainingEngine.nextPosition(clear)>0)
        assertTrue(TrainingEngine.nextPosition(clear.filter{it.id!=0})<0)
    }
    @Test fun robustnessCountsAreBounded(){
        val balls=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0)))
        val s=TrainingEngine.choose(balls,2000L)!!
        assertTrue(s.testedVariants in 0..4)
        assertTrue(s.verifiedVariants in 0..s.testedVariants)
        assertTrue(TrainingEngine.simulate(balls,s.direction,s.power).pots.containsKey(1))
    }

    @Test fun sweptContactFindsImpactBeforeOverlap(){
        val t=TrainingEngine.contactTime(V(100.0,100.0),V(1200.0,0.0),
            V(130.0,100.0),V(0.0,0.0),TrainingEngine.DT)
        assertNotNull(t)
        assertEquals(2.0/1200.0,t!!,1e-9)
    }
    @Test fun sweptContactRejectsSeparatingAndTangentBalls(){
        assertNull(TrainingEngine.contactTime(V(100.0,100.0),V(-1200.0,0.0),
            V(128.0,100.0),V(0.0,0.0),TrainingEngine.DT))
        assertNull(TrainingEngine.contactTime(V(100.0,100.0),V(1200.0,0.0),
            V(102.0,128.0),V(0.0,0.0),TrainingEngine.DT))
    }
    @Test fun equalMassCollisionConservesMomentumAndLosesEnergy(){
        val a=V(1000.0,250.0);val b=V(0.0,0.0)
        val (x,y)=TrainingEngine.collisionVelocities(a,b,V(1.0,0.0))
        assertEquals(a.x+b.x,x.x+y.x,1e-8)
        assertEquals(a.y+b.y,x.y+y.y,1e-8)
        assertTrue(x.dot(x)+y.dot(y)<a.dot(a)+b.dot(b))
        assertEquals(250.0,x.y,1e-8)
        assertEquals(985.0,y.x,1e-8)
    }
    @Test fun frictionNeverReversesVelocity(){
        assertEquals(V(0.0,0.0),TrainingEngine.slow(V(0.05,0.0),TrainingEngine.DT))
        assertEquals(90.0,TrainingEngine.slow(V(100.0,0.0),.1).x,1e-8)
    }
    @Test fun fastCombinationTransfersToThirdBall(){
        val balls=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,220.0)),
            Ball(2,V(450.0,110.0)))
        val r=TrainingEngine.simulate(balls,V(0.0,-1.0),60)
        assertTrue(r.settled)
        assertEquals(1,r.firstHit)
        assertTrue(r.pots.containsKey(2))
    }

    @Test fun initiallySlidingSphereReachesFiveSeventhsSpeed(){
        val m=TrainingEngine.cloth(V(700.0,0.0),V(0.0,0.0),700.0/(3.5*240.0))
        assertEquals(500.0,m.v.x,1e-8)
        assertEquals(m.v.x,m.roll.x,1e-8)
    }
    @Test fun rollingBallUsesRollingResistance(){
        val m=TrainingEngine.cloth(V(100.0,0.0),V(100.0,0.0),.1)
        assertEquals(90.0,m.v.x,1e-8)
        assertEquals(m.v.x,m.roll.x,1e-8)
    }
    @Test fun slidingFrictionReducesTotalKineticEnergy(){
        val v=V(300.0,100.0);val roll=V(0.0,0.0)
        val m=TrainingEngine.cloth(v,roll,.1)
        fun energy(a:V,b:V)=a.dot(a)+.4*b.dot(b)
        assertTrue(energy(m.v,m.roll)<energy(v,roll))
        assertTrue((m.v-m.roll).len()<(v-roll).len())
    }
    @Test fun rollingMotionStopsWithoutReversal(){
        val m=TrainingEngine.cloth(V(2.0,0.0),V(2.0,0.0),.1)
        assertEquals(V(0.0,0.0),m.v)
        assertEquals(m.v,m.roll)
    }

    @Test fun railImpulseDoesNotCreateEnergy(){
        val v=V(-800.0,300.0);val side=200.0
        val m=TrainingEngine.rail(v,side,0)
        assertTrue(m.v.x>0)
        assertTrue(m.v.dot(m.v)+.4*m.side*m.side<=v.dot(v)+.4*side*side+1e-6)
    }
    @Test fun spinChangesRailExit(){
        val v=V(-400.0,150.0)
        val left=TrainingEngine.rail(v,-300.0,0)
        val right=TrainingEngine.rail(v,300.0,0)
        assertTrue(kotlin.math.abs(left.v.y-right.v.y)>1.0)
    }
    @Test fun centralPocketAcceptedButFastGrazingEdgeRejected(){
        assertTrue(TrainingEngine.pocketAccept(0.0,V(0.0,-1000.0),2,1))
        assertFalse(TrainingEngine.pocketAccept(16.0,V(1100.0,-100.0),2,1))
    }
    @Test fun profileChangesRollingResistance(){
        val profile=TrainingEngine.Profile(rolling=50.0)
        assertEquals(95.0,TrainingEngine.slow(V(100.0,0.0),.1,profile).x,1e-8)
    }
    @Test fun spinPlaybackMatchesValidation(){
        val balls=listOf(Ball(0,V(450.0,330.0)),Ball(1,V(450.0,170.0)))
        val spin=TrainingEngine.Spin(top=-.45)
        val a=TrainingEngine.simulate(balls,V(0.0,-1.0),55,spin=spin)
        val b=TrainingEngine.simulate(balls,V(0.0,-1.0),55,true,spin=spin)
        assertEquals(a.balls,b.balls)
        assertEquals(a.pots,b.pots)
    }
}
