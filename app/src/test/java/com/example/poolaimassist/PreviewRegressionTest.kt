package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test

class PreviewRegressionTest {
    private val t=TableGeometry(0f,0f,1000f,400f,14f,listOf(500f to -40f,-28f to -28f))
    @Test fun bankIntoSide(){
        val r=BankGeometry.trace(AimLine(176f,200f,.5f,1f),t,6)
        assertTrue(r.pocket)
        assertEquals(2,r.segments.size)
        assertEquals(476f,r.segments.last().x2,.01f)
    }
    @Test fun bankIntoCorner(){
        val r=BankGeometry.trace(AimLine(892f,200f,-1.45f,1f),t,6)
        assertTrue(r.pocket)
        assertEquals(2,r.segments.size)
    }
    @Test fun outsideMouthStillReflects(){
        val r=BankGeometry.trace(AimLine(150f,200f,.5f,1f),t,2)
        assertFalse(r.pocket)
        assertEquals(3,r.segments.size)
    }
    @Test fun closeTransfersContinue(){
        val r=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),t,
            (1..6).map{BallDot(100f+32f*it,100f)},5f,preview=true)
        assertEquals(6,r.chain.size)
    }
    @Test fun weakTransferDoesNotBridgeLongGap(){
        val r=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),t,
            listOf(BallDot(132f,100f),BallDot(300f,100f)),5f,preview=true)
        assertTrue(r.chain.isEmpty())
    }
    @Test fun cueCannotSpawnSecondChain(){
        val ball=BallDot(300f,100f)
        val cue=CollisionGeometry.cuePreview(AimLine(100f,100f,1f,0f),t,listOf(ball),500f,false)
        assertEquals(ball,cue.hit)
        assertTrue(cue.chain.isEmpty())
    }
}
