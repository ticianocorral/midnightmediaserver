package com.mediaserver.tv.nativo

import android.annotation.SuppressLint
import android.view.View
import android.widget.FrameLayout

/**
 * Centraliza um conteudo e garante que ele cabe na tela: muitas TVs ampliam a
 * imagem e escondem as bordas (overscan), entao o conteudo fica dentro de uma
 * area segura (5% de cada lado) e, se ainda for maior que ela, encolhe por
 * inteiro em vez de ser cortado.
 */
@SuppressLint("ViewConstructor")
class Ajustar(ui: Ui, private val conteudo: View) : FrameLayout(ui.ctx) {
    init {
        clipChildren = false
        addView(conteudo, LayoutParams(Ui.WRAP, Ui.WRAP))
    }

    override fun onMeasure(w: Int, h: Int) {
        val largura = MeasureSpec.getSize(w)
        val altura = MeasureSpec.getSize(h)
        val livre = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        conteudo.measure(livre, livre)
        setMeasuredDimension(largura, altura)
    }

    override fun onLayout(mudou: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val largura = r - l
        val altura = b - t
        val cw = conteudo.measuredWidth
        val ch = conteudo.measuredHeight
        val x = (largura - cw) / 2
        val y = (altura - ch) / 2
        conteudo.layout(x, y, x + cw, y + ch)
        val escala = minOf(1f, largura * 0.9f / maxOf(cw, 1), altura * 0.9f / maxOf(ch, 1))
        conteudo.pivotX = cw / 2f
        conteudo.pivotY = ch / 2f
        conteudo.scaleX = escala
        conteudo.scaleY = escala
    }
}
