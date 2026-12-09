package com.example.poolaimassist

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class GeometryRegressionTest {
    private val table=TableGeometry(100f,100f,900f,500f,14f,emptyList())
    private fun close(expected:Float,actual:Float)=assertEquals(expected,actual,.02f)

    @Test fun directBankReflectsAtEqualAngles(){
        val route=BankGeometry.trace(AimLine(500f,200f,1f,-.5f),table)
        assertEquals(2,route.segments.size)
        val a=route.segments[0];val b=route.segments[1]
        close(100f,a.y2);close(a.x2,b.x1);close(a.y2,b.y1)
        close((a.y2-a.y1)/(a.x2-a.x1),-(b.y2-b.y1)/(b.x2-b.x1))
    }
    @Test fun ballTouchingRailStillReflects(){
        val r=BankGeometry.trace(AimLine(400f,100f,0f,-1f),table)
        assertEquals(1,r.segments.size)
        close(100f,r.segments[0].y1);close(500f,r.segments[0].y2)
    }
    @Test fun slightMeasurementOvershootStillReflects(){
        val r=BankGeometry.trace(AimLine(400f,96f,0f,-1f),table)
        assertEquals(1,r.segments.size)
        close(100f,r.segments[0].y1);close(500f,r.segments[0].y2)
    }
    @Test fun grosslyOutsideRejected(){
        assertTrue(BankGeometry.trace(AimLine(500f,60f,0f,-1f),table).segments.isEmpty())
    }
    @Test fun sidePocketTerminatesWithoutReflection(){
        val t=table.copy(pockets=listOf(500f to 78f))
        val r=BankGeometry.trace(AimLine(500f,300f,0f,-1f),t)
        assertTrue(r.pocket);assertEquals(1,r.segments.size)
        assertTrue(r.segments[0].y2>=t.top)
    }
    @Test fun collisionIsAtTwoRadii(){
        close(72f,ContactGeometry.entry(100f,0f,1f,0f,28f)!!)
        close(0f,ContactGeometry.entry(28f,0f,1f,0f,28f)!!)
    }
    @Test fun tangentAndMovingAwayDoNotCollide(){
        assertNull(ContactGeometry.entry(100f,28f,1f,0f,28f))
        assertNull(ContactGeometry.entry(-28f,0f,1f,0f,28f))
    }
    @Test fun shallowContactIsNotSkipped(){
        val entry=ContactGeometry.entry(2f,27.95f,1f,0f,28f)
        assertNotNull(entry)
        close(2f-sqrt(28f*28f-27.95f*27.95f),entry!!)
    }
    @Test fun nearestBallStopsPrimaryAndStartsSecondary(){
        val near=BallDot(400f,300f);val far=BallDot(600f,300f)
        val prediction=CollisionGeometry.trace(AimLine(200f,300f,1f,0f),table,listOf(far,near))
        assertEquals(near,prediction.hit)
        close(372f,prediction.primary.segments.last().x2)
        assertNotNull(prediction.secondary)
        close(400f,prediction.secondary!!.segments.first().x1)
        close(572f,prediction.secondary!!.segments.last().x2)
    }
    @Test fun ballAfterCushionIsDetected(){
        val obstacle=BallDot(650f,200f)
        val prediction=CollisionGeometry.trace(AimLine(250f,200f,1f,-.5f),table,listOf(obstacle))
        assertEquals(obstacle,prediction.hit)
        assertEquals(2,prediction.primary.segments.size)
        close(100f,prediction.primary.segments.first().y2)
    }

    @Test fun centralPocketHasHigherGeometricConfidence(){
        assertTrue(PocketConfidence.central(0f,200f,1f,0))
        assertFalse(PocketConfidence.central(18f,200f,1f,0))
        assertFalse(PocketConfidence.central(0f,200f,1f,1))
        assertFalse(PocketConfidence.central(9f,1000f,1f,0))
    }
    @Test fun sidePocketEdgeIsFlaggedRatherThanPromised(){
        val t=table.copy(pockets=listOf(500f to 78f))
        val r=BankGeometry.trace(AimLine(514f,300f,0f,-1f),t)
        assertTrue(r.pocket)
        assertTrue(r.marginalPocket)
    }

    @Test fun fewOverlayPixelsDoNotInvalidateBall(){
        val old=IntArray(9){0xff101010.toInt()}
        val changed=old.copyOf()
        for(i in 0..3)changed[i]=0xffffff00.toInt()
        assertFalse(SceneStability.changed(old,changed))
        changed[4]=0xffffff00.toInt()
        assertTrue(SceneStability.changed(old,changed))
    }
    @Test fun stableTableBoundsIgnoreSmallVoteJitter(){
        assertTrue(SceneStability.sameTable(table,table.copy(top=101f)))
        assertFalse(SceneStability.sameTable(table,table.copy(top=104f)))
    }

    @Test fun railAtSideWithoutDetectedPocketDoesNotEndRoute(){
        val r=BankGeometry.trace(AimLine(500f,300f,0f,-1f),table)
        assertFalse(r.pocket)
        assertEquals(2,r.segments.size)
    }
    @Test fun nearPocketButWrongExitDoesNotClaimPocket(){
        val t=table.copy(pockets=listOf(500f to 78f))
        val r=BankGeometry.trace(AimLine(450f,110f,1f,0f),t)
        assertFalse(r.pocket)
    }
    @Test fun radialFitRefinesDarkBallWithoutFeltPalette(){
        val w=100;val h=100
        val cx=51.25;val cy=49.5;val radius=14.0
        val p=IntArray(w*h){i->
            val d=hypot(i%w-cx,i/w-cy)
            val alpha=(radius+.5-d).coerceIn(0.0,1.0)
            fun mix(a:Int,b:Int)=(a*(1-alpha)+b*alpha).roundToInt()
            (mix(83,8) shl 16) or (mix(91,8) shl 8) or mix(98,8)
        }
        val fit=RadialCentre.refine(p,w,h,50.0,50.5,radius)
        assertNotNull(fit)
        assertTrue(hypot(fit!!.first-cx,fit.second-cy)<.8)
    }
    @Test fun flatClothHasNoRadialCentre(){
        assertNull(RadialCentre.refine(IntArray(10000){0x334455},100,100,50.0,50.0,14.0))
    }

    @Test fun cushionFitRecoversVisibleEdgesWithoutFeltHue(){
        val w=1000;val h=600
        for(felt in intArrayOf(0x005599,0x606060,0x208030,0xbb9955)){
            val p=IntArray(w*h){i->
                val x=i%w;val y=i/w
                if(x in 100..899&&y in 100..499)felt else 0xe0e0e0
            }
            val prior=TableGeometry(117f,118f,882f,482f,14f,emptyList())
            val fit=CushionVision.refine(p,w,h,prior)
            assertNotNull(fit)
            assertTrue(abs(fit!!.left-114f)<=2f)
            assertTrue(abs(fit.top-114f)<=2f)
            assertTrue(abs(fit.right-885f)<=2f)
            assertTrue(abs(fit.bottom-485f)<=2f)
            assertEquals(6,fit.pockets.size)
        }
    }
    @Test fun cushionFitRejectsUniformScene(){
        val prior=TableGeometry(114f,114f,886f,486f,14f,emptyList())
        assertNull(CushionVision.refine(IntArray(1000*600){0x556677},1000,600,prior))
    }
}
