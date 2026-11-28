package au.datacube.app.data.rag

import org.junit.Assert.*
import org.junit.Test

class AuMathCheckTest {
    @Test fun explicitArithmeticBypassesInferenceWithoutCapturingOtherQuestions() {
        assertTrue(AuMathCheck.directReply("Calculate (2+3)*4")!!.startsWith("(2+3)*4 = 20"))
        assertTrue(AuMathCheck.directReply("What is 6 × 7?")!!.startsWith("6 × 7 = 42"))
        assertNull(AuMathCheck.directReply("What is 2026-11-28?"))
        assertNull(AuMathCheck.directReply("What is 28/11/2026?"))
        assertTrue(AuMathCheck.directReply("Calculate 2026-11-28")!!.startsWith("2026-11-28 = 1987"))
        assertNull(AuMathCheck.directReply("Calculate the cost from my documents"))
        assertNull(AuMathCheck.directReply("Calculate 1/0"))
        assertFalse(AuMathCheck.check("100000000000000000000","100000000000000000001")!!.agrees)
    }

    @Test fun arithmeticUsesPrecedenceAndIndependentEvaluation() {
        val examples=listOf(
            Triple("2+3*4","14",true),
            Triple("(2+3)*4","20",true),
            Triple("0.1+0.2","0.3",true),
            Triple("10/4","2.5",true),
            Triple("-(-4)+2","6",true),
            Triple("6 × 7","43",false),
            Triple("1/3","0.333333333333",true),
            Triple("9−2","7",true)
        )
        examples.forEach { (expression,claim,expected) ->
            assertEquals(expression,expected,AuMathCheck.check(expression,claim)?.agrees)
        }
        assertEquals("42",AuMathCheck.check("6*7","43")!!.let { it.display(it.calculated) })
    }
    @Test fun invalidOrUnsupportedExpressionsAreNeverCertified() {
        listOf("1/0","sqrt(4)","2^3","2(3)","2;print(3)","NaN","1e3",
            "(".repeat(17)+"2"+")".repeat(17),"9".repeat(25)).forEach {
            assertNull(it,AuMathCheck.check(it,"2"))
        }
        assertNull(AuMathCheck.check("1+1","NaN"))
    }
    @Test fun unitCircleMathMatchesQuadrantsAndIdentity() {
        val angles=listOf(0.0,45.0,90.0,120.0,180.0,270.0,360.0)
        angles.forEach {
            val circle=AuUnitCircle(it)
            assertEquals(1.0,circle.x*circle.x+circle.y*circle.y,1e-10)
        }
        assertEquals(-.5,AuUnitCircle(120.0).x,1e-10)
        assertEquals(1.0,AuUnitCircle(45.0).tangent!!,1e-10)
        assertNull(AuUnitCircle(90.0).tangent)
        assertNull(AuUnitCircle(270.0).tangent)
        assertTrue(runCatching { AuUnitCircle(Double.NaN) }.isFailure)
        assertEquals(AuSimulationKind.UNIT_CIRCLE,AuVisualPlan.select("Explain the unit circle").simulation)
        assertNull(AuVisualPlan.select("Explain the unit circle without diagrams").simulation)
    }
}
