package com.mediaserver.tv.nativo

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Um titulo numa fileira ou grade: capa, selo de visto e progresso. */
class Item(
    val path: String,
    val titulo: String,
    val capa: String?,
    val tipo: String,               // "filme", "serie", "episodio", "solto"
    val visto: Boolean = false,
    val pos: Double = 0.0,
    val dur: Double = 0.0,
    val sub: String = "",
    val seriePath: String = "",
)

/**
 * Capa focavel com o nome embaixo. Visto: capa apagada (acende com o foco) e o
 * selo "Visto"; em andamento: a barra vermelha no pe da capa.
 */
/** `soNoFoco`: o nome so aparece no item com foco (grade do prototipo, que reserva o espaco). */
fun cartao(ui: Ui, it: Item, largura: Number, altura: Number, soNoFoco: Boolean = false, acao: () -> Unit): LinearLayout {
    val capa = ui.capa(largura, altura)
    Rede.carregar(capa, it.capa)
    val quadro = ui.focavel(4, acao).apply {
        tag = it.path
        contentDescription = it.titulo + if (it.visto) ", visto" else ""
        addView(capa)
        if (it.visto) {
            capa.alpha = 0.5f
            addView(ui.texto("✓ Visto", 15, 600, Cor.FUNDO).apply {
                background = ui.caixa(Cor.CREME, 4)
                setPadding(ui.px(8), ui.px(3), ui.px(8), ui.px(3))
            }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.TOP).apply {
                setMargins(0, ui.px(8), ui.px(8), 0)
            })
        }
        if (it.dur > 0 && it.pos > 0 && !it.visto) {
            addView(ui.barra((it.pos / it.dur).toFloat(), largura, 6),
                FrameLayout.LayoutParams(ui.px(largura), ui.px(6), Gravity.BOTTOM))
        }
    }
    val nome = if (soNoFoco) ui.texto(it.titulo, 18, 400, Cor.TEXTO_LISTA, 2, 23).apply { maxWidth = ui.px(largura); visibility = View.INVISIBLE }
               else ui.texto(it.titulo, 17, 500, Cor.TEXTO2, 1).apply { maxWidth = ui.px(largura) }
    val sub = if (it.sub.isNotEmpty()) ui.texto(it.sub, 15, 400, Cor.TEXTO3, 1).apply { maxWidth = ui.px(largura) } else null
    quadro.setOnFocusChangeListener { _, f ->
        if (it.visto) capa.alpha = if (f) 1f else 0.5f
        if (soNoFoco) nome.visibility = if (f) View.VISIBLE else View.INVISIBLE
        else nome.setTextColor(if (f) Cor.CREME else Cor.TEXTO2)
    }
    return ui.coluna(0).apply {
        addView(quadro, ui.lp(ui.px(largura), ui.px(altura)))
        addView(nome, if (soNoFoco) ui.lp(ui.px(largura), ui.px(56)).apply { topMargin = ui.px(10) } else ui.lp().apply { topMargin = ui.px(8) })
        if (sub != null) addView(sub, ui.lp().apply { topMargin = ui.px(2) })
    }
}

fun tituloSecao(ui: Ui, t: String, extra: String = ""): View = ui.linha(14, Gravity.BOTTOM).apply {
    addView(ui.texto(t, 22, 600, Cor.CREME))
    if (extra.isNotEmpty()) addView(ui.texto(extra, 17, 400, Cor.TEXTO3))
}

