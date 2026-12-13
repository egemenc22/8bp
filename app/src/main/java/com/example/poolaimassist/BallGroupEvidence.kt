package com.example.poolaimassist

internal object BallGroupEvidence {
    enum class Group { SOLID, STRIPE, UNKNOWN }
    fun classify(coreWhite:Double,outerWhite:Double,coreColor:Double):Group {
        if(coreColor<.20)return Group.UNKNOWN
        if(coreWhite>=.30||outerWhite>=.24)return Group.STRIPE
        if(coreWhite<.16&&outerWhite<.14)return Group.SOLID
        return Group.UNKNOWN
    }
}
