package com.example.poolaimassist

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class ChainCollisionTest {
    private val table=TableGeometry(0f,0f,1000f,500f,14f,emptyList())

    @Test fun threeBallChainExtendsPastThirdBall() {
        val prediction=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,
            listOf(BallDot(200f,100f),BallDot(300f,100f),BallDot(400f,100f)))
        assertEquals(172f,prediction.primary.segments.last().x2,.01f)
        assertEquals(272f,prediction.secondary!!.segments.last().x2,.01f)
        assertTrue(prediction.continuations.any { it.segments.any { seg -> abs(seg.x1-300f)<.01f && abs(seg.x2-372f)<.01f } })
        assertTrue(prediction.continuations.any { it.segments.any { seg -> abs(seg.x1-400f)<.01f && seg.x2>900f } })
    }

    @Test fun touchingBallsHaveImmediateContact() {
        val prediction=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,
            listOf(BallDot(128f,100f),BallDot(156f,100f)))
        assertEquals(100f,prediction.primary.segments.last().x2,.01f)
        assertEquals(128f,prediction.secondary!!.segments.last().x2,.01f)
        assertTrue(prediction.continuations.any { it.segments.any { seg -> abs(seg.x1-156f)<.01f } })
    }

    @Test fun diagonalNormalAndTangentAreOrthogonal() {
        val hit=BallDot(200f,120f)
        val prediction=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,listOf(hit))
        val end=prediction.primary.segments.last()
        assertEquals(28f,hypot(hit.x-end.x2,hit.y-end.y2),.02f)
        val normal=prediction.secondary!!.segments.first()
        val tangent=prediction.continuations.first().segments.first()
        val nx=normal.x2-normal.x1;val ny=normal.y2-normal.y1
        val tx=tangent.x2-tangent.x1;val ty=tangent.y2-tangent.y1
        assertEquals(0f,(nx*tx+ny*ty)/(hypot(nx,ny)*hypot(tx,ty)),.001f)
    }

    @Test fun ballOnRailReflectsIntoNearbyBall() {
        val prediction=CollisionGeometry.trace(AimLine(0f,100f,-1f,0f),table,listOf(BallDot(60f,100f)))
        assertEquals(32f,prediction.primary.segments.last().x2,.01f)
        assertEquals(BallDot(60f,100f),prediction.hit)
    }
}
