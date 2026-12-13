package com.example.poolaimassist
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class ForbiddenGuideTest{
    @Test fun redRingAndShortIncomingGuide(){
        val w=1536;val h=691
        val p=IntArray(w*h){0xff348db4.toInt()}
        val t=TableGeometry(315f,180f,1220f,615f,14f,emptyList())
        val wx=351;val wy=483;val gx=473;val gy=458
        fun put(x:Int,y:Int,c:Int){p[y*w+x]=c}
        for(x in 350..473){
            val y=(wy+(gy-wy)*(x-wx)/122.0).roundToInt()
            for(k in -3..3)put(x,y+k,0xff161616.toInt())
            for(k in -1..1)put(x,y+k,0xffededed.toInt())
        }
        for(y in wy-13..wy+13)for(x in wx-13..wx+13)
            if(hypot((x-wx).toDouble(),(y-wy).toDouble())<=13)put(x,y,0xffeee8ca.toInt())
        for(y in gy-15..gy+15)for(x in gx-15..gx+15){
            val d=hypot((x-gx).toDouble(),(y-gy).toDouble())
            if(d in 11.0..15.0||d<11&&abs(x-gx+y-gy)<2)put(x,y,0xffe52a20.toInt())
        }
        val a=ForbiddenGuide.find(p,w,h,t)
        assertNotNull(a)
        assertEquals(wx.toFloat(),a!!.whiteX,2f)
        assertEquals(wy.toFloat(),a.whiteY,2f)
        assertTrue(a.aimX>.95f)
        assertTrue(a.aimY<-.10f)
    }
    @Test fun noMarkerNoGuess(){
        val p=IntArray(800*400){0xff348db4.toInt()}
        assertNull(ForbiddenGuide.find(p,800,400,TableGeometry(160f,90f,640f,340f,7f,emptyList())))
    }
}
