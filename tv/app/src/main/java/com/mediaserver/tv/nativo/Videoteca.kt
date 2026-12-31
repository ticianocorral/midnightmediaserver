package com.mediaserver.tv.nativo

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * O anel de foco do prototipo: `outline: 4px solid #efe6d0; outline-offset: 3px`.
 * Fica POR FORA do elemento, sem cobrir a capa. Para aparecer, os pais ate a
 * rolagem mais proxima nao podem cortar os filhos (ver `naoCortar`).
 */
class AnelFora(private val ui: Ui, private val raio: Float, private val afastar: Float, larg: Float = 4f) : Drawable() {
    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ui.pxf(larg); color = Cor.CREME }
    private val meio = ui.pxf(afastar) + ui.pxf(larg) / 2
    private var focado = false
    override fun isStateful() = true
    override fun onStateChange(s: IntArray): Boolean {
        val f = s.contains(android.R.attr.state_focused)
        if (f == focado) return false
        focado = f; invalidateSelf(); return true
    }
    override fun draw(c: Canvas) {
        if (!focado) return
        val b = bounds
        val r = RectF(b.left - meio, b.top - meio, b.right + meio, b.bottom + meio)
        val k = ui.pxf(raio) + meio
        c.drawRoundRect(r, k, k, tinta)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Deixa o anel de `v` passar dos limites dos pais, ate a rolagem que o contem. */
fun naoCortar(v: View) {
    v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(x: View) {
            var p = x.parent
            while (p is ViewGroup) {
                if (p is ScrollView || p is HorizontalScrollView) { p.clipToPadding = false; break }
                p.clipChildren = false
                p.clipToPadding = false
                p = p.parent
            }
        }
        override fun onViewDetachedFromWindow(x: View) {}
    })
}

/** Estilos de botao do prototipo (PRI, SEC, assistido; PP/PS sao os pequenos). */
enum class Estilo(val fundo: Int, val texto: Int) {
    PRI(Cor.VERMELHO, 0xFFFFFFFF.toInt()),
    SEC(Cor.BORDA, Cor.TEXTO),
    CREME(Cor.CREME, Cor.FUNDO),
    CINZA(Cor.SUPERFICIE, Cor.TEXTO),
}

/**
 * Botao com icone. Grande: 54 de altura, padding 22, texto 20/600, icone 22 e a
 * sombra de 3 px. Pequeno (PP/PS): 40, padding 15, texto 17, icone 18, sem sombra.
 */
fun Ui.botaoV(rotulo: String, icone: String?, estilo: Estilo, pequeno: Boolean = false, acao: () -> Unit): FrameLayout =
    focavel(4, acao).apply {
        val alt = if (pequeno) 40 else 54
        background = if (pequeno) caixa(estilo.fundo, 4) else android.graphics.drawable.LayerDrawable(arrayOf(
            caixa(0xA6000000.toInt(), 4), caixa(estilo.fundo, 4))).apply { setLayerInset(1, 0, 0, 0, px(3)); setLayerInset(0, 0, px(3), 0, 0) }
        val l = linha(if (pequeno) 8 else 10).apply {
            setPadding(px(if (pequeno) 15 else 22), 0, px(if (pequeno) 15 else 22), 0)
            if (icone != null) addView(Icone(this@botaoV, icone, if (pequeno) 18 else 22, estilo.texto, pxf(2f * (if (pequeno) 18 else 22) / 24)))
            addView(texto(rotulo, if (pequeno) 17 else 20, 600, estilo.texto, 1))
        }
        addView(l, FrameLayout.LayoutParams(Ui.WRAP, px(alt)))
        if (!pequeno) setPadding(0, 0, 0, px(3))
        contentDescription = rotulo
    }

/** Botao de texto simples, como os de "Ja assisti" e "Remover" (46, padding 18, 18/500, #212125). */
fun Ui.botaoTexto(rotulo: String, alt: Number = 46, acao: () -> Unit) = focavel(4, acao).apply {
    background = caixa(Cor.SUPERFICIE, 4)
    addView(texto(rotulo, 18, 500, Cor.TEXTO, 1).apply { gravity = Gravity.CENTER; setPadding(px(18), 0, px(18), 0) },
        FrameLayout.LayoutParams(Ui.WRAP, px(alt)))
}

/** `chip(on)`: 42 de altura, padding 16, 19; ligado creme com texto escuro. */
fun Ui.chip(rotulo: String, ligado: Boolean, acao: () -> Unit) = focavel(4, acao).apply {
    background = caixa(if (ligado) Cor.CREME else Cor.SUPERFICIE, 4)
    addView(texto(rotulo, 19, if (ligado) 600 else 500, if (ligado) Cor.FUNDO else Cor.TEXTO_LISTA, 1).apply {
        gravity = Gravity.CENTER; setPadding(px(16), 0, px(16), 0)
    }, FrameLayout.LayoutParams(Ui.WRAP, px(42)))
}

