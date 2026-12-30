package com.example.poolaimassist

import kotlin.math.*
import org.junit.Test
import org.junit.Assert.*

class RecordedBankTest {
    private val table=TableGeometry(394f,222f,1526f,769f,17.5f,emptyList())
    @Test fun greenAfterTopBank(){
        val green=BallDot(555f,642f)
        val p=CollisionGeometry.cuePreview(AimLine(1110.7f,222f,-1f,-.75816f),
            table,listOf(green),5000f,true)
        assertEquals(green,p.hit)
        val s=p.primary.segments.first()
        val angle=Math.toDegrees(atan2((s.y2-s.y1).toDouble(),(s.x1-s.x2).toDouble()))
        assertEquals(35.35,angle,.05)
        val out=p.chain.first().segments.first()
        assertEquals(green.x,out.x1,.01f)
        assertEquals(green.y,out.y1,.01f)
        assertEquals(17.8,Math.toDegrees(atan2((out.x1-out.x2).toDouble(),(out.y2-out.y1).toDouble())),2.0)
    }
    @Test fun mirrorSideBank(){
        val ray=BankGeometry.trace(AimLine(394f,300f,-.75816f,1f),table,1,true)
        val s=ray.segments.first()
        assertEquals(.7093f,(s.x2-s.x1)/(s.y2-s.y1),.001f)
    }
    @Test fun blackBallDoesNotHitItsOwnOutline(){
        val t=TableGeometry(315f,178f,1221f,616f,14f,emptyList())
        val p=CollisionGeometry.trace(AimLine(322f,395f,-.05f,-1f),t,listOf(BallDot(315f,371f)),2000f,preview=true)
        assertNull(p.hit)
        assertTrue(p.chain.isEmpty())
    }
    @Test fun cornerIsNotAnObject(){
        val t=table.copy(pockets=listOf(358f to 186f))
        val p=CollisionGeometry.trace(AimLine(500f,328f,-1f,-1f),t,listOf(BallDot(373f,201f)),2000f,preview=true)
        assertTrue(p.primary.pocket)
        assertNull(p.hit)
    }
}
