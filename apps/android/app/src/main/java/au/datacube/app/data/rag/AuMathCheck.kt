package au.datacube.app.data.rag

import java.math.BigDecimal
import java.math.MathContext

internal data class AuCheckedCalculation(val expression: String, val claimed: BigDecimal,
    val calculated: BigDecimal, val agrees: Boolean) {
    fun display(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()
}

/** Arithmetic only, no variables, functions, external code or implicit multiplication.
 * Division uses DECIMAL128. Agreement uses exact integer comparison and absolute tolerance of 1e-10 for nonintegral results. */
internal object AuMathCheck {
    private val context = MathContext.DECIMAL128
    private val max = BigDecimal("1e24")
    private val number = Regex("""(?:\d{1,24}(?:\.\d{1,24})?|\.\d{1,24})""")
    private val claim = Regex("""[+-]?(?:\d{1,24}(?:\.\d{1,24})?|\.\d{1,24})""")

    private val explicit = Regex("""(?i)^(?:calculate|evaluate|what is)\s+(.+?)[?]?$""")

    fun directReply(question: String): String? {
        val expression=explicit.matchEntire(question.trim())?.groupValues?.get(1)?.trim() ?: return null
        if (expression.none { it in "+-*/×÷−" }) return null
        if (Regex("""\\d{1,4}[-/]\\d{1,2}[-/]\\d{1,4}""").matches(expression) &&
            question.trim().startsWith("what is",ignoreCase=true)) return null
        val result=evaluate(expression) ?: return null
        return expression + " = " + result.stripTrailingZeros().toPlainString() + "\n\nCalculated locally using decimal arithmetic (34 significant digits for division)."
    }

    private fun evaluate(expression: String): BigDecimal? {
        val normalized=expression.trim().replace('×','*').replace('÷','/').replace('−','-')
        if (normalized.length !in 1..160) return null
        return try { Parser(normalized).parse() }
        catch (_: IllegalArgumentException) { null }
        catch (_: ArithmeticException) { null }
    }

    fun check(expression: String, claimed: String): AuCheckedCalculation? {
        if (!claim.matches(claimed.trim())) return null
        val actual=evaluate(expression) ?: return null
        return try {
            val expected=bound(BigDecimal(claimed.trim()))
            val tolerance=if(actual.stripTrailingZeros().scale()<=0) BigDecimal.ZERO else BigDecimal("1e-10")
            AuCheckedCalculation(expression.trim(),expected,actual,expected.subtract(actual).abs()<=tolerance)
        } catch (_: IllegalArgumentException) { null }
          catch (_: ArithmeticException) { null }
    }

    private fun bound(value: BigDecimal): BigDecimal {
        require(value.abs()<=max)
        return value
    }
    private class Parser(val text: String) {
        private var i=0
        private var operations=0
        fun parse(): BigDecimal {
            val result=expr(0)
            spaces();require(i==text.length)
            return result
        }
        private fun spaces() { while(i<text.length && text[i].isWhitespace()) i++ }
        private fun take(c: Char): Boolean { spaces();return if(i<text.length && text[i]==c){i++;true}else false }
        private fun op(value: BigDecimal): BigDecimal { require(++operations<=64);return bound(value) }
        private fun expr(depth:Int): BigDecimal {
            var v=term(depth)
            while(true) v=when {
                take('+')->op(v.add(term(depth)))
                take('-')->op(v.subtract(term(depth)))
                else->return v
            }
        }
        private fun term(depth:Int): BigDecimal {
            var v=factor(depth)
            while(true) v=when {
                take('*')->op(v.multiply(factor(depth)))
                take('/')->op(v.divide(factor(depth),context))
                else->return v
            }
        }
        private fun factor(depth:Int): BigDecimal {
            require(depth<=16)
            if(take('+')) return factor(depth+1)
            if(take('-')) return op(factor(depth+1).negate())
            if(take('(')) {
                val v=expr(depth+1);require(take(')'));return v
            }
            spaces()
            val m=number.find(text,i)
            require(m!=null && m.range.first==i)
            i=m.range.last+1
            return bound(BigDecimal(m.value))
        }
    }
}
