package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test

class PocketPrintTest {
    private val t=TableGeometry(315f,178f,1221f,616f,14f,listOf(287f to 150f,768f to 138f))
    @Test fun diagonalIntoCorner(){
        val r=BankGeometry.trace(AimLine(412f,244f,-1f,-.57f),t,3)
        assertTrue(r.pocket)
        assertEquals(1,r.segments.size)
        assertTrue(r.segments.first().x2<315f)
    }
    @Test fun missJaw(){
        assertFalse(BankGeometry.trace(AimLine(412f,244f,-1f,-.24f),t,0).pocket)
    }
    @Test fun middle(){
        assertTrue(BankGeometry.trace(AimLine(768f,340f,0f,-1f),t).pocket)
    }
    @Test fun inkAndRealBall(){
        val p=IntArray(1536*691){0x398db9}
        fun checkColor(c:Int):Boolean{
            for(i in -14..14)for(j in -14..14)if(i*i+j*j<=196)p[(395+j)*1536+660+i]=c
            return ClothPrint.matches(p,1536,691,t,660.0,395.0)
        }
        assertTrue(checkColor(0x266181))
        for(i in -12..12)for(j in 0..3)p[(395+i/2+j)*1536+660+i]=0xed55ff
        assertTrue(ClothPrint.matches(p,1536,691,t,660.0,395.0))
        assertFalse(checkColor(0x101015))
        assertFalse(checkColor(0xf0f0f0))
        assertFalse(checkColor(0xab1616))
    }
}
