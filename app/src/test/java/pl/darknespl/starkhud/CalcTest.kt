package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalcTest {

    @Test
    fun `respects operator precedence`() {
        assertEquals(14.0, Calc.eval("2+3*4")!!, 0.000001)
        assertEquals(20.0, Calc.eval("(2+3)*4")!!, 0.000001)
    }

    @Test
    fun `supports polish decimal comma and voice operators`() {
        assertEquals(3.0, Calc.eval("1,5x2")!!, 0.000001)
        assertEquals(4.0, Calc.eval("8:2")!!, 0.000001)
    }

    @Test
    fun `power is right associative`() {
        assertEquals(512.0, Calc.eval("2^3^2")!!, 0.000001)
    }

    @Test
    fun `invalid expressions return null instead of crashing`() {
        assertNull(Calc.eval("1/0"))
        assertNull(Calc.eval("(2+3"))
        assertNull(Calc.eval("abc"))
        assertNull(Calc.eval(""))
    }

    @Test
    fun `looksLikeMath distinguishes math from text`() {
        assertTrue(Calc.looksLikeMath("12+7"))
        assertTrue(Calc.looksLikeMath("-3*4"))
        assertFalse(Calc.looksLikeMath("zadzwon do mamy"))
        assertFalse(Calc.looksLikeMath("42"))
    }

    @Test
    fun `format trims trailing zeros`() {
        assertEquals("42", Calc.format(42.0))
        assertEquals("2.5", Calc.format(2.5))
    }
}
