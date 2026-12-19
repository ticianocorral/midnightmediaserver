package com.mediaserver.tv.nativo

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View

/**
 * Relogio de LED de 7 segmentos, o mesmo desenho do site: cada digito tem 6 x 11
 * unidades, segmentos acesos em vermelho e apagados em vinho. Os dois-pontos
 * podem piscar, como num relogio de verdade (meio segundo aceso, meio apagado).
 */
@SuppressLint("ViewConstructor")
class Led(private val ui: Ui, private val altura: Number) : View(ui.ctx) {
    var texto: String = "0:00:00"
        set(v) { field = v; requestLayout(); invalidate() }
    var piscar = false
        set(v) { field = v; if (v) agendar() }

    private val aceso = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.LED }
    private val apagado = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.LED_APAGADO }
    private var pontosAcesos = true
    private val relogio = Handler(Looper.getMainLooper())
    private val pisca = object : Runnable {
        override fun run() {
            pontosAcesos = !pontosAcesos
            invalidate()
            relogio.postDelayed(this, 500)
        }
    }

    private fun agendar() {
        relogio.removeCallbacks(pisca)
        if (piscar && isAttachedToWindow) relogio.postDelayed(pisca, 500)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); agendar() }
    override fun onDetachedFromWindow() { relogio.removeCallbacks(pisca); super.onDetachedFromWindow() }

    private fun unidades(): Float = texto.sumOf { if (it == ':') 2.6 else 7.4 }.toFloat() - 1.4f

    override fun onMeasure(w: Int, h: Int) {
        val e = ui.pxf(altura) / 11f
        setMeasuredDimension((unidades() * e).toInt() + 1, ui.px(altura))
    }

    override fun onDraw(c: Canvas) {
        val e = height / 11f
        var x = 0f
        for (ch in texto) {
            if (ch == ':') {
                val p = if (!piscar || pontosAcesos) aceso else apagado
                c.drawRect(x * e, 3 * e, (x + 1.2f) * e, 4.2f * e, p)
                c.drawRect(x * e, 7 * e, (x + 1.2f) * e, 8.2f * e, p)
                x += 2.6f
                continue
            }
            desenharDigito(c, ch, x, 0f, e, aceso, apagado)
            x += 7.4f
        }
    }

    companion object {
        val SEG = mapOf(' ' to "", '0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd",
            '4' to "fgbc", '5' to "afgcd", '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcdfg")
        private val PO = mapOf('a' to floatArrayOf(1f, 0f, 4f, 1f), 'b' to floatArrayOf(5f, 1f, 1f, 4f),
            'c' to floatArrayOf(5f, 6f, 1f, 4f), 'd' to floatArrayOf(1f, 10f, 4f, 1f),
            'e' to floatArrayOf(0f, 6f, 1f, 4f), 'f' to floatArrayOf(0f, 1f, 1f, 4f), 'g' to floatArrayOf(1f, 5f, 4f, 1f))

        fun desenharDigito(c: Canvas, ch: Char, x: Float, y: Float, e: Float, on: Paint, off: Paint) {
            val acesos = SEG[ch] ?: ""
            for ((k, p) in PO) {
                val r = 0.4f * e
                c.drawRoundRect((x + p[0]) * e, y + p[1] * e, (x + p[0] + p[2]) * e, y + (p[1] + p[3]) * e,
                    r, r, if (k in acesos) on else off)
            }
        }
    }
}

/**
 * A marca: "12:00" piscando como um videocassete sem hora acertada, com AM e
 * MEDIA SERVER ao lado. Mesmas proporcoes do static/wordmark.svg (130 x 25).
 */
@SuppressLint("ViewConstructor")
class Logo(private val ui: Ui, private val altura: Number) : View(ui.ctx) {
    private val aceso = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.LED }
    private val apagado = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.LED_APAGADO }
    private val letra = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.TEXTO; typeface = ui.jost(700) }
    private val am = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Cor.LED; typeface = ui.jost(700) }
    private var pontos = true
    private val relogio = Handler(Looper.getMainLooper())
    private val pisca = object : Runnable {
        override fun run() { pontos = !pontos; invalidate(); relogio.postDelayed(this, 500) }
    }

    init { contentDescription = "Midnight Media Server" }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); relogio.postDelayed(pisca, 500) }
    override fun onDetachedFromWindow() { relogio.removeCallbacks(pisca); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) {
        val a = ui.px(altura)
        setMeasuredDimension(a * 130 / 25, a)
    }

    override fun onDraw(c: Canvas) {
        val u = height / 25f
        val e = 2.1f * u
        for ((x, ch) in listOf(0f to '1', 14f to '2', 34f to '0', 48f to '0')) {
            Led.desenharDigito(c, ch, x * u / e, 1 * u, e, aceso, apagado)
        }
        val p = if (pontos) aceso else apagado
        c.drawRect(29 * u, 8.2f * u, 32 * u, 11.2f * u, p)
        c.drawRect(29 * u, 14.8f * u, 32 * u, 17.8f * u, p)
        am.textSize = 5.2f * u
        c.drawText("AM", 62 * u, 24 * u, am)
        letra.textSize = 11 * u
        for ((t, y) in listOf("MEDIA" to 11.2f, "SERVER" to 23.6f)) {
            // Mesma largura das duas palavras (textLength=55 no SVG): espaco entre letras.
            letra.letterSpacing = 0f
            val sobra = 55 * u - letra.measureText(t)
            letra.letterSpacing = sobra / (t.length - 1) / letra.textSize
            c.drawText(t, 74 * u, y * u, letra)
        }
    }
}
