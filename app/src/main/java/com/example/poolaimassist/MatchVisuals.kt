package com.example.poolaimassist

import kotlin.math.*

/** Screen observations. The nominal color palette is sampled from the
 * supplied ball textures, not a claim of exact rendered RGB. */
internal object MatchVisuals {
    data class Slider(val x:Float,val top:Float,val bottom:Float){
        fun stroke(power:Int)=listOf(Pair(x,top),Pair(x,top+(bottom-top)*power.coerceIn(1,100)/100f))
    }
    private val palette=listOf(intArrayOf(255,174,1),intArrayOf(43,103,194),
        intArrayOf(244,0,16),intArrayOf(82,31,146),intArrayOf(241,95,0),
        intArrayOf(18,144,38),intArrayOf(101,20,2))
    internal fun number(r:Double,g:Double,b:Double,whiteFraction:Double):Int?{
        val mx=maxOf(r,g,b);if(mx<35)return null
        if(mx-minOf(r,g,b)<35)return null
        val sum=r+g+b
        fun error(c:IntArray):Double{
            val s=c.sum().toDouble()
            val chroma=(r/sum-c[0]/s).pow(2)+(g/sum-c[1]/s).pow(2)+(b/sum-c[2]/s).pow(2)
            val value=if(c[0]==101)max(0.0,(mx-150)/255).pow(2) else
                if(c[0]==244)max(0.0,(115-mx)/255).pow(2) else 0.0
            return chroma+value
        }
        val sorted=palette.indices.sortedBy{error(palette[it])}
        val first=sorted[0]
        if(error(palette[first])>.065||error(palette[sorted[1]])-error(palette[first])<.008)return null
        if(first==0&&whiteFraction>.22)return 9
        if(first==0&&whiteFraction in 0.15..0.22)return null
        return first+1
    }
    /** The visible left power gauge must be present before a stroke is proposed. */
    fun slider(p:IntArray,w:Int,h:Int):Slider?{
        if(w<400||h<200||p.size!=w*h)return null
        val x0=(w*.068).roundToInt();val x1=(w*.103).roundToInt()
        val y0=(h*.29).roundToInt();val y1=(h*.85).roundToInt()
        var bestX=-1;var bestStart=0;var bestEnd=0;var best=0
        for(x in x0..x1){
            var start=-1;var last=-1
            for(y in y0..y1){
                val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                val warm=r>125&&r-g>12&&g-b>15&&g>65
                if(warm){
                    if(start<0||y-last>8)start=y
                    last=y
                    if(last-start>best){best=last-start;bestX=x;bestStart=start;bestEnd=last}
                }
            }
        }
        if(bestX<0||best<h*.32||bestStart>h*.43||bestEnd<h*.76)return null
        return Slider(bestX.toFloat(),(bestStart+3).toFloat(),(bestEnd-3).toFloat())
    }
    /** Relative evidence around each mouth. A change is not sufficient on
     * its own to prove a called pocket; ambiguous cases remain unconfirmed. */
    fun pocketMarks(p:IntArray,w:Int,h:Int,t:TableGeometry):List<Int>{
        if(p.size!=w*h||t.pockets.size!=6)return emptyList()
        return t.pockets.map{(cx,cy)->
            var count=0
            for(k in 0 until 48){
                val a=k*PI/24
                var on=false
                for(r in listOf(1.35,1.55,1.75,1.95,2.15,2.35)){
                    val x=(cx+cos(a)*t.radius*r).roundToInt()
                    val y=(cy+sin(a)*t.radius*r).roundToInt()
                    if(x !in 0 until w||y !in 0 until h)continue
                    val c=p[y*w+x];val red=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                    if(g>165&&g-red>65&&g-b>65)on=true
                }
                if(on)count++
            }
            count
        }
    }
    fun confirmed(before:List<Int>,after:List<Int>,pocket:Int):Boolean{
        if(before.size!=6||after.size!=6||pocket !in 0..5)return false
        val delta=after.indices.map{after[it]-before[it]}
        return delta[pocket]>=9&&after[pocket]>=14&&delta.indices.filter{it!=pocket}.all{delta[it]<5}
    }
}
