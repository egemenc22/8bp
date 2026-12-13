package com.example.poolaimassist

import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.TrainingEngine.V
import com.example.poolaimassist.TrainingEngine.Ball

/** Reproducible offline stress test; no claim about another game's hit rate. */
class TrainingBenchmarkTest {
    @Test fun thousandShotsRemainFiniteAndInsideTable(){
        val rng=Random(20261213)
        val started=System.nanoTime()
        var settled=0;var potted=0
        repeat(1000){
            val balls=listOf(Ball(0,V(450.0,225.0)),Ball(1,V(210.0,110.0)))
            val angle=rng.nextDouble(-PI,PI)
            val power=rng.nextInt(15,101)
            val result=TrainingEngine.simulate(balls,V(cos(angle),sin(angle)),power)
            if(result.settled)settled++
            potted+=result.pots.size
            assertEquals(balls.size,result.balls.size+result.pots.size)
            for(b in result.balls){
                assertTrue(b.p.x.isFinite()&&b.p.y.isFinite())
                assertTrue(b.p.x in 13.999..886.001)
                assertTrue(b.p.y in 13.999..436.001)
            }
        }
        println("offline benchmark: shots=1000 settled=$settled potted=$potted ms="+(System.nanoTime()-started)/1_000_000)
        assertTrue(settled>=990)
    }
}
