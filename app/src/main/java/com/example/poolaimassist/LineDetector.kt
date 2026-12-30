package com.example.poolaimassist

import kotlin.math.*

internal data class AimLine(val x: Float, val y: Float, val dx: Float, val dy: Float, val centerX: Float = x, val centerY: Float = y)
internal data class AimPaths(val target: AimLine?, val cue: AimLine?, val ghostX:Float=Float.NaN,val ghostY:Float=Float.NaN,val whiteX:Float=Float.NaN,val whiteY:Float=Float.NaN,val aimX:Float=Float.NaN,val aimY:Float=Float.NaN)

/** Locate the contact ring, then follow the short, dark-bordered guide away from it. */
internal object LineDetector {
    fun find(p: IntArray, w: Int, h: Int, table: TableGeometry, balls:List<BallDot> = emptyList()): AimPaths? {
        if (w < 400 || w < h || p.size != w*h) return null
        val s=w/1536.0
        val l=(table.left-table.radius).toInt().coerceIn(0,w-1); val r=(table.right+table.radius).toInt().coerceIn(l+1,w)
        val t=(table.top-table.radius).toInt().coerceIn(0,h-1); val b=(table.bottom+table.radius).toInt().coerceIn(t+1,h)
        val hist=IntArray(4096)
        for(y in t until b step 9) for(x in l until r step 9) {
            val c=p[y*w+x]
            hist[((c shr 20 and 15) shl 8) or ((c shr 12 and 15) shl 4) or (c shr 4 and 15)]++
        }
        val mode=hist.indices.maxByOrNull { hist[it] } ?: return null
        val fr=(mode shr 8 and 15)*16+8; val fg=(mode shr 4 and 15)*16+8; val fb=(mode and 15)*16+8
        val fl=(fr+fg+fb)/3
        val darkCloth=fl<95 && maxOf(fr,fg,fb)-minOf(fr,fg,fb)<24
        val mask=ByteArray(p.size)
        val cloth=ByteArray(p.size)
        val light=ByteArray(p.size)
        var count=0; var matches=0
        for(y in t until b) for(x in l until r) {
            val i=y*w+x; val c=p[i]
            val rr=c shr 16 and 255; val gg=c shr 8 and 255; val bb=c and 255
            val ll=(rr+gg+bb)/3
            light[i]=ll.toByte()
            val same=abs((rr-gg)-(fr-fg))<=38 && abs((gg-bb)-(fg-fb))<=38 && abs(ll-fl)<=62
            if(same) {cloth[i]=1; matches++}
            if(ll>125 && maxOf(rr,gg,bb)-minOf(rr,gg,bb)<42 && (!same || ll>fl+30)) {mask[i]=1;count++}
        }
        if(count<20 || count>(r-l)*(b-t)*.15) return null
        fun index(x:Double,y:Double):Int {
            val xx=x.roundToInt();val yy=y.roundToInt()
            return if(xx in l until r && yy in t until b) yy*w+xx else -1
        }
        fun at(a:ByteArray,x:Double,y:Double):Int {val i=index(x,y);return if(i<0) 0 else a[i].toInt() and 255}
        val offsets=mutableSetOf<Pair<Int,Int>>()
        for(k in 0 until 32) {
            val a=k*2*PI/32
            for(rad in 13..15) offsets.add(Pair((cos(a)*rad*s).roundToInt(),(sin(a)*rad*s).roundToInt()))
        }
        val votes=IntArray(p.size)
        var bestVotes=0;var gx=0;var gy=0
        for(y in t until b) for(x in l until r) if(mask[y*w+x].toInt()==1) {
            for(o in offsets) {
                val xx=x-o.first; val yy=y-o.second
                if(xx !in l until r || yy !in t until b) continue
                val v=++votes[yy*w+xx]
                if(v>bestVotes){bestVotes=v;gx=xx;gy=yy}
            }
        }
        if(bestVotes<offsets.size*.30) return null
        // A true contact ring has a hollow interior; solid white balls and
        // numbered stripes should not win the circle vote.
        var ringScore=Double.NEGATIVE_INFINITY
        val minVotes=max(8,(offsets.size*.30).toInt())
        val peakRadius=max(2,(3*s).roundToInt())
        for(yy in t until b) for(xx in l until r) {
            val v=votes[yy*w+xx]
            val nearRail=xx<table.left+table.radius||xx>table.right-table.radius||
                yy<table.top+table.radius||yy>table.bottom-table.radius
            if(v<minVotes||(!nearRail&&v<offsets.size*.38))continue
            var peak=true
            for(j in max(t,yy-peakRadius)..min(b-1,yy+peakRadius)) {
                for(i in max(l,xx-peakRadius)..min(r-1,xx+peakRadius)) {
                    if(votes[j*w+i]>v){peak=false;break}
                }
                if(!peak)break
            }
            if(!peak)continue
            var filled=0;var inner=0
            for(j in -8..8 step 2)for(i in -8..8 step 2)if(i*i+j*j<=64) {
                inner++;if(at(mask,xx+i*s,yy+j*s)>0)filled++
            }
            if(filled>inner*.65)continue
            // A highlighted object ball may carry a white ring too. A hollow
            // contact ring is preferred over a circle with a solid coloured core.
            val solid=CircleVision.valid(p,w,h,xx.toDouble(),yy.toDouble(),s)
            var ring=0;var visible=0
            for(k in 0 until 32) {
                val a=k*2*PI/32
                var on=false;var sampled=false
                for(rad in 12..16) {
                    val i=index(xx+cos(a)*rad*s,yy+sin(a)*rad*s)
                    if(i>=0){sampled=true;if(mask[i].toInt()!=0)on=true}
                }
                if(on)ring++
                if(sampled)visible++
            }
            if(visible<18||ring<visible*(if(nearRail) .38 else .45))continue
            val score=v.toDouble()/offsets.size+ring/32.0-filled.toDouble()/inner-(if(solid) .55 else 0.0)
            if(score>ringScore){ringScore=score;gx=xx;gy=yy}
        }
        if(!ringScore.isFinite())return null
        fun contrast(x:Double,y:Double,dx:Double,dy:Double):Boolean {
            if(at(mask,x,y)==0) return false
            val m=at(light,x,y)
            val a=min(at(light,x-dy*3*s,y+dx*3*s),at(light,x-dy*4*s,y+dx*4*s))
            val b0=min(at(light,x+dy*3*s,y-dx*3*s),at(light,x+dy*4*s,y-dx*4*s))
            return m-max(a,b0)>35
        }
        // Identify the actual white ball, then validate its connecting guide.
        // A close shot can have a shorter incoming guide than the target guide.
        val stride=w+1
        val integral=IntArray(stride*(h+1))
        for(y in t until b){
            var row=0
            for(x in l until r){
                val c=p[y*w+x]
                val rr=c shr 16 and 255;val gg=c shr 8 and 255;val bb=c and 255
                if(rr>155 && gg>145 && bb>105 && rr-bb<100 && abs(rr-gg)<55)row++
                val i=(y+1)*stride+x+1
                integral[i]=integral[i-stride]+row
            }
        }
        val cr=max(4,(8*s).roundToInt())
        val step=max(2,(3*s).roundToInt())
        fun whiteness(x:Int,y:Int):Double {
            val x0=x-cr;val x1=x+cr+1;val y0=y-cr;val y1=y+cr+1
            if(x0<l||x1>r||y0<t||y1>b)return 0.0
            return (integral[y1*stride+x1]-integral[y0*stride+x1]-
                integral[y1*stride+x0]+integral[y0*stride+x0]).toDouble()/((2*cr+1)*(2*cr+1))
        }
        fun nearContrast(x:Double,y:Double,ux:Double,uy:Double):Boolean {
            for(q in -1..1)if(contrast(x-uy*q*s,y+ux*q*s,ux,uy))return true
            return false
        }
        var incomingAngle=0.0;var incomingScore=0.0;var incomingHits=0
        var whiteX=0.0;var whiteY=0.0
        for(y in t+cr until b-cr step step)for(x in l+cr until r-cr step step){
            val white=whiteness(x,y)
            if(white<.56)continue
            val dist=hypot((x-gx).toDouble(),(y-gy).toDouble())
            if(dist<27*s)continue
            val ux=(x-gx)/dist;val uy=(y-gy)/dist
            var d=17*s;var hits=0;var total=0
            while(d<dist-10*s){
                if(nearContrast(gx+ux*d,gy+uy*d,ux,uy))hits++
                total++;d+=4*s
            }
            if(total<1||hits.toDouble()/total<.5)continue
            val score=2.0*hits/total+white+min(total,12)*.025
            if(score>incomingScore){
                incomingScore=score;incomingAngle=atan2(uy,ux);incomingHits=hits;whiteX=x.toDouble();whiteY=y.toDouble()
            }
        }
        if(incomingHits<1 || incomingScore<1.8){
            // Near contact: the white ball and ghost overlap, so there is
            // physically no long exposed guide to measure. Verify the shaft
            // on the opposite side of the white ball using local paired edges.
            var bestClose=0.0
            for(y in max(t+cr,gy-(31*s).roundToInt())..min(b-cr-1,gy+(31*s).roundToInt()))
                for(x in max(l+cr,gx-(31*s).roundToInt())..min(r-cr-1,gx+(31*s).roundToInt())){
                    val d=hypot((x-gx).toDouble(),(y-gy).toDouble())
                    if(d<5*s||d>=31*s)continue
                    val white=whiteness(x,y)
                    if(white<.54)continue
                    val ux=(x-gx)/d;val uy=(y-gy)/d
                    var shaft=0;var seen=0
                    for(j in 0..19){
                        val rr=(22+j*3)*s
                        val xx=x+ux*rr;val yy=y+uy*rr
                        fun pixel(a:Double,b0:Double):Int?{
                            val ix=a.roundToInt();val iy=b0.roundToInt()
                            return if(ix in 0 until w&&iy in 0 until h)p[iy*w+ix] else null
                        }
                        fun delta(a:Int,b0:Int):Int=(abs((a shr 16 and 255)-(b0 shr 16 and 255))+
                            abs((a shr 8 and 255)-(b0 shr 8 and 255))+abs((a and 255)-(b0 and 255)))/3
                        val c=pixel(xx,yy)?:break
                        val a=pixel(xx-uy*7*s,yy+ux*7*s)?:break
                        val b0=pixel(xx+uy*7*s,yy-ux*7*s)?:break
                        seen++
                        if(min(delta(c,a),delta(c,b0))>18)shaft++
                    }
                    if(seen<5||shaft<5||shaft.toDouble()/seen<.35)continue
                    val score=white*2+shaft.toDouble()/seen+shaft*.025
                    if(score>bestClose){bestClose=score;whiteX=x.toDouble();whiteY=y.toDouble();incomingAngle=atan2(uy,ux)}
                }
            if(bestClose==0.0)return null
        }
        // Snap to a verified white-ball centre for longer baselines;
        // a pixel-sized centroid error otherwise grows on diagonal contacts.
        val whiteCentre=balls.filter{hypot(it.x-whiteX,it.y-whiteY)<7*s &&
            whiteness(it.x.roundToInt(),it.y.roundToInt())>.72}
            .minByOrNull{hypot(it.x-whiteX,it.y-whiteY)}
        if(whiteCentre!=null&&hypot(whiteCentre.x-gx,whiteCentre.y-gy)>35*s){
            whiteX=whiteCentre.x.toDouble();whiteY=whiteCentre.y.toDouble()
            incomingAngle=atan2(whiteY-gy,whiteX-gx)
        }
        val inX=-cos(incomingAngle);val inY=-sin(incomingAngle)
        val railLeft=table.left.toDouble();val railRight=table.right.toDouble()
        val railTop=table.top.toDouble();val railBottom=table.bottom.toDouble()
        fun nearPocket(x:Double,y:Double)=table.pockets.any{hypot(x-it.first,y-it.second)<42*s}
        val atRail=(abs(gx-railLeft)<8*s && inX<0)||(abs(railRight-gx)<8*s && inX>0)||
            (abs(gy-railTop)<8*s && inY<0)||(abs(railBottom-gy)<8*s && inY>0)
        // Anchor to the actual object ball whenever its centre is verified.
        // The contact ring belongs to the moving cue ball, not the object ball.
        val diameter=2.0*table.radius
        // A cached ball is only a candidate; require solid ball interior in
        // the current frame, not a hollow aiming ring or a guide crossing.
        fun solidBall(x:Double,y:Double):Boolean {
            if(ClothPrint.matches(p,w,h,table,x,y))return false
            var filled=0;var total=0
            for(j in -8..8 step 2)for(i in -8..8 step 2)if(i*i+j*j<=64){
                val idx=index(x+i*s,y+j*s)
                if(idx>=0){total++;if(cloth[idx].toInt()==0)filled++}
            }
            // A local geometric check takes precedence over the global cloth
            // colour model. In particular black balls may have the same hue.
            return CircleVision.valid(p,w,h,x,y,s) ||
                (total>=20 && filled>=total*.44) ||
                DarkBallGeometry.score(p,w,h,x,y,s)>0
        }
        val objectBall=balls.filter{ball ->
            val vx=ball.x-gx;val vy=ball.y-gy
            val dist=hypot(vx.toDouble(),vy.toDouble())
            abs(dist-diameter)<5*s && vx*inX+vy*inY>=-s && solidBall(ball.x.toDouble(),ball.y.toDouble()) &&
                hypot(ball.x-whiteX,ball.y-whiteY)>diameter*.7
        }.minByOrNull{abs(hypot((it.x-gx).toDouble(),(it.y-gy).toDouble())-diameter)}


        // If the ball scan missed an object, locate the circular boundary
        // around the ring. Use a fixed diameter, reject weak edge evidence.
        fun circleEvidence(x:Double,y:Double):Double {
            var sum=0.0;var good=0;var valid=0
            for(k in 0 until 24){
                val a=k*PI/12;val ux=cos(a);val uy=sin(a)
                val i=index(x+ux*10*s,y+uy*10*s)
                val j=index(x+ux*17*s,y+uy*17*s)
                if(i<0||j<0)continue
                val c=p[i];val q=p[j]
                val dr=abs((c shr 16 and 255)-(q shr 16 and 255))
                val dg=abs((c shr 8 and 255)-(q shr 8 and 255))
                val db=abs((c and 255)-(q and 255))
                val d=(dr+dg+db)/3.0
                sum+=min(d,100.0);valid++
                if(d>22)good++
            }
            return if(valid>=16&&good>=valid*.55)sum/valid else 0.0
        }
        var objX=objectBall?.x?.toDouble()?:0.0
        var objY=objectBall?.y?.toDouble()?:0.0
        if(objectBall==null){
            var best=0.0
            for(k in 0 until 180){
                val a=k*PI/90;val ux=cos(a);val uy=sin(a)
                if(ux*inX+uy*inY<-.02)continue
                val x=gx+ux*diameter;val y=gy+uy*diameter
                if((x<railLeft-3*s||x>railRight+3*s||y<railTop-3*s||y>railBottom+3*s)&&!nearPocket(x,y))continue
                if(!solidBall(x,y))continue
                val q=max(circleEvidence(x,y),DarkBallGeometry.score(p,w,h,x,y,s))
                if(q>best){best=q;objX=x;objY=y}
            }
            if(best<27){
                if(atRail){
                    // Start at the measured contact point. BankGeometry clamps
                    // a small overshoot and reflects even at zero travel.
                    return AimPaths(null,AimLine(gx.toFloat(),gy.toFloat(),inX.toFloat(),inY.toFloat()),
                        gx.toFloat(),gy.toFloat(),whiteX.toFloat(),whiteY.toFloat(),inX.toFloat(),inY.toFloat())
                }
                return null
            }
        }
        // Refine the cached centre in the current frame without letting a
        // highlight or a number move it far away from the contact circle.
        var refinedX=objX;var refinedY=objY
        fun centreQuality(x:Double,y:Double):Double{
            val contactError=abs(hypot(x-gx,y-gy)-diameter)/s
            if(contactError>5.0)return -1.0
            return max(circleEvidence(x,y),DarkBallGeometry.score(p,w,h,x,y,s))-
                2.0*contactError-1.2*hypot(x-objX,y-objY)/s
        }
        var quality=centreQuality(objX,objY)
        for(j in -4..4)for(i in -4..4){
            val x=objX+i*.5*s;val y=objY+j*.5*s
            val q=centreQuality(x,y)
            if(q>quality){quality=q;refinedX=x;refinedY=y}
        }
        val radial=RadialCentre.refine(p,w,h,refinedX,refinedY,table.radius.toDouble())
        if(radial!=null&&abs(hypot(radial.first-gx,radial.second-gy)-diameter)<=4*s){
            refinedX=radial.first;refinedY=radial.second
        }
        objX=refinedX;objY=refinedY
        val normal=atan2(objY-gy,objX-gx)
        // Look for the visible, dark-bordered white branch FROM the object
        // centre. The contact normal is a prior, not the measured guide.
        data class Sample(val t:Double,val u:Double)
        fun readRay(angle:Double):List<Sample>{
            val ux=cos(angle);val uy=sin(angle)
            val points=ArrayList<Sample>()
            var gap=0
            for(j in 0..49){
                val d=(table.radius/s+2+j*1.5)*s
                val x=objX+ux*d;val y=objY+uy*d
                var sum=0.0;var mass=0.0
                for(q in -6..6){
                    val off=q*.5*s
                    val px=x-uy*off;val py=y+ux*off
                    if(!contrast(px,py,ux,uy))continue
                    val weight=max(1,at(light,px,py)-115).toDouble()
                    sum+=off*weight;mass+=weight
                }
                if(mass<=0.0){
                    gap++
                    if(points.isNotEmpty()&&gap>=3)break
                    if(points.isEmpty()&&gap>=5)break
                }else{
                    gap=0;points.add(Sample(d,sum/mass))
                }
            }
            return points
        }
        var angle=normal;var evidence=0.0;var samples:List<Sample> = emptyList()
        for(k in -60..60){
            val a=normal+k*PI/360
            val points=readRay(a)
            if(points.size<7)continue
            val span=points.last().t-points.first().t
            if(span<9*s)continue
            val score=points.size+span/s*.25-abs(k)*.025
            if(score>evidence){evidence=score;angle=a;samples=points}
        }
        fun regress(points:List<Sample>):Pair<Double,Double>?{
            if(points.size<4)return null
            val mt=points.map{it.t}.average();val mu=points.map{it.u}.average()
            val variance=points.sumOf{(it.t-mt)*(it.t-mt)}
            if(variance<20*s*s)return null
            val slope=points.sumOf{(it.t-mt)*(it.u-mu)}/variance
            if(abs(slope)>.35)return null
            return Pair(mu-slope*mt,slope)
        }
        var fit=regress(samples)
        if(fit!=null){
            val initial=fit
            fit=regress(samples.filter{abs(it.u-initial.first-initial.second*it.t)<1.2*s})
        }
        // A short highlight is not a measured ray. Revert to the contact
        // normal unless a contiguous guide provides a valid line fit.
        if(fit==null){angle=normal;samples=emptyList()}
        val dx=cos(angle);val dy=sin(angle)
        val slope=fit?.second?:0.0
        val norm=hypot(dx-dy*slope,dy+dx*slope)
        val fittedAngle=atan2(dy+dx*slope,dx-dy*slope)
        val deviation=abs(atan2(sin(fittedAngle-normal),cos(fittedAngle-normal)))
        val acceptFit=fit!=null && deviation<=10*PI/180 && abs(fit.first)<=3*s
        // Fit the bright spine in pixel coordinates. Repeated rounded
        // samples from the narrow search ray bias shallow diagonals.
        val spine=if(acceptFit && samples.size>=20)
            GuideSpine.fit(light,mask,w,h,objX,objY,fittedAngle,s,samples.last().t)
            else null
        val direction=spine?.angle ?: if(acceptFit) fittedAngle else normal
        val tx=cos(direction); val ty=sin(direction)
        // Use the same axis for drawing and for the swept-circle collision.
        // Correct only the transverse component of the measured centre.
        val shift=spine?.offset ?: 0.0
        val cx=objX-ty*shift;val cy=objY+tx*shift
        val reach=if(!acceptFit||samples.isEmpty())table.radius.toDouble() else max(table.radius.toDouble(),samples.last().t*norm)
        val target=AimLine((cx+tx*reach).toFloat(),(cy+ty*reach).toFloat(),
            tx.toFloat(),ty.toFloat(),cx.toFloat(),cy.toFloat())

        // Locate the visible short cue-ball exit near the contact ring.
        // A neutral centre-ball collision has an approximately tangent exit.
        // Do not invent a route when there is no visible supporting guide.
        var cue: AimLine?=null
        var bestCueScore=0.0
        for(sign in intArrayOf(-1,1)) {
            val tangent=atan2(ty,tx)+sign*PI/2
            for(k in -20..20) {
                val a=tangent+k*PI/360
                val ux=cos(a);val uy=sin(a)
                if(ux*inX+uy*inY<.035)continue
                var hits=0;var near=0;var far=0;var end=16*s
                for(j in 0..24) {
                    val d=(17+j*1.5)*s
                    if(contrast(gx+ux*d,gy+uy*d,ux,uy)) {
                        hits++;end=d
                        if(j<9)near++ else far++
                    }
                }
                if(darkCloth){if(hits<3||near<2)continue}else if(hits<5 || near<2 || far<2)continue
                val score=hits+near*.6-abs(k)*.035+if(darkCloth) (ux*inX+uy*inY)*1.0 else 0.0
                if(score>bestCueScore){
                    bestCueScore=score
                    cue=AimLine(gx.toFloat(),gy.toFloat(),ux.toFloat(),uy.toFloat())
                }
            }
        }
        if(cue==null) {
            val dot=inX*tx+inY*ty
            val ux=inX-dot*tx;val uy=inY-dot*ty
            val speed=hypot(ux,uy)
            if(speed>.15)cue=AimLine(gx.toFloat(),gy.toFloat(),(ux/speed).toFloat(),(uy/speed).toFloat())
        }
        return AimPaths(target,cue,gx.toFloat(),gy.toFloat(),whiteX.toFloat(),whiteY.toFloat(),inX.toFloat(),inY.toFloat())
    }
}

