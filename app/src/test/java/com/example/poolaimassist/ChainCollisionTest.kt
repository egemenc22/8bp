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

    @Test fun shortRangeCannotReachDistantBall(){
        val p=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,listOf(BallDot(250f,100f)),75f)
        assertNull(p.hit)
        assertEquals(175f,p.primary.segments.last().x2,.01f)
    }
    @Test fun grazingTransferDiesBeforeNextBall(){
        val p=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,listOf(BallDot(200f,127f),BallDot(226f,224f)),250f)
        assertEquals(1,p.chain.size)
        val leg=p.chain.first().segments.first()
        assertTrue(hypot(leg.x2-leg.x1,leg.y2-leg.y1)<15f)
    }
    @Test fun closeClusterIsNotCappedAtThree(){
        val p=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,(1..5).map{BallDot(100f+29f*it,100f)},60f)
        assertEquals(5,p.chain.size)
    }
    @Test fun railReducesRemainingRange(){
        val p=CollisionGeometry.trace(AimLine(950f,100f,1f,0f),table,emptyList(),150f)
        assertEquals(927f,p.primary.segments.last().x2,.01f)
    }
    @Test fun cuePreviewCannotSpawnBranches(){
        val p=CollisionGeometry.trace(AimLine(100f,100f,1f,0f),table,listOf(BallDot(150f,100f)),200f,false)
        assertNotNull(p.hit)
        assertTrue(p.chain.isEmpty())
    }
    @Test fun firstCutAlsoSplitsRange(){
        val a=AimPaths(AimLine(200f,200f,1f,1f),null,200f,200f,100f,200f,1f,0f)
        val r=CollisionGeometry.ranges(a,table,emptyList())
        assertEquals(640f,r.second,.01f)
        assertEquals(601.6f,r.first,.01f)
    }

    @Test fun previewCanReflectThreeTimesAndEndsAtAnEvent(){
        val p=CollisionGeometry.trace(AimLine(150f,250f,.08f,1f),table,emptyList(),3650f,preview=true)
        assertTrue(p.primary.segments.size>=4)
        for(seg in p.primary.segments)assertTrue(abs(seg.y2)<.01f || abs(seg.y2-500f)<.01f)
    }
    @Test fun thinPreviewReachesRailWithoutArbitraryMidTableStop(){
        val p=CollisionGeometry.trace(AimLine(100f,250f,1f,0f),table,emptyList(),8f,preview=true)
        assertEquals(1,p.primary.segments.size)
        assertEquals(1000f,p.primary.segments.single().x2,.01f)
    }
    @Test fun secondaryPreviewCompletesItsLastLeg(){
        val p=CollisionGeometry.trace(AimLine(100f,250f,1f,0f),table,listOf(BallDot(200f,250f)),150f,preview=true)
        assertEquals(1000f,p.chain.single().segments.last().x2,.01f)
    }
    @Test fun previewStopsAtPocket(){
        val t=table.copy(pockets=listOf(500f to 0f))
        val p=CollisionGeometry.trace(AimLine(500f,250f,0f,-1f),t,emptyList(),3650f,preview=true)
        assertTrue(p.primary.pocket)
        assertEquals(1,p.primary.segments.size)
    }

    @Test fun fullPowerIsFixedAndScalesWithTable(){
        assertEquals(100,CollisionGeometry.PREVIEW_POWER_PERCENT)
        val full=CollisionGeometry.previewRange(table)
        assertEquals(5500f,full,.01f)
        assertEquals(full*.5f,CollisionGeometry.previewRange(table.scaled(.5f,.5f)),.01f)
        val a=AimPaths(AimLine(200f,200f,1f,0f),null,200f,200f,100f,200f,1f,0f)
        val ranges=CollisionGeometry.ranges(a,table,emptyList(),true)
        assertEquals((full-100f)*.94f,ranges.first,.01f)
        assertEquals(0f,ranges.second,.01f)
    }
}
