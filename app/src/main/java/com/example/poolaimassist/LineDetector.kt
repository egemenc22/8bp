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
        fun blue(c: Int): Boolean {
            val rr = c shr 16 and 255; val g = c shr 8 and 255; val bb = c and 255
            return bb > rr + 35 && g > rr + 20 && bb >= g - 8
        }
        fun felt(x: Double, y: Double): Double {
            val cx = x.roundToInt(); val cy = y.roundToInt(); val d = max(2, (5*s).roundToInt())
            if (cx-d < l || cx+d >= r || cy-d < t || cy+d >= b) return -1.0
            var n = 0; var yes = 0
            for (yy in cy-d..cy+d) for (xx in cx-d..cx+d) { n++; if (blue(p[yy*w+xx])) yes++ }
            return yes.toDouble()/n
        }
        var blueCount=0; var samples=0
        for (y in t until b step 12) for (x in l until r step 12) { samples++; if (blue(p[y*w+x])) blueCount++ }
        if (blueCount < samples*.55) return null
        val mask = ByteArray(p.size)
        for (y in t until b) for (x in l until r) {
            val c=p[y*w+x]; val rr=c shr 16 and 255; val g=c shr 8 and 255; val bb=c and 255
            if (rr>120 && g>135 && bb>140 && maxOf(rr,g,bb)-minOf(rr,g,bb)<55) mask[y*w+x]=1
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