/** A ball-centre ray reflected off a rectangular cushion, with pocket gaps. */
internal object BankGeometry {
    data class Segment(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
    data class Route(val segments: List<Segment>, val pocket: Boolean, val marginalPocket:Boolean=false)
    fun trace(line: AimLine, table: TableGeometry, rebounds:Int=1): Route {
        val s=table.radius/14f
        val left=table.left; val right=table.right
        val top=table.top; val bottom=table.bottom
        if (left>=right || top>=bottom) return Route(emptyList(),false)
        val norm=hypot(line.dx,line.dy)
        if(norm<.001f) return Route(emptyList(),false)
        var dx=line.dx/norm; var dy=line.dy/norm
        var x=line.x; var y=line.y
        // A measured centre can be a few pixels outside the estimated cushion.
        // Clamp small measurement errors and process a zero-distance reflection.
        // Reject only grossly out-of-table origins.
        val tolerance=table.radius*.65f
        if(x<left-tolerance||x>right+tolerance||y<top-tolerance||y>bottom+tolerance){
            // A ball may sit in the open mouth beyond the nominal straight
            // cushion. Only allow an outward path into that nearby pocket.
            val pocket=table.pockets.minByOrNull{hypot(it.first-x,it.second-y)}
            if(pocket!=null){
                val vx=pocket.first-x;val vy=pocket.second-y
                val along=vx*dx+vy*dy;val cross=abs(vx*dy-vy*dx)
                if(hypot(vx,vy)<42*s&&along>0f&&cross<18*s)
                    return Route(listOf(Segment(x,y,x+dx*along,y+dy*along)),true,true)
            }
            return Route(emptyList(),false)
        }
        x=x.coerceIn(left,right);y=y.coerceIn(top,bottom)
        val result=mutableListOf<Segment>()
        var travel=0f
        // Guard against numerical loops. Preview range controls the visible rebounds.
        repeat(rebounds.coerceIn(0,8)+1) { step ->
            val tx=when { dx>.0001f -> (right-x)/dx; dx<-.0001f -> (left-x)/dx; else -> Float.POSITIVE_INFINITY }
            val ty=when { dy>.0001f -> (bottom-y)/dy; dy<-.0001f -> (top-y)/dy; else -> Float.POSITIVE_INFINITY }
            val dist=min(tx,ty)
            if(!dist.isFinite() || dist<-.01f) return Route(result,false)
            val ex=x+dx*dist; val ey=y+dy*dist
            val hitX=abs(tx-dist)<.05f
            val hitY=abs(ty-dist)<.05f
            // Check the actual ray against six pocket centres, not a rectangular corner zone.
            val pockets=table.pockets
            var pocketDist=Float.POSITIVE_INFINITY
            var marginal=true
            for((px,py) in pockets) {
                val vx=px-x;val vy=py-y
                val along=vx*dx+vy*dy
                val cross=abs(vx*dy-vy*dx)
                val mouth=if(abs(px-(left+right)/2)<s*8) 23*s else 26*s
                // The rails describe the ball centre, inset from the actual jaws.
                // Continue through the opening only when heading into the throat.
                val side=abs(px-(left+right)/2)<8*s
                val outwardY=if(py<(top+bottom)/2) -dy else dy
                val outwardX=if(px<(left+right)/2) -dx else dx
                val open=if(side) hitY && outwardY>.38f && abs(px-ex)<20*s && cross<23*s
                    else outwardX>.08f && outwardY>.08f && abs(px-ex)<49*s &&
                        abs(py-ey)<49*s && cross<24*s
                // Do not reflect from the imaginary square inside a corner mouth.
                val jaw=!side && outwardX>0f && outwardY>0f &&
                    abs(ex-(if(px<(left+right)/2)left else right))<19*s &&
                    abs(ey-(if(py<(top+bottom)/2)top else bottom))<19*s &&
                    cross<27*s
                // A diagonal approach reaches the inset rail before reaching
                // the actual lip. Check both the lip and the throat so a
                // glancing miss outside the opening still rebounds.
                val lip=if(side && hitY && outwardY>.38f){
                    val atLip=ex+dx*table.radius/outwardY
                    abs(px-ex)<=36*s && abs(atLip-px)<=19*s && cross<=19*s
                }else if(!side && outwardX>0f && outwardY>0f){
                    val insetX=abs(ex-(if(px<(left+right)/2) left else right))
                    val insetY=abs(ey-(if(py<(top+bottom)/2) top else bottom))
                    val toLip=min((insetX+table.radius)/outwardX,(insetY+table.radius)/outwardY)
                    max(insetX,insetY)<=34*s && cross<=20*s &&
                        hypot(ex+dx*toLip-px,ey+dy*toLip-py)<37*s
                }else false
                if((open || jaw || lip) && along>=dist && along-dist<=68*s && along<pocketDist){
                    pocketDist=if(side) dist else max(dist,along-sqrt(max(0f,mouth*mouth-cross*cross)))
                    marginal=(jaw || lip) && !open || cross>11*s || !PocketConfidence.central(cross,travel+along,s,step)
                    continue
                }
                if(along>=0f && along<=dist+60*s && cross<mouth &&
                    hypot(px-ex,py-ey)<=mouth+6*s) {
                    val entry=along-sqrt(max(0f,mouth*mouth-cross*cross))
                    if(entry<=dist+5*s && max(0f,entry)<pocketDist){
                        pocketDist=max(0f,entry)
                        // Conservative uncertainty margin for full-power training.
                        // This is not a measured Miniclip pocket acceptance model.
                        marginal=!PocketConfidence.central(cross,travel+max(0f,along),s,step)
                    }
                }
            }
            // A corner or side position is not a pocket by itself.
            // Require an actual detected pocket and a compatible exit ray.
            // Uncertain near-jaw shots retain a geometric rebound instead
            // of being unconditionally terminated as a successful pocket.
            val end=if(pocketDist.isFinite())pocketDist else max(0f,dist)
            val startGap=0f
            if(end>startGap) result.add(Segment(x+dx*startGap,y+dy*startGap,x+dx*end,y+dy*end))
            if(pocketDist.isFinite())return Route(result,true,marginal)
            travel+=max(0f,dist)
            if(hitX) dx=-dx
            if(hitY) dy=-dy
            x=ex.coerceIn(left,right); y=ey.coerceIn(top,bottom)
        }
        return Route(result,false)
    }
}


/** Fit the table to the visible pocket pattern, rather than to screen height.
 * The six anchors use the dark pocket interiors; cushions are estimated from
 * their relative geometry. If the anchor pair is inconsistent, draw nothing. */
internal data class TableGeometry(
    val left:Float,val top:Float,val right:Float,val bottom:Float,val radius:Float,
    val pockets:List<Pair<Float,Float>>
) {
    fun scaled(sx:Float,sy:Float)=TableGeometry(left*sx,top*sy,right*sx,bottom*sy,
        radius*(sx+sy)/2,pockets.map{Pair(it.first*sx,it.second*sy)})
    companion object {
        fun detect(p:IntArray,w:Int,h:Int):TableGeometry? {
            if(w<400||h<200||p.size!=w*h)return null
            val s=w/1536f
            val stride=w+1
            val integral=IntArray(stride*(h+1))
            for(y in 0 until h){
                var row=0
                for(x in 0 until w){
                    val c=p[y*w+x]
                    if(maxOf(c shr 16 and 255,c shr 8 and 255,c and 255)<42)row++
                    val i=(y+1)*stride+x+1
                    integral[i]=integral[i-stride]+row
                }
            }
            fun dark(x:Int,y:Int,r:Int):Float {
                val x0=x-r;val y0=y-r;val x1=x+r+1;val y1=y+r+1
                if(x0<0||y0<0||x1>w||y1>h)return 0f
                return (integral[y1*stride+x1]-integral[y0*stride+x1]-integral[y1*stride+x0]+integral[y0*stride+x0]).toFloat()/((2*r+1)*(2*r+1))
            }
            val step=max(1,(3*s).roundToInt())
            val small=max(2,(12*s).roundToInt());val big=max(3,(26*s).roundToInt())
            fun locate(x0:Float,y0:Float,range:Float):Pair<Float,Float>?{
                var best=-1f;var out:Pair<Float,Float>?=null
                val xs=max(small,(x0-24*s).toInt());val xe=min(w-small-1,(x0+24*s).toInt())
                val ys=max(big,(y0-range*s).toInt());val ye=min(h-big-1,(y0+range*s).toInt())
                if(xs>xe||ys>ye)return null
                for(y in ys..ye step step)for(x in xs..xe step step){
                    val a=dark(x,y,small);if(a<.72f)continue
                    val q=a-.55f*dark(x,y,big)-.0009f*abs(y-y0)/s-.0015f*abs(x-x0)/s
                    if(q>best){best=q;out=Pair(x.toFloat(),y.toFloat())}
                }
                return out
            }
            val tm=locate(w*.5f,h*.198f,105f)?:return null
            val bm=locate(w*.5f,h*.948f,105f)?:return null
            if(abs(tm.first-bm.first)>9*s||abs((bm.second-tm.second)-501*s)>35*s)return null
            val tl=locate(w*.187f,tm.second+19*s,19f)
            val tr=locate(w*.813f,tm.second+19*s,19f)
            val bl=locate(w*.187f,bm.second-17*s,19f)
            val br=locate(w*.813f,bm.second-17*s,19f)
            if(listOf(tl,tr,bl,br).count{it!=null}<3)return null
            val leftX=listOfNotNull(tl,bl).map{it.first}.average().toFloat()
            val rightX=listOfNotNull(tr,br).map{it.first}.average().toFloat()
            if(abs((rightX-leftX)-961*s)>35*s)return null
            val xMid=(tm.first+bm.first)/2
            val top=tm.second+33*s;val bottom=bm.second-30*s
            val pockets=listOf(Pair(leftX,tm.second+5*s),Pair(xMid,tm.second-7*s),Pair(rightX,tm.second+5*s),
                Pair(leftX,bm.second-1*s),Pair(xMid,bm.second+7*s),Pair(rightX,bm.second-1*s))
            val prior=TableGeometry(leftX+28*s,top,rightX-28*s,bottom,14*s,pockets)
            return CushionVision.refine(p,w,h,prior) ?: prior
        }
    }
}


/** Black ball on neutral dark felt: signed local contrast, dark core and
 * specular highlight. Bright guides outside the disk are not evidence. */
internal object DarkBallGeometry {
    private val dirs=Array(24){i -> Pair(cos(i*PI/12),sin(i*PI/12))}
    fun score(p:IntArray,w:Int,h:Int,x:Double,y:Double,s:Double):Double {
        fun lum(xx:Double,yy:Double):Int {
            val ix=xx.roundToInt();val iy=yy.roundToInt()
            if(ix !in 0 until w||iy !in 0 until h)return -1
            val c=p[iy*w+ix]
            return ((c shr 16 and 255)+(c shr 8 and 255)+(c and 255))/3
        }
        var dark=0;var highlight=0
        for(j in -8..8 step 4)for(i in -8..8 step 4)if(i*i+j*j<=64){
            val v=lum(x+i*s,y+j*s)
            if(v in 0..23)dark++
            if(v>90)highlight++
        }
        if(dark<6||highlight<1)return 0.0
        var n=0;var valid=0;var sum=0.0
        for((ux,uy) in dirs){
            val a=lum(x+ux*10*s,y+uy*10*s)
            val b=lum(x+ux*18*s,y+uy*18*s)
            if(a<0||b !in 23..124)continue
            valid++
            val d=b-a
            if(d>=12)n++
            sum+=d.coerceIn(0,75)
        }
        if(n<10||valid<12)return 0.0
        return sum/24+n*2+dark*.7
    }
    fun find(p:IntArray,w:Int,h:Int,table:TableGeometry):BallDot?{
        val s=table.radius/14.0
        // Only activate on predominantly neutral dark felt.
        var neutral=0;var total=0
        val step=max(1,(37*s).roundToInt())
        for(y in table.top.roundToInt()..table.bottom.roundToInt() step step)
            for(x in table.left.roundToInt()..table.right.roundToInt() step step){
                if(x !in 0 until w||y !in 0 until h)continue
                val c=p[y*w+x];val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                total++;if((r+g+b)/3<95&&maxOf(r,g,b)-minOf(r,g,b)<24)neutral++
            }
        if(total<10||neutral<total*.65)return null
        var best=0.0;var bx=0;var by=0
        val stride=max(1,(2*s).roundToInt())
        for(y in table.top.roundToInt()..table.bottom.roundToInt() step stride)
            for(x in table.left.roundToInt()..table.right.roundToInt() step stride){
                val q=score(p,w,h,x.toDouble(),y.toDouble(),s)
                if(q>best){best=q;bx=x;by=y}
            }
        if(best<45)return null
        var xx=bx.toDouble();var yy=by.toDouble()
        for(j in -3..3)for(i in -3..3){
            val x=bx+i*.5*s;val y=by+j*.5*s
            val q=score(p,w,h,x,y,s)
            if(q>best){best=q;xx=x;yy=y}
        }
        return BallDot(xx.toFloat(),yy.toFloat())
    }
}


/** First forward contact of two equal-radius balls, for a unit direction.
 * Coordinates are ball centres. Ignore exact tangency and motion away;
 * tolerate small overlap caused by image measurement, not deep overlap.
 */
internal object ContactGeometry {
    fun entry(bx:Float,by:Float,dx:Float,dy:Float,diameter:Float):Float? {
        if(diameter<=0f||!diameter.isFinite())return null
        val along=bx*dx+by*dy
        if(along<=0f)return null
        val cross=bx*dy-by*dx
        val discriminant=diameter*diameter-cross*cross
        if(discriminant<=diameter*diameter*1e-6f)return null
        val d=along-sqrt(discriminant)
        // Slight overlap is a normal centre-estimation error in touching
        // balls. Only accept it while approaching the actual contact normal.
        if(d< -diameter*.25f)return null
        return max(0f,d)
    }
}


/** Conservative geometry-only pocket confidence. The numbers are a display
 * heuristic, not fitted game physics. Long paths amplify angular errors;
 * every rebound introduces additional unknown cushion and spin effects. */
internal object PocketConfidence {
    fun central(cross:Float,travel:Float,s:Float,bounces:Int):Boolean{
        if(s<=0f||!cross.isFinite()||!travel.isFinite())return false
        val margin=(12f*s-min(7f*s,travel*.006f)).coerceAtLeast(5f*s)
        return bounces==0&&abs(cross)<margin
    }
}


/** Bounded, robust subpixel fit of a known-radius circular silhouette.
 * Use RGB gradients, not absolute felt or ball hue. Opposing angular
 * samples reject one-sided glints, numbers and isolated guide strokes.
 */
internal object RadialCentre {
    private val dirs=Array(32){i->Pair(cos(i*PI/16),sin(i*PI/16))}
    fun refine(p:IntArray,w:Int,h:Int,x:Double,y:Double,r:Double):Pair<Double,Double>?{
        if(w<2||h<2||p.size!=w*h||r<4||!r.isFinite()||!x.isFinite()||!y.isFinite())return null
        fun channel(xx:Double,yy:Double,shift:Int):Double{
            val ix=floor(xx).toInt();val iy=floor(yy).toInt()
            if(ix !in 0 until w-1||iy !in 0 until h-1)return Double.NaN
            val tx=xx-ix;val ty=yy-iy;val i=iy*w+ix
            fun c(j:Int)=((p[j] shr shift) and 255).toDouble()
            return (1-ty)*((1-tx)*c(i)+tx*c(i+1))+ty*((1-tx)*c(i+w)+tx*c(i+w+1))
        }
        fun edge(cx:Double,cy:Double,ux:Double,uy:Double,d:Double):Double{
            var v=0.0
            for(shift in intArrayOf(16,8,0)){
                val a=channel(cx+ux*(d-1),cy+uy*(d-1),shift)
                val b=channel(cx+ux*(d+1),cy+uy*(d+1),shift)
                if(!a.isFinite()||!b.isFinite())return 0.0
                v+=abs(a-b)
            }
            return v/3
        }
        var cx=x;var cy=y
        repeat(2){
            val radii=DoubleArray(32){Double.NaN}
            val span=(r*.25).coerceIn(1.5,4.0)
            for(i in dirs.indices){
                val (ux,uy)=dirs[i]
                var best=0.0;var dBest=r
                for(k in -6..6){
                    val d=r+k*span/6
                    val v=edge(cx,cy,ux,uy,d)
                    if(v>best){best=v;dBest=d}
                }
                if(best>=12.0)radii[i]=dBest
            }
            val candidates=ArrayList<Pair<Double,Double>>()
            for(i in 0 until 16){
                val a=radii[i];val b=radii[i+16]
                if(!a.isFinite()||!b.isFinite())continue
                if(abs((a+b)/2-r)>span*.65)continue
                val (ux,uy)=dirs[i]
                val e=(a-b)/2
                candidates.add(Pair(atan2(uy,ux),e))
            }
            if(candidates.size<9)return null
            // Fit opposing radius differences to centre translation.
            fun solve(rows:List<Pair<Double,Double>>):Pair<Double,Double>?{
                var aa=0.0;var ab=0.0;var bb=0.0;var ax=0.0;var bx=0.0
                for((angle,e) in rows){
                    val u=cos(angle);val v=sin(angle)
                    aa+=u*u;ab+=u*v;bb+=v*v;ax+=u*e;bx+=v*e
                }
                val det=aa*bb-ab*ab
                if(det<rows.size*rows.size*.08)return null
                return Pair((ax*bb-bx*ab)/det,(bx*aa-ax*ab)/det)
            }
            val rough=solve(candidates)?:return null
            val inliers=candidates.filter{(a,e)->abs(e-cos(a)*rough.first-sin(a)*rough.second)<=max(1.0,r*.09)}
            if(inliers.size<8)return null
            val fit=solve(inliers)?:return null
            if(hypot(fit.first,fit.second)>span)return null
            cx+=fit.first;cy+=fit.second
            if(hypot(cx-x,cy-y)>r*.23)return null
        }
        return Pair(cx,cy)
    }
}


/** Refine the visible straight cushion nose from many local RGB gradients.
 * The supplied London table artwork has an approximately 2:1 felt rectangle.
 * Its corner pocket centres are about 13/866 of the felt width beyond the
 * straight edges, and side pockets about 24/866. These are visual priors,
 * not extracted collision shapes; use only after a consistent edge fit.
 */
internal object CushionVision {
    fun refine(p:IntArray,w:Int,h:Int,prior:TableGeometry):TableGeometry? {
        if(w<2||h<2||p.size!=w*h)return null
        val r=prior.radius
        if(!r.isFinite()||r<4f)return null
        val s=r/14f
        val width=prior.right-prior.left
        val height=prior.bottom-prior.top
        if(width<100*s||height<50*s)return null
        fun difference(a:Int,b:Int):Float =
            (abs((a shr 16 and 255)-(b shr 16 and 255))+
             abs((a shr 8 and 255)-(b shr 8 and 255))+
             abs((a and 255)-(b and 255)))/3f
        fun edge(expected:Float,vertical:Boolean):Float? {
            val coords=ArrayList<Int>()
            if(vertical){
                for(i in 0..48)coords.add((prior.top+height*(.14f+.72f*i/48)).roundToInt())
            }else{
                for(i in 0..24){
                    coords.add((prior.left+width*(.12f+.26f*i/24)).roundToInt())
                    coords.add((prior.left+width*(.62f+.26f*i/24)).roundToInt())
                }
            }
            val half=max(1,(2*s).roundToInt())
            val range=max(3,(11*s).roundToInt())
            var best=Float.NEGATIVE_INFINITY
            var rawBest=0f;var at=0
            for(d in expected.roundToInt()-range..expected.roundToInt()+range){
                val values=ArrayList<Float>()
                for(q in coords){
                    val aX=if(vertical)d-half else q
                    val bX=if(vertical)d+half else q
                    val aY=if(vertical)q else d-half
                    val bY=if(vertical)q else d+half
                    if(aX !in 0 until w||bX !in 0 until w||aY !in 0 until h||bY !in 0 until h)continue
                    values.add(difference(p[aY*w+aX],p[bY*w+bX]))
                }
                if(values.size<35)continue
                values.sort()
                val median=values[values.size/2]
                val score=median-.4f*abs(d-expected)/s
                if(score>best){best=score;rawBest=median;at=d}
            }
            return if(rawBest>=19f)at.toFloat() else null
        }
        val l=edge(prior.left-r,true)?:return null
        val rr=edge(prior.right+r,true)?:return null
        val t=edge(prior.top-r,false)?:return null
        val b=edge(prior.bottom+r,false)?:return null
        val fw=rr-l;val fh=b-t
        if(fw<=0||fh<=0||abs(fw/fh-2f)>.075f)return null
        if(abs(fw-(width+2*r))>18*s||abs(fh-(height+2*r))>18*s)return null
        val corner=fw*13f/866f
        val side=fw*24f/866f
        val mid=(l+rr)/2
        val pockets=listOf(l-corner to t-corner,mid to t-side,rr+corner to t-corner,
            l-corner to b+corner,mid to b+side,rr+corner to b+corner)
        // Keep old pocket estimates when their displacement is too large:
        // unusual artwork must not silently be treated as standard geometry.
        if(prior.pockets.size==6&&prior.pockets.indices.any {
            hypot(prior.pockets[it].first-pockets[it].first,prior.pockets[it].second-pockets[it].second)>18*s
        })return null
        return TableGeometry(l+r,t+r,rr-r,b-r,r,pockets)
    }
}


internal object ClothPrint {
    fun matches(p:IntArray,w:Int,h:Int,t:TableGeometry,x:Double,y:Double):Boolean {
        if(abs(x-(t.left+t.right)/2)>(t.right-t.left)*.225 ||
           abs(y-(t.top+t.bottom)/2)>(t.bottom-t.top)*.24)return false
        val r=t.radius.toDouble()
        fun sample(i:Int,j:Int):Int {
            val u=(x+i*r/5).roundToInt().coerceIn(0,w-1)
            val v=(y+j*r/5).roundToInt().coerceIn(0,h-1)
            return p[v*w+u]
        }
        val outer=IntArray(16){i->
            val a=i*Math.PI/8
            sample((8*cos(a)).roundToInt(),(8*sin(a)).roundToInt())
        }
        fun median(k:Int)=outer.map{(it shr k) and 255}.sorted()[8]
        val a=median(16);val b=median(8);val c=median(0)
        val peak=maxOf(a,b,c)
        if(peak<65)return false
        var strong=0
        for(i in -4..4)for(j in -4..4){
            if(i*i+j*j>16)continue
            val q=sample(i,j)
            val red=q shr 16 and 255;val green=q shr 8 and 255;val blue=q and 255
            val m=maxOf(red,green,blue)
            // Printed ink preserves cloth hue. A real ball has a coloured
            // body, deep shadow, white stripe or specular highlight.
            val k=m.toFloat()/peak
            if(k<.46f || m>peak+34 || maxOf(abs(red-a*k),abs(green-b*k),abs(blue-c*k))>34f)
                if(++strong>=19)return false
        }
        return true
    }
}

internal object GuideSpine {
    data class Fit(val angle:Double,val offset:Double)
    fun fit(light:ByteArray,mask:ByteArray,w:Int,h:Int,x:Double,y:Double,
            seed:Double,s:Double,reach:Double):Fit? {
        val end=min(85*s,reach-2*s)
        if(end<49*s)return null
        val dx=cos(seed);val dy=sin(seed)
        val pad=ceil(5*s).toInt()
        val x1=x+dx*end;val y1=y+dy*end
        var weight=0.0;var t1=0.0;var u1=0.0;var tt=0.0;var tu=0.0;var uu=0.0
        var bins=0
        for(j in max(0,min(y,y1).toInt()-pad)..min(h-1,max(y,y1).toInt()+pad)){
            for(i in max(0,min(x,x1).toInt()-pad)..min(w-1,max(x,x1).toInt()+pad)){
                val id=j*w+i
                if(mask[id].toInt()==0)continue
                val t=(i-x)*dx+(j-y)*dy
                val u=(j-y)*dx-(i-x)*dy
                if(t<20*s || t>end || abs(u)>4.5*s)continue
                val f=(light[id].toInt() and 255)/255.0
                val f2=f*f;val f4=f2*f2
                val q=f4*f4*f2
                if(f>.70)bins=bins or (1 shl (((t-20*s)*8/(end-20*s)).toInt().coerceIn(0,7)))
                weight+=q;t1+=q*t;u1+=q*u;tt+=q*t*t;tu+=q*t*u;uu+=q*u*u
            }
        }
        if(weight<6*s*s || Integer.bitCount(bins)<7)return null
        val mt=t1/weight;val mu=u1/weight
        val vt=tt/weight-mt*mt;val vu=uu/weight-mu*mu;val cov=tu/weight-mt*mu
        if(vt<45*s*s)return null
        val delta=.5*atan2(2*cov,vt-vu)
        val offset=mu*cos(delta)-mt*sin(delta)
        val residual=vu*cos(delta).pow(2)+vt*sin(delta).pow(2)-cov*sin(2*delta)
        if(abs(delta)>PI/90 || abs(offset)>3*s || residual>1.3*s*s)return null
        // Retain one third of the silhouette anchor. The guide is drawn
        // above the shaded ball centre in the calibration recording.
        return Fit(seed+delta,offset*2.0/3.0)
    }
}

