package com.example.poolaimassist

import org.junit.Assert.*
import org.junit.Test
import com.example.poolaimassist.TrainingEngine.V

class MatchAimRegressionTest {
    @Test fun measuredShaftWorksWithoutGhost(){
        val paths=AimPaths(null,null,whiteX=400f,whiteY=220f,aimX=0f,aimY=-1f)
        assertEquals(V(0.0,-1.0),ShotChecklist.screenDirection(paths))
    }
    @Test fun measuredDirectionWinsOverOverlappingGhost(){
        val paths=AimPaths(null,null,400f,220f,400f,220f,1f,0f)
        assertEquals(V(1.0,0.0),ShotChecklist.screenDirection(paths))
    }
    @Test fun missingAndInvalidVectorsRejected(){
        assertNull(ShotChecklist.screenDirection(AimPaths(null,null)))
        assertNull(V(Double.NaN,1.0).unit())
        assertNull(V(Double.POSITIVE_INFINITY,1.0).unit())
        assertNull(V(0.0,0.0).unit())
    }
}