/** Selo no canto da capa: "Visto" creme com o check, ou "3 de 26" escuro. */
fun Ui.selo(t: Titulo): View? = when {
    t.visto -> linha(5).apply {
        background = caixa(Cor.CREME, 4)
        setPadding(px(8), px(2), px(8), px(2))
        addView(Icone(this@selo, Icone.OK, 14, Cor.FUNDO, pxf(3.5f * 14 / 24)))
        addView(texto("Visto", 15, 600, Cor.FUNDO, 1, 20))
    }
    t.parcial.isNotEmpty() -> texto(t.parcial, 15, 600, Cor.CREME, 1, 20).apply {
        background = caixa(Cor.FUNDO, 4)
        setPadding(px(8), px(2), px(8), px(2))
    }
    else -> null
}

/** Capa com selo e barra de progresso; vista fica apagada ate ganhar o foco. */
class CapaV(val ui: Ui, val t: Titulo, l: Number, a: Number, barra: Boolean = true) : FrameLayout(ui.ctx) {
    val img = ui.capa(l, a)
    private val barraV: View?
    init {
        Rede.carregar(img, t.capa)
        addView(img, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (t.visto) img.alpha = 0.5f
        ui.selo(t)?.let { addView(it, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.TOP).apply { setMargins(0, ui.px(8), ui.px(8), 0) }) }
        barraV = if (barra && t.emAndamento) BarraV(ui, (t.pos / t.dur).toFloat(), Cor.TRILHO).also {
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, ui.px(6), Gravity.BOTTOM))
        } else null
        ui.arredondar(this, 3)
    }
    fun foco(f: Boolean) { if (t.visto) img.alpha = if (f) 1f else 0.5f }
    fun mostrarBarra(m: Boolean) { barraV?.visibility = if (m) VISIBLE else GONE }
}

/** Barra de progresso que estica na largura que tiver. */
class BarraV(ui: Ui, var fracao: Float, trilho: Int) : View(ui.ctx) {
    private val v = Paint().apply { color = Cor.VERMELHO }
    private val f = Paint().apply { color = trilho }
    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), f)
        c.drawRect(0f, 0f, width * fracao.coerceIn(0f, 1f), height.toFloat(), v)
    }
}

/** Linha de lista (.lin): sem anel; com foco o fundo fica creme e tudo dentro escuro. */
fun Ui.linhaLista(fundo: Int = 0, acao: () -> Unit): LinearLayout = linha(0).apply {
    isFocusable = true
    isClickable = true
    setOnClickListener { acao() }
    background = if (fundo != 0) caixa(fundo, 4) else null
}

fun Ui.pintarLista(linha: ViewGroup, fundo: Int = 0) {
    val textos = ArrayList<Pair<TextView, Int>>()
    val icones = ArrayList<Pair<Icone, Int>>()
    fun juntar(v: View) {
        when (v) {
            is TextView -> textos += v to v.currentTextColor
            is Icone -> icones += v to v.cor
            is ViewGroup -> for (k in 0 until v.childCount) juntar(v.getChildAt(k))
        }
    }
    juntar(linha)
    linha.setOnFocusChangeListener { v, f ->
        v.background = if (f) caixa(Cor.CREME, 4) else if (fundo != 0) caixa(fundo, 4) else null
        textos.forEach { (t, c) -> t.setTextColor(if (f) Cor.FUNDO else c) }
        icones.forEach { (i, c) -> i.cor = if (f) Cor.FUNDO else c }
    }
}

/** h2 das secoes: 22/26 600 creme. */
fun Ui.h2(t: String) = texto(t, 22, 600, Cor.CREME, 1, 26)

/** Rolagem vertical sem barra, que nao corta o anel no topo/rodape. */
fun Ui.rolagemV(v: View, topo: Number = 0, base: Number = 48) = ScrollView(ctx).apply {
    isVerticalScrollBarEnabled = false
    isFillViewport = false
    clipToPadding = false
    isFocusable = false
    setPadding(0, px(topo), 0, px(base))
    addView(v)
}

/** Grade de N colunas iguais com espaco fixo (o `grid` do prototipo). */
fun Ui.grade(colunas: Int, gapX: Number, gapY: Number, itens: List<View>, largura: Int): LinearLayout {
    val col = coluna(0)
    val w = (largura - px(gapX) * (colunas - 1)) / colunas
    for (i in itens.indices step colunas) {
        val l = linha(0, Gravity.TOP)
        for (k in i until minOf(i + colunas, itens.size)) {
            l.addView(itens[k], lp(w, Ui.WRAP).apply { if (k > i) leftMargin = px(gapX) })
        }
        col.addView(l, lp(Ui.MATCH, Ui.WRAP).apply { if (i > 0) topMargin = px(gapY) })
    }
    return col
}

/** Os icones do prototipo (SVG 24 x 24). */
object IC {
    const val PLAY = Icone.PLAY
    const val OK = Icone.OK
    const val LISTA = "M4 6h16M4 12h16M4 18h10"
    const val CASA = "M4 11l8-7 8 7v9H4z"
    const val VOLTA = "M4 5v6h6M5 11a8 8 0 1 1-1 5"
    const val COL = "M3 7h14v14H3zM7 3h14v14"
}
