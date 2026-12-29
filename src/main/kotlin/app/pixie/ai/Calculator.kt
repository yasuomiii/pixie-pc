package app.pixie.ai

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Kleiner, sicherer Rechner (kein eval): + - * / ^ % Klammern, Funktionen, pi, e. */
object Calculator {
    class CalcError(msg: String) : Exception(msg)

    fun evaluate(input: String): Double {
        val p = Parser(normalize(input))
        val v = p.parseExpression()
        p.expectEnd()
        if (v.isNaN() || v.isInfinite()) throw CalcError("Das Ergebnis ist nicht definiert")
        return v
    }

    fun format(v: Double, decimalComma: Boolean = false): String {
        val s = if (v == floor(v) && abs(v) < 1e15) v.toLong().toString() else {
            var t = String.format(java.util.Locale.ROOT, "%.10g", v)
            if (t.contains('e') || abs(v) >= 1e12 || abs(v) < 1e-6) {
                t = String.format(java.util.Locale.ROOT, "%.9e", v).replace(Regex("0+e"), "e").replace(".e", "e")
                t
            } else {
                var f = String.format(java.util.Locale.ROOT, "%.10f", v)
                f = f.trimEnd('0').trimEnd('.')
                f
            }
        }
        return if (decimalComma) s.replace('.', ',') else s
    }

    private fun normalize(raw: String): String {
        var s = raw.trim().lowercase().replace("×", "*").replace("÷", "/").replace("−", "-").replace(" ", "")
        // Deutsche Schreibweise: 1.000,5 oder 3,5
        if (s.contains(',')) s = if (s.contains('.') && s.lastIndexOf(',') > s.lastIndexOf('.')) s.replace(".", "").replace(',', '.') else s.replace(',', '.')
        return s
    }

    private class Parser(val s: String) {
        var i = 0
        fun peek(): Char? = if (i < s.length) s[i] else null
        fun expectEnd() { if (i < s.length) throw CalcError("Unerwartetes Zeichen „${s[i]}“") }

        fun parseExpression(): Double {
            var v = parseTerm()
            while (true) {
                when (peek()) {
                    '+' -> { i++; v += parseTerm() }
                    '-' -> { i++; v -= parseTerm() }
                    else -> return v
                }
            }
        }

        fun parseTerm(): Double {
            var v = parseUnary()
            while (true) {
                val c = peek()
                when {
                    c == '*' -> { i++; v *= parseUnary() }
                    c == '/' -> { i++; val d = parseUnary(); if (d == 0.0) throw CalcError("Durch null teilen geht nicht"); v /= d }
                    c != null && (c == '(' || c.isLetter()) -> v *= parseUnary() // 2(3), 2pi
                    else -> return v
                }
            }
        }

        fun parseUnary(): Double {
            if (peek() == '-') { i++; return -parseUnary() }
            if (peek() == '+') { i++; return parseUnary() }
            return parsePower()
        }

        fun parsePower(): Double {
            val base = parsePostfix()
            if (peek() == '^') { i++; return base.pow(parseUnary()) }
            return base
        }

        fun parsePostfix(): Double {
            var v = parsePrimary()
            while (peek() == '%') { i++; v /= 100.0 }
            while (peek() == '!') { i++; v = factorial(v) }
            return v
        }

        fun factorial(v: Double): Double {
            if (v < 0 || v != floor(v) || v > 170) throw CalcError("Fakultät nur für ganze Zahlen von 0 bis 170")
            var r = 1.0
            for (k in 2..v.toInt()) r *= k
            return r
        }

        fun parsePrimary(): Double {
            val c = peek() ?: throw CalcError("Der Ausdruck ist unvollständig")
            if (c == '(') {
                i++
                val v = parseExpression()
                if (peek() != ')') throw CalcError("Klammer nicht geschlossen")
                i++
                return v
            }
            if (c.isDigit() || c == '.') {
                val start = i
                while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                if (i < s.length && s[i] == 'e' && i + 1 < s.length && (s[i + 1].isDigit() || s[i + 1] == '-' || s[i + 1] == '+')) {
                    i++; if (s[i] == '-' || s[i] == '+') i++
                    while (i < s.length && s[i].isDigit()) i++
                }
                return s.substring(start, i).toDoubleOrNull() ?: throw CalcError("Zahl nicht lesbar")
            }
            if (c.isLetter()) {
                val start = i
                while (i < s.length && s[i].isLetter()) i++
                val name = s.substring(start, i)
                if (name == "pi" || name == "π") return Math.PI
                if (name == "e") return Math.E
                if (peek() != '(') throw CalcError("Unbekannt: $name")
                i++
                val arg = parseExpression()
                if (peek() == ',' ) throw CalcError("Nur ein Wert pro Funktion")
                if (peek() != ')') throw CalcError("Klammer nicht geschlossen")
                i++
                return when (name) {
                    "sqrt", "wurzel" -> if (arg < 0) throw CalcError("Wurzel aus negativer Zahl") else sqrt(arg)
                    "cbrt" -> cbrt(arg)
                    "sin" -> sin(Math.toRadians(arg))
                    "cos" -> cos(Math.toRadians(arg))
                    "tan" -> tan(Math.toRadians(arg))
                    "asin" -> Math.toDegrees(asin(arg))
                    "acos" -> Math.toDegrees(acos(arg))
                    "atan" -> Math.toDegrees(atan(arg))
                    "ln" -> ln(arg)
                    "log" -> log10(arg)
                    "exp" -> exp(arg)
                    "abs" -> abs(arg)
                    "round" -> round(arg)
                    "floor" -> floor(arg)
                    "ceil" -> ceil(arg)
                    else -> throw CalcError("Unbekannte Funktion: $name")
                }
            }
            throw CalcError("Unerwartetes Zeichen „$c“")
        }
    }
}
