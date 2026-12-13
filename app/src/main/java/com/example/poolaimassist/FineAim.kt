package com.example.poolaimassist

import kotlin.math.*

/** Visual recognition of the optional right-hand precision wheel.
 * Coordinates are in capture space, with scaling performed by the caller. */
internal object FineAim {
    data class Wheel(val x:Float,val top:Float,val bottom:Float){
        fun stroke(delta:Double):List<Pair<Float,Float>>{
            val mid=(top+bottom)/2
            val dy=delta.coerceIn(-(bottom-top)*.35,(bottom-top)*.35).toFloat()
            return listOf(Pair(x,mid),Pair(x,mid+dy))
        }
    }
    fun detect(p:IntArray,w:Int,h:Int):Wheel?{
        if(w<400||h<200||p.size!=w*h)return null
        val top=(h*.31).roundToInt();val bottom=(h*.84).roundToInt()
        val stride=max(1,(w/1536f).roundToInt())
        var best=0.0;var bestX=0
        var columns=0
        for(x in (w*.90).roundToInt()..(w*.93).roundToInt() step stride){
            var neutral=0;var transitions=0;var prev=-1;var n=0
            var minLum=255;var maxLum=0
            for(y in top..bottom){
                val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                val l=(r+g+b)/3
                if(maxOf(r,g,b)-minOf(r,g,b)<25)neutral++
                if(prev>=0&&abs(l-prev)>4)transitions++
                minLum=min(minLum,l);maxLum=max(maxLum,l)
                prev=l;n++
            }
            val t=transitions.toDouble()/n
            if(neutral>=n*.85&&t>=.23&&maxLum-minLum>=55){
                columns++
                if(t>best){best=t;bestX=x}
            }
        }
        if(columns<3||bestX==0)return null
        return Wheel(bestX.toFloat(),top.toFloat(),bottom.toFloat())
    }
    /** Degrees of measured aim rotation per capture pixel. Signed: the
     * direction of a drag may differ between game settings. */
    class Response{
        var gain:Double?=null
            private set
        var misses=0
            private set
        fun observe(before:Double,after:Double,pixels:Double){
            if(abs(pixels)<.5)return
            val change=Math.toDegrees(atan2(sin(Math.toRadians(before-after)),cos(Math.toRadians(before-after))))
            if(abs(change)<.035){misses++;return}
            misses=0
            val measured=change/pixels
            if(abs(measured) in .003..2.0)gain=measured
        }
        fun pixels(error:Double):Double {
            val value=error/(gain?:.12)
            val limit=if(gain==null)22.0 else 75.0
            return value.coerceIn(-limit,limit)
        }
    }
}
