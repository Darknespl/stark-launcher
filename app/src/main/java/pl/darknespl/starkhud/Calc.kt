package pl.darknespl.starkhud

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

object Calc {

    private const val OPS = "+-*/^%x×:"
    private const val ALLOWED = "+-*/^%().,x×: "

    fun looksLikeMath(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        if (!t.any { it.isDigit() }) return false
        if (!t.drop(1).any { it in OPS }) return false
        return t.all { it.isDigit() || it in ALLOWED }
    }

    fun eval(s: String): Double? {
        return try {
            val clean = s.replace(" ", "").replace(',', '.').replace('×', '*').replace('x', '*').replace(':', '/')
            val v = Parser(clean).parse()
            if (v.isNaN() || v.isInfinite()) null else v
        } catch (_: Exception) {
            null
        }
    }

    fun format(v: Double): String {
        return if (v == floor(v) && abs(v) < 1e15) {
            v.toLong().toString()
        } else {
            String.format(Locale.US, "%.6f", v).trimEnd('0').trimEnd('.')
        }
    }

    private class Parser(val s: String) {
        var i = 0

        fun parse(): Double {
            val v = expr()
            if (i != s.length) throw IllegalArgumentException("bad")
            return v
        }

        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }

        fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/' || s[i] == '%')) {
                val op = s[i++]
                val r = factor()
                v = when (op) {
                    '*' -> v * r
                    '/' -> v / r
                    else -> v % r
                }
            }
            return v
        }

        fun factor(): Double {
            val b = unary()
            if (i < s.length && s[i] == '^') {
                i++
                return b.pow(factor())
            }
            return b
        }

        fun unary(): Double {
            if (i < s.length && s[i] == '-') {
                i++
                return -unary()
            }
            if (i < s.length && s[i] == '+') {
                i++
                return unary()
            }
            return atom()
        }

        fun atom(): Double {
            if (i < s.length && s[i] == '(') {
                i++
                val v = expr()
                if (i >= s.length || s[i] != ')') throw IllegalArgumentException("paren")
                i++
                return v
            }
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (st == i) throw IllegalArgumentException("num")
            return s.substring(st, i).toDouble()
        }
    }
}
