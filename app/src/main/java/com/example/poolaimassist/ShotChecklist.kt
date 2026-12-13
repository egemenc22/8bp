package com.example.poolaimassist

import kotlin.math.*
import com.example.poolaimassist.TrainingEngine.V

/** Pure match-plan presentation. No claim of automatic HUD or touch control. */
internal object ShotChecklist {
    enum class CallRule { NONE, BLACK, ALL }
    fun needsCall(rule:CallRule,target:Int,pocket:Int):Boolean =
        pocket in 0..5 && (rule==CallRule.ALL || (rule==CallRule.BLACK&&target==8))
    fun pocket(table:TableGeometry,index:Int):Pair<Float,Float>? =
        table.pockets.getOrNull(index)
    fun screenDirection(paths:AimPaths):V? {
        if(paths.aimX.isFinite()&&paths.aimY.isFinite())
            V(paths.aimX.toDouble(),paths.aimY.toDouble()).unit()?.let{return it}
        if(!paths.whiteX.isFinite()||!paths.whiteY.isFinite()||
            !paths.ghostX.isFinite()||!paths.ghostY.isFinite())return null
        return V((paths.ghostX-paths.whiteX).toDouble(),(paths.ghostY-paths.whiteY).toDouble()).unit()
    }
    fun angleError(paths:AimPaths,plan:LivePlanner.Plan):Double? {
        val map=plan.scene.map
        val ray=screenDirection(paths)?:return null
        val observed=V(ray.x*map.sx,ray.y*map.sy).unit()?:return null
        return difference(observed,plan.shot.direction)
    }
    fun difference(observed:V,target:V):Double =
        atan2(observed.x*target.y-observed.y*target.x,observed.dot(target))*180.0/PI
    fun label(plan:LivePlanner.Plan,paths:AimPaths,rule:CallRule,confirmed:Boolean):String {
        val shot=plan.shot
        val pocket=if(shot.pocket>=0)"  Cep ${shot.pocket+1}" else ""
        if(needsCall(rule,shot.target,shot.pocket)&&!confirmed)return "Once hedef cebi sec: ${shot.pocket+1}"
        val error=angleError(paths,plan)
        val alignment=if(error==null)"Aci belirsiz" else if(abs(error)<=.25)"Hizali"
            else (if(error>0)"Saat yonu " else "Ters yon ")+String.format(java.util.Locale.ROOT,"%.1f",abs(error))+" derece"
        return "${shot.kind}$pocket  %${shot.power}  |  $alignment (tahmini)"
    }
}
