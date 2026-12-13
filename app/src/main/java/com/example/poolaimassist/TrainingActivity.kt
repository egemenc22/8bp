package com.example.poolaimassist

import android.app.Activity
import android.os.Bundle
import android.graphics.*
import android.view.View
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.random.Random
import com.example.poolaimassist.TrainingEngine.V
import com.example.poolaimassist.TrainingEngine.Ball
import com.example.poolaimassist.TrainingEngine.Shot

/** Offline table. It never captures or sends input to another application. */
class TrainingActivity:Activity(){
    private val executor=Executors.newSingleThreadExecutor()
    private var pending:java.util.concurrent.Future<*>?=null
    private lateinit var board:Board
    private lateinit var status:TextView
    private lateinit var autoButton:Button
    private var balls:List<Ball> = emptyList()
    private var shot:Shot?=null
    private var pull=0f
    private var busy=false
    private var continuous=false
    private var generation=0
    private val now get()=android.os.SystemClock.uptimeMillis()

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(0xff15232b.toInt())}
        status=TextView(this).apply{textSize=15f;setTextColor(Color.WHITE);setPadding(14,6,14,6)}
        root.addView(status)
        board=Board()
        root.addView(board,LinearLayout.LayoutParams(-1,0,1f))
        val controls=LinearLayout(this)
        fun add(label:String,action:()->Unit):Button{
            val b=Button(this).apply{text=label;setOnClickListener{action()}}
            controls.addView(b,LinearLayout.LayoutParams(0,-2,1f));return b
        }
        add("Yeni masa"){reset()}
        add("Oto vur"){if(!busy)startShot()}
        autoButton=add("Oto oyna"){
            continuous=!continuous
            autoButton.text=if(continuous)"Durdur" else "Oto oyna"
            if(continuous&&!busy)startShot()
        }
        root.addView(controls)
        setContentView(root)
        reset()
    }
    private fun reset(){
        pending?.cancel(true);generation++;busy=false;continuous=false;autoButton.text="Oto oyna";shot=null;pull=0f
        val placed=mutableListOf(Ball(0,V(200.0,225.0)))
        for(id in listOf(1,2,3,4,5,6,8)){
            repeat(100){
                val p=V(Random.nextDouble(65.0,835.0),Random.nextDouble(65.0,385.0))
                if(placed.none{it.id==id}&&placed.all{(it.p-p).len()>40.0})placed.add(Ball(id,p))
            }
        }
        balls=placed.toList();status.text="Bağımsız antrenman • Oto vur: hedef, açı ve güç otomatik"
        board.invalidate()
    }
    private fun stopAuto(message:String){
        continuous=false;busy=false;autoButton.text="Oto oyna";status.text=message
    }
    private fun startShot(){
        if(busy)return
        if(balls.none{it.id!=0}){stopAuto("Masa tamamlandı.");return}
        if(balls.none{it.id==0}){stopAuto("Beyaz top cepte. Yeni masa aç.");return}
        busy=true;shot=null;status.text="Düz, bant ve kombinasyon vuruşları hesaplanıyor…"
        val initial=balls.toList()
        val g=++generation
        pending=executor.submit{
            val searchStarted=now
            val choice=try{TrainingEngine.choose(initial,1200L)}catch(e:Exception){null}
            val result=choice?.let{TrainingEngine.simulate(initial,it.direction,it.power,true)}
            val searchMs=now-searchStarted
            runOnUiThread{
                if(g!=generation||isFinishing)return@runOnUiThread
                if(choice==null||result==null){stopAuto("Bu model güvenilir vuruş bulamadı.");return@runOnUiThread}
                shot=choice;pull=0f
                status.text="${choice.kind} • Hedef: ${choice.target} • Cep: ${choice.pocket+1} • Güç: %${choice.power} • ${searchMs} ms"
                val started=now
                val pullMs=300L
                val playbackMs=(result.frames.size*33.333).coerceIn(350.0,3000.0)
                val animator=object:Runnable{
                    override fun run(){
                        if(g!=generation||isFinishing)return
                        val elapsed=now-started
                        if(elapsed<pullMs){
                            pull=(elapsed/pullMs.toFloat()).coerceIn(0f,1f)
                            board.invalidate();board.postOnAnimation(this);return
                        }
                        shot=null
                        val i=((elapsed-pullMs)/playbackMs*result.frames.size).toInt()
                        if(i<result.frames.size){
                            balls=result.frames[i];board.invalidate();board.postOnAnimation(this)
                        }else{
                            balls=result.balls;busy=false;board.invalidate()
                            status.text="${choice.kind} • %${choice.power} • Giren: ${result.pots.keys.joinToString()}"
                            if(continuous){
                                board.postDelayed({if(g==generation&&continuous&&!busy)startShot()},250)
                            }
                        }
                    }
                }
                board.postOnAnimation(animator)
            }
        }
    }
    override fun onDestroy(){generation++;pending?.cancel(true);executor.shutdownNow();super.onDestroy()}
    private inner class Board:View(this@TrainingActivity){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            val scale=min(width/960f,height/510f)
            if(scale<=0)return
            canvas.save()
            canvas.translate((width-900*scale)/2,(height-450*scale)/2)
            canvas.scale(scale,scale)
            paint.style=Paint.Style.FILL
            paint.color=0xff523324.toInt()
            canvas.drawRoundRect(-22f,-22f,922f,472f,18f,18f,paint)
            paint.color=0xff246c55.toInt()
            canvas.drawRect(0f,0f,900f,450f,paint)
            paint.color=0xff121719.toInt()
            for(p in TrainingEngine.pockets)canvas.drawCircle(p.x.toFloat(),p.y.toFloat(),20f,paint)
            shot?.let{s->
                val cue=balls.firstOrNull{it.id==0}
                if(cue!=null){
                    paint.color=0xffe3dcae.toInt();paint.strokeWidth=2f
                    val end=cue.p+s.direction*110.0
                    canvas.drawLine(cue.p.x.toFloat(),cue.p.y.toFloat(),end.x.toFloat(),end.y.toFloat(),paint)
                    val tip=cue.p-s.direction*(17.0+s.power*.75*pull)
                    val butt=tip-s.direction*160.0
                    paint.color=0xffe4be85.toInt();paint.strokeWidth=6f
                    canvas.drawLine(tip.x.toFloat(),tip.y.toFloat(),butt.x.toFloat(),butt.y.toFloat(),paint)
                }
            }
            val colors=intArrayOf(Color.WHITE,0xffeac542.toInt(),0xff2657cb.toInt(),0xffc83b34.toInt(),0xff8b4ba3.toInt(),0xffe88b35.toInt(),0xff197b42.toInt(),0xff783337.toInt(),0xff181818.toInt())
            for(b in balls){
                val x=b.p.x.toFloat();val y=b.p.y.toFloat()
                paint.color=colors[b.id.coerceIn(0,8)]
                canvas.drawCircle(x,y,14f,paint)
                if(b.id!=0){
                    paint.color=Color.WHITE;canvas.drawCircle(x,y,6.4f,paint)
                    paint.color=Color.BLACK;paint.textSize=10f;paint.textAlign=Paint.Align.CENTER
                    canvas.drawText(b.id.toString(),x,y+3.5f,paint)
                }
            }
            canvas.restore()
        }
    }
}
