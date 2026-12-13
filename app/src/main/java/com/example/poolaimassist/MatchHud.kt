package com.example.poolaimassist

import kotlin.math.*

/** Provisional HUD recognition for the supplied landscape layouts.
 * Ambiguous or unobserved skins are reported as unknown. */
internal object MatchHud {
    enum class Layout { EIGHT, NINE, UNKNOWN }
    enum class Turn { OWN, OTHER, UNKNOWN }
    enum class Icon { EMPTY, SOLID, STRIPE, BLACK, UNKNOWN }
    data class Reading(val layout:Layout,val turn:Turn,val group:Int?,val lowest:Int?=null)
    fun icon(dark:Int,white:Int,color:Int,total:Int):Icon{
        if(total<=0)return Icon.UNKNOWN
        if(dark>=total*.75&&color<total*.08)return Icon.EMPTY
        if(color<total*.15&&dark>total*.45&&white>=total*.035)return Icon.BLACK
        if(color>=total*.18&&white>=total*.26)return Icon.STRIPE
        if(color>=total*.35&&white<total*.20)return Icon.SOLID
        return Icon.UNKNOWN
    }
    fun group(icons:List<Icon>):Int?{
        val solids=icons.count{it==Icon.SOLID}
        val stripes=icons.count{it==Icon.STRIPE}
        if(icons.count{it==Icon.EMPTY}>=6&&icons.all{it==Icon.EMPTY||it==Icon.UNKNOWN})return 0
        if(solids>=1&&stripes==0)return 1
        if(stripes>=1&&solids==0)return 2
        if(solids==0&&stripes==0&&icons.count{it==Icon.BLACK}==1&&
            icons.all{it==Icon.BLACK||it==Icon.EMPTY})return 3
        return null
    }
    internal fun timerColor(r:Int,g:Int,b:Int):Boolean =
        (g>150&&g-r>75&&g-b>75) ||
        (r>150&&r-g>35&&g-b>25&&g>65)
    fun read(p:IntArray,w:Int,h:Int):Reading{
        val unknown=Reading(Layout.UNKNOWN,Turn.UNKNOWN,null)
        if(w<400||h<200||p.size!=w*h||abs(w.toDouble()/h-1536.0/691)>.12)return unknown
        fun pixel(x:Double,y:Double):Int{
            val i=(x*w/1536).roundToInt().coerceIn(0,w-1)
            val j=(y*h/691).roundToInt().coerceIn(0,h-1)
            return p[j*w+i]
        }
        fun green(x:Double,y:Double):Boolean{
            val c=pixel(x,y);val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
            return timerColor(r,g,b)
        }
        fun frame(left:Double):Int{
            var n=0
            for(i in 0..13){
                val d=i*5.0
                if((18..25).any{green(left+d,it.toDouble())})n++
                if((89..97).any{green(left+d,it.toDouble())})n++
                if((-3..3).any{green(left+it,26+d)})n++
                if((-3..3).any{green(left+74+it,26+d)})n++
            }
            return n
        }
        val eightOwn=frame(623.0);val eightOther=frame(839.0)
        val nineOwn=frame(188.0);val nineOther=frame(1273.0)
        val eight=max(eightOwn,eightOther);val nine=max(nineOwn,nineOther)
        val layout=when{
            eight>=10&&nine<8->Layout.EIGHT
            nine>=10&&eight<8->Layout.NINE
            else->return unknown
        }
        val a=if(layout==Layout.EIGHT)eightOwn else nineOwn
        val b=if(layout==Layout.EIGHT)eightOther else nineOther
        val turn=when{a>=10&&b<8->Turn.OWN;b>=10&&a<8->Turn.OTHER;else->Turn.UNKNOWN}
        if(layout==Layout.NINE){
            // Nine-ball HUD slots are fixed by number, unlike the table.
            // Empty slots are dark; the visible digit or colored fill is evidence.
            val occupied=(0..8).map{k->
                val cx=603.5+k*41.1
                var bright=0;var total=0
                for(y in -10..10)for(x in -10..10){
                    if(x*x+y*y>100)continue
                    val c=pixel(cx+x,87.0+y)
                    val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                    if(maxOf(r,g,b)>110)bright++
                    total++
                }
                bright>total*.18
            }
            return Reading(layout,turn,null,occupied.indexOfFirst{it}.takeIf{it>=0}?.plus(1))
        }
        // Sample the visible centers of the left player's seven slots.
        // The far left slot may be covered by the floating control panel.
        val icons=(0..6).map{k->
            val cx=303.0+k*45.3
            var dark=0;var white=0;var color=0;var total=0
            for(y in -10..10)for(x in -10..10){
                if(x*x+y*y>100)continue
                val c=pixel(cx+x,87.0+y)
                val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                val hi=maxOf(r,g,b);val lo=minOf(r,g,b)
                total++
                if(hi<65)dark++
                if(lo>145&&hi-lo<55)white++
                if(hi>80&&hi-lo>50)color++
            }
            icon(dark,white,color,total)
        }
        return Reading(layout,turn,group(icons))
    }
}
