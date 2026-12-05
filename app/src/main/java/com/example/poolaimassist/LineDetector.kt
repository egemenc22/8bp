package com.example.poolaimassist

import kotlin.math.*

internal data class AimLine(val x: Float, val y: Float, val dx: Float, val dy: Float)

/** Looks for the short, pale, thin object-ball guide, not the long cue guide. */
internal object LineDetector {
    fun find(p: IntArray, w: Int, h: Int): AimLine? {
        if (w < 400 || w < h || p.size != w * h) return null
        val s = w / 1536.0
        val l = (w * .195).toInt(); val r = (w * .805).toInt()
        val t = (h * .24).toInt(); val b = (h * .91).toInt()
        // Learn the cloth from the table interior, independently of its hue.
        val histogram = IntArray(4096)
        fun key(c: Int): Int = ((c shr 20 and 15) shl 8) or ((c shr 12 and 15) shl 4) or (c shr 4 and 15)
        for (y in t until b step 9) for (x in l until r step 9) histogram[key(p[y*w+x])]++
        val mode = histogram.indices.maxByOrNull { histogram[it] } ?: return null
        val fr = (mode shr 8 and 15)*16+8
        val fg = (mode shr 4 and 15)*16+8
        val fb = (mode and 15)*16+8
        val fl = (fr+fg+fb)/3
        fun matchesCloth(c: Int): Boolean {
            val rr=c shr 16 and 255; val gg=c shr 8 and 255; val bb=c and 255
            val ll=(rr+gg+bb)/3
            return abs((rr-gg)-(fr-fg)) <= 38 &&
                abs((gg-bb)-(fg-fb)) <= 38 &&
                abs(ll-fl) <= 62
        }
        fun felt(x: Double, y: Double): Double {
            val cx = x.roundToInt(); val cy = y.roundToInt(); val d = max(2, (5*s).roundToInt())
            if (cx-d < l || cx+d >= r || cy-d < t || cy+d >= b) return -1.0
            var n = 0; var yes = 0
            for (yy in cy-d..cy+d) for (xx in cx-d..cx+d) { n++; if (matchesCloth(p[yy*w+xx])) yes++ }
            return yes.toDouble()/n
        }
        var clothCount=0; var samples=0
        for (y in t until b step 12) for (x in l until r step 12) { samples++; if (matchesCloth(p[y*w+x])) clothCount++ }
        if (clothCount < samples*.55) return null
        val mask = ByteArray(p.size)
        for (y in t until b) for (x in l until r) {
            val c=p[y*w+x]; val rr=c shr 16 and 255; val g=c shr 8 and 255; val bb=c and 255
            val light=(rr+g+bb)/3
            val chroma=maxOf(rr,g,bb)-minOf(rr,g,bb)
            // The game's guideline is near neutral; separate it from the learned cloth.
            if (light>125 && chroma<55 && (!matchesCloth(c) || light>fl+30)) mask[y*w+x]=1
        }
        val q=IntArray(p.size)
        var best: AimLine?=null; var bestScore=0.0
        for (y in t until b) for (x in l until r) {
            val start=y*w+x; if(mask[start].toInt()!=1) continue
            var n=1; var head=0; q[0]=start; mask[start]=0
            var sx=0.0;var sy=0.0;var xx=0.0;var yy=0.0;var xy=0.0
            while(head<n) {
                val i=q[head++]; val cx=i%w;val cy=i/w
                sx+=cx;sy+=cy;xx+=cx.toDouble()*cx;yy+=cy.toDouble()*cy;xy+=cx.toDouble()*cy
                for (ny in max(t,cy-1)..min(b-1,cy+1)) for(nx in max(l,cx-1)..min(r-1,cx+1)) {
                    val j=ny*w+nx;if(mask[j].toInt()==1){mask[j]=0;q[n++]=j}
                }
            }
            if(n<max(8.0,18*s*s)||n>450*s*s)continue
            val mx=sx/n;val my=sy/n;val a=xx/n-mx*mx;val d=yy/n-my*my;val c=xy/n-mx*my
            val disc=hypot(a-d,2*c);val big=(a+d+disc)/2;val small=max(0.01,(a+d-disc)/2)
            if(big/small<12 || sqrt(small)*3.46>8*s)continue
            val angle=atan2(2*c,a-d)/2;val ux=cos(angle);val uy=sin(angle)
            var lo=Double.POSITIVE_INFINITY;var hi=Double.NEGATIVE_INFINITY
            for(k in 0 until n){val i=q[k];val v=(i%w-mx)*ux+(i/w-my)*uy;lo=min(lo,v);hi=max(hi,v)}
            val len=hi-lo;if(len<18*s||len>70*s)continue
            for(sign in intArrayOf(-1,1)){
                val end=if(sign==1)hi else lo; val root=if(sign==1)lo else hi
                val dx=ux*sign;val dy=uy*sign
                val ex=mx+ux*end;val ey=my+uy*end;val rx=mx+ux*root;val ry=my+uy*root
                val after=felt(ex+dx*11*s,ey+dy*11*s)
                val before=felt(rx-dx*11*s,ry-dy*11*s)
                if(after<.82||before<0||before>.25)continue
                val side=6*s
                val f1=felt(mx-dy*side,my+dx*side);val f2=felt(mx+dy*side,my-dx*side)
                if(f1<.35||f2<.35)continue
                val score=after-before + min(1.0,big/small/100.0)*.15
                if(score>bestScore){bestScore=score;best=AimLine(ex.toFloat(),ey.toFloat(),dx.toFloat(),dy.toFloat())}
            }
        }
        return best
    }
}

