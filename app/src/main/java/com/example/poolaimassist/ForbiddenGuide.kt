package com.example.poolaimassist

import kotlin.math.*

/** A forbidden contact marker has a red ring/slash instead of a white ring.
 * Measure the incoming guide independently of the target's eligibility. */
internal object ForbiddenGuide {
    private data class Blob(val x:Double,val y:Double,val width:Int,val height:Int,val area:Int)
    fun find(p:IntArray,w:Int,h:Int,t:TableGeometry):AimPaths?{
        if(w<400||h<200||p.size!=w*h||t.radius<5)return null
        val r=t.radius.toDouble()
        val left=(t.left-r*.6).roundToInt().coerceIn(0,w-1)
        val right=(t.right+r*.6).roundToInt().coerceIn(left,w-1)
        val top=(t.top-r*.6).roundToInt().coerceIn(0,h-1)
        val bottom=(t.bottom+r*.6).roundToInt().coerceIn(top,h-1)
        val ww=right-left+1;val hh=bottom-top+1
        fun white(c:Int):Boolean{
            val a=c shr 16 and 255;val b=c shr 8 and 255;val d=c and 255
            return a>155&&b>145&&d>105&&a-d<100&&abs(a-b)<55
        }
        fun red(c:Int):Boolean{
            val a=c shr 16 and 255;val b=c shr 8 and 255;val d=c and 255
            return a>150&&a-b>85&&a-d>75
        }
        fun blobs(pred:(Int)->Boolean):List<Blob>{
            val mask=ByteArray(ww*hh)
            for(y in 0 until hh)for(x in 0 until ww)
                if(pred(p[(top+y)*w+left+x]))mask[y*ww+x]=1
            val queue=IntArray(mask.size)
            val out=ArrayList<Blob>()
            for(i in mask.indices){
                if(mask[i].toInt()!=1)continue
                var n=1;var at=0
                queue[0]=i;mask[i]=0
                var minX=ww;var maxX=0;var minY=hh;var maxY=0
                while(at<n){
                    val j=queue[at++];val x=j%ww;val y=j/ww
                    minX=min(minX,x);maxX=max(maxX,x);minY=min(minY,y);maxY=max(maxY,y)
                    for(dy in -1..1)for(dx in -1..1){
                        val xx=x+dx;val yy=y+dy
                        if(xx !in 0 until ww||yy !in 0 until hh)continue
                        val k=yy*ww+xx
                        if(mask[k].toInt()==1){mask[k]=0;queue[n++]=k}
                    }
                }
                val bw=maxX-minX+1;val bh=maxY-minY+1
                if(bw in (r*1.35).toInt()..(r*2.65).toInt()&&bh in (r*1.35).toInt()..(r*2.65).toInt())
                    out.add(Blob(left+(minX+maxX)/2.0,top+(minY+maxY)/2.0,bw,bh,n))
            }
            return out
        }
        val markers=blobs(::red).filter{
            val fraction=it.area.toDouble()/(it.width*it.height)
            fraction in .16.. .55&&abs(it.width-it.height)<r*.35
        }
        if(markers.isEmpty())return null
        val whites=blobs(::white).filter{
            it.area>=r*r*1.65&&abs(it.width-it.height)<r*.45
        }.toMutableList()
        // White ball and the rendered white guide can be one connected
        // component. Detect the circular solid core independently of that line.
        fun isWhite(x:Double,y:Double):Boolean{
            val xx=x.roundToInt();val yy=y.roundToInt()
            return xx in 0 until w&&yy in 0 until h&&white(p[yy*w+xx])
        }
        fun diskScore(x:Double,y:Double):Double{
            if(!isWhite(x,y))return 0.0
            var core=0;var edge=0;var outer=0
            for(i in 0 until 24){
                val a=i*PI/12;val ux=cos(a);val uy=sin(a)
                if(isWhite(x+ux*r*.65,y+uy*r*.65))core++
                if(isWhite(x+ux*r*.88,y+uy*r*.88))edge++
                if(isWhite(x+ux*r*1.13,y+uy*r*1.13))outer++
            }
            if(core<22||edge<16||outer>8)return 0.0
            return core+edge-outer*.8
        }
        val stride=max(2,(r*.23).roundToInt())
        for(y in top..bottom step stride)for(x in left..right step stride){
            if(diskScore(x.toDouble(),y.toDouble())<=0)continue
            var bx=x;var by=y;var best=0.0
            for(yy in y-stride..y+stride)for(xx in x-stride..x+stride){
                val q=diskScore(xx.toDouble(),yy.toDouble())
                if(q>best){best=q;bx=xx;by=yy}
            }
            if(best<=0||whites.any{hypot(it.x-bx,it.y-by)<r})continue
            var sx=0.0;var sy=0.0;var count=0
            val rr=r.roundToInt()
            for(yy in by-rr..by+rr)for(xx in bx-rr..bx+rr){
                if(hypot((xx-bx).toDouble(),(yy-by).toDouble())<=r&&isWhite(xx.toDouble(),yy.toDouble())){
                    sx+=xx;sy+=yy;count++
                }
            }
            if(count>r*r*1.65)whites.add(Blob(sx/count,sy/count,2*rr,2*rr,count))
        }
        fun lum(x:Double,y:Double):Int{
            val xx=x.roundToInt();val yy=y.roundToInt()
            if(xx !in 0 until w||yy !in 0 until h)return 0
            val c=p[yy*w+xx]
            return ((c shr 16 and 255)+(c shr 8 and 255)+(c and 255))/3
        }
        var best=0.0;var result:AimPaths?=null
        for(a in whites)for(b in markers){
            val distance=hypot(b.x-a.x,b.y-a.y)
            if(distance<r*3.0)continue
            val ux=(b.x-a.x)/distance;val uy=(b.y-a.y)/distance
            // Fit actual guide pixels, not the slash itself.
            val samples=ArrayList<Pair<Double,Double>>()
            var total=0
            var d=r*1.25
            while(d<distance-r*1.35){
                total++
                var maxContrast=0;var bestOff=0.0
                for(k in -5..5){
                    val off=k*r/14
                    val x=a.x+ux*d-uy*off;val y=a.y+uy*d+ux*off
                    val v=lum(x,y)
                    val l=min(lum(x-uy*r*.22,y+ux*r*.22),lum(x-uy*r*.30,y+ux*r*.30))
                    val rr=min(lum(x+uy*r*.22,y-ux*r*.22),lum(x+uy*r*.30,y-ux*r*.30))
                    val contrast=v-max(l,rr)
                    if(v>150&&contrast>maxContrast){maxContrast=contrast;bestOff=off}
                }
                if(maxContrast>35)samples.add(d to bestOff)
                d+=max(1.0,r*.25)
            }
            if(total<5||samples.size<5||samples.size<total*.65)continue
            val meanD=samples.map{it.first}.average()
            val meanO=samples.map{it.second}.average()
            val variance=samples.sumOf{(it.first-meanD).pow(2)}
            if(variance<1.0)continue
            val slope=samples.sumOf{(it.first-meanD)*(it.second-meanO)}/variance
            if(abs(slope)>.08)continue
            val angle=atan2(uy,ux)+atan(slope)
            val score=samples.size.toDouble()/total+min(samples.size,30)*.02
            if(score>best){
                best=score
                // No target or outgoing path is invented for an illegal aim.
                result=AimPaths(null,null,b.x.toFloat(),b.y.toFloat(),a.x.toFloat(),a.y.toFloat(),cos(angle).toFloat(),sin(angle).toFloat())
            }
        }
        return result
    }
}
