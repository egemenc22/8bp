package com.example.poolaimassist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/** Explicitly enabled, package-scoped gesture transport. No root or game hooks. */
class PoolTouchService : AccessibilityService() {
    companion object {
        private const val GAME="com.miniclip.eightballpool"
        @Volatile internal var current:PoolTouchService?=null
            private set
    }
    private val main=Handler(Looper.getMainLooper())
    private var dispatchInFlight=false
    override fun onServiceConnected(){super.onServiceConnected();current=this}
    override fun onAccessibilityEvent(event:AccessibilityEvent?){}
    override fun onInterrupt(){android.util.Log.w("LineExtender","Accessibility interrupted")}
    override fun onDestroy(){if(current===this)current=null;super.onDestroy()}
    internal fun gameActive():Boolean =
        runCatching{rootInActiveWindow?.packageName?.toString()==GAME}.getOrDefault(false)

    internal fun gesture(points:List<Pair<Float,Float>>,duration:Long,
        permitted:()->Boolean,done:(Boolean)->Unit){
        main.post{
            if(Build.VERSION.SDK_INT<24||current!==this||dispatchInFlight||!gameActive()||!permitted()||
                points.isEmpty()||points.any{!it.first.isFinite()||!it.second.isFinite()}){
                done(false);return@post
            }
            val path=Path().apply{
                moveTo(points.first().first,points.first().second)
                for(pt in points.drop(1))lineTo(pt.first,pt.second)
            }
            val g=GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(path,0,duration)).build()
            val finished=java.util.concurrent.atomic.AtomicBoolean(false)
            dispatchInFlight=true
            fun finish(ok:Boolean){if(finished.compareAndSet(false,true)){dispatchInFlight=false;done(ok)}}
            try{
                val dispatched=dispatchGesture(g,object:GestureResultCallback(){
                    override fun onCompleted(gestureDescription:GestureDescription?){finish(true)}
                    override fun onCancelled(gestureDescription:GestureDescription?){finish(false)}
                },main)
                if(!dispatched)finish(false)
            }catch(e:Exception){finish(false)}
        }
    }
}
