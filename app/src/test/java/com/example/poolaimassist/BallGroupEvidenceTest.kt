package com.example.poolaimassist
import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.BallGroupEvidence.Group

class BallGroupEvidenceTest {
    @Test fun rotatedStripeRemainsStripe(){
        assertEquals(Group.STRIPE,BallGroupEvidence.classify(.13,.31,.88))
        assertEquals(Group.STRIPE,BallGroupEvidence.classify(.09,.26,.93))
        assertEquals(Group.STRIPE,BallGroupEvidence.classify(.20,.40,.83))
    }
    @Test fun solidAndAmbiguousHighlight(){
        assertEquals(Group.SOLID,BallGroupEvidence.classify(.01,.04,1.0))
        assertEquals(Group.SOLID,BallGroupEvidence.classify(.04,.09,.99))
        assertEquals(Group.UNKNOWN,BallGroupEvidence.classify(.18,.21,.82))
    }
    @Test fun noColorIsNotALegalColoredTarget(){
        assertEquals(Group.UNKNOWN,BallGroupEvidence.classify(.9,.9,0.0))
    }
}