/** A ball-centre ray reflected off a rectangular cushion, with pocket gaps. */
internal object BankGeometry {
    data class Segment(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
    fun trace(line: AimLine, w: Int, h: Int): List<Segment> {
        if (w <= 0 || h <= 0) return emptyList()
        val s=w/1536f
        val radius=14f*s
        val left=w*.196f+radius; val right=w*.804f-radius
        val top=h*.237f+radius; val bottom=h*.912f-radius
        if (left>=right || top>=bottom) return emptyList()
        val norm=hypot(line.dx,line.dy)
        if(norm<.001f) return emptyList()
        var dx=line.dx/norm; var dy=line.dy/norm
        var x=line.x.coerceIn(left,right); var y=line.y.coerceIn(top,bottom)
        val result=mutableListOf<Segment>()
        // At most one cushion rebound, ending at the next cushion or pocket.
        repeat(2) { step ->
            val tx=when { dx>.0001f -> (right-x)/dx; dx<-.0001f -> (left-x)/dx; else -> Float.POSITIVE_INFINITY }
            val ty=when { dy>.0001f -> (bottom-y)/dy; dy<-.0001f -> (top-y)/dy; else -> Float.POSITIVE_INFINITY }
            val dist=min(tx,ty)
            if(!dist.isFinite() || dist<0f) return result
            val ex=x+dx*dist; val ey=y+dy*dist
            val startGap=if(step==0) min(dist,3f*s) else 0f
            if(dist>startGap) result.add(Segment(x+dx*startGap,y+dy*startGap,ex,ey))
            val hitX=abs(tx-dist)<.05f
            val hitY=abs(ty-dist)<.05f
            val pocketGap=24f*s
            // Six pocket openings: don't reflect a ray directed into an opening.
            val corner=(min(abs(ex-left),abs(ex-right))<pocketGap &&
                min(abs(ey-top),abs(ey-bottom))<pocketGap)
            val sidePocket=hitY && abs(ex-(left+right)/2f)<pocketGap
            if(corner || sidePocket) return result
            if(hitX) dx=-dx
            if(hitY) dy=-dy
            x=ex; y=ey
        }
        return result
    }
}
