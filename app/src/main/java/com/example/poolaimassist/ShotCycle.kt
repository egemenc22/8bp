package com.example.poolaimassist

/** Pure post-shot latch, independent of Android and transient missed frames. */
internal class ShotCycle(private val minimumMs:Long=900L,private val timeoutMs:Long=12000L){
    enum class Decision { WAIT, READY, TIMEOUT }
    private var started=0L
    private var sawOtherTurn=false
    private var active=false
    fun start(now:Long){started=now;sawOtherTurn=false;active=true}
    fun clear(){active=false;sawOtherTurn=false}
    fun observe(now:Long,ownTurn:Boolean?,changed:Boolean,stable:Boolean):Decision{
        if(!active)return Decision.READY
        if(ownTurn==false)sawOtherTurn=true
        val elapsed=now-started
        if(elapsed>=minimumMs&&ownTurn==true&&stable&&(changed||sawOtherTurn)){
            clear();return Decision.READY
        }
        // An opponent's turn can last longer than a shot timeout. Do not
        // disarm or fire while the opponent is playing.
        if(elapsed>=timeoutMs&&ownTurn==true&&stable&&!changed&&!sawOtherTurn){
            clear();return Decision.TIMEOUT
        }
        return Decision.WAIT
    }
}
