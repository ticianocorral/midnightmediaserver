package com.mediaserver.tv.nativo

import android.content.Context
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.mediaserver.tv.R
import kotlin.math.roundToInt

/** Cores do design system "12:00 Media Server". */
object Cor {
    const val FUNDO = 0xFF0E0E10.toInt()
    const val FUNDO2 = 0xFF1A1A1D.toInt()
    const val SUPERFICIE = 0xFF212125.toInt()
    const val PAINEL = 0xFF2A2A2E.toInt()
    const val BORDA = 0xFF3B3B40.toInt()
    const val CREME = 0xFFEFE6D0.toInt()
    const val TEXTO = 0xFFF2ECDC.toInt()
    const val TEXTO2 = 0xFFBDB6A8.toInt()
    const val TEXTO3 = 0xFFA8A296.toInt()
    const val TEXTO_LISTA = 0xFFD8D0BD.toInt()
    const val VERMELHO = 0xFFF02828.toInt()
    const val LED = 0xFFFF2A2A.toInt()
    const val LED_APAGADO = 0xFF3D0F12.toInt()
    const val TRILHO = 0xFF3B3B40.toInt()
}

/**
 * Medidas em "pixels de projeto": as telas foram desenhadas em 1280 x 720, e
 * px() converte para a tela real. Assim o app fica igual em 720p, 1080p e 4K.
 */
class Ui(val ctx: Context) {
    val k = ctx.resources.displayMetrics.widthPixels / 1280f
    fun px(v: Number): Int = (v.toFloat() * k).roundToInt()
    fun pxf(v: Number): Float = v.toFloat() * k

    private val fontes = HashMap<Int, Typeface?>()
    fun jost(peso: Int): Typeface? = fontes.getOrPut(peso) {
        val id = when {
            peso >= 700 -> R.font.jost_700
            peso >= 600 -> R.font.jost_600
            peso >= 500 -> R.font.jost_500
            else -> R.font.jost_400
        }
        try { ResourcesCompat.getFont(ctx, id) } catch (e: Exception) { null }
    }

    fun texto(t: CharSequence = "", tam: Number = 20, peso: Int = 400, cor: Int = Cor.TEXTO,
              linhas: Int = 0, altura: Number? = null): TextView = TextView(ctx).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_PX, pxf(tam))
        typeface = jost(peso)
        setTextColor(cor)
        includeFontPadding = false
        val alt = altura?.toFloat() ?: (tam.toFloat() * 1.3f)
        setLineSpacing(pxf(alt) - paint.fontMetrics.let { it.descent - it.ascent }, 1f)
        if (linhas > 0) {
            maxLines = linhas
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    fun caixa(cor: Int, raio: Number = 4, borda: Int? = null, larguraBorda: Number = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(cor)
            cornerRadius = pxf(raio)
            if (borda != null) setStroke(px(larguraBorda), borda)
        }

    /** Anel creme de 4 px no que tem o foco: e o que o controle remoto "aponta". */
    fun anel(raio: Number = 4): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused),
            GradientDrawable().apply {
                setColor(0); cornerRadius = pxf(raio); setStroke(px(4), Cor.CREME)
            })
        addState(intArrayOf(), ColorDrawable(0))
    }

    fun focavel(raio: Number, acao: () -> Unit): FrameLayout = focavel(raio, acao, 3f, 4f)

    /** Quadro focavel: anel creme por fora (offset 3, como no prototipo), clique = OK do controle. */
    fun focavel(raio: Number = 4, acao: (() -> Unit)? = null, afastar: Float = 3f, larg: Float = 4f): FrameLayout = FrameLayout(ctx).apply {
        isFocusable = true
        isClickable = true
        foreground = AnelFora(this@Ui, raio.toFloat(), afastar, larg)
        naoCortar(this)
        if (acao != null) setOnClickListener { acao() }
    }

    fun arredondar(v: View, raio: Number) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) {
                o.setRoundRect(0, 0, view.width, view.height, pxf(raio))
            }
        }
        v.clipToOutline = true
    }

    fun capa(l: Number, a: Number): ImageView = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(Cor.SUPERFICIE)
        layoutParams = FrameLayout.LayoutParams(px(l), px(a))
        arredondar(this, 3)
    }

    /** Botao do controle: primario vermelho ou secundario cinza. */
    fun botao(rotulo: String, primario: Boolean = false, acao: () -> Unit): FrameLayout =
        focavel(4, acao).apply {
            background = caixa(if (primario) Cor.VERMELHO else Cor.PAINEL)
            addView(texto(rotulo, 20, 600, if (primario) 0xFFFFFFFF.toInt() else Cor.TEXTO).apply {
                setPadding(px(22), 0, px(22), 0)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(52)))
        }

    fun linha(gap: Number = 0, vertical: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = vertical
        if (gap.toFloat() > 0) {
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply { setSize(px(gap), 1); setColor(0) }
        }
    }

    fun coluna(gap: Number = 0): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        if (gap.toFloat() > 0) {
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply { setSize(1, px(gap)); setColor(0) }
        }
    }

    fun lp(l: Int = ViewGroup.LayoutParams.WRAP_CONTENT, a: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(l, a)

    fun barra(fracao: Float, largura: Number, altura: Number = 5): FrameLayout = FrameLayout(ctx).apply {
        setBackgroundColor(Cor.TRILHO)
        layoutParams = LinearLayout.LayoutParams(px(largura), px(altura))
        addView(View(ctx).apply { setBackgroundColor(Cor.VERMELHO) },
            FrameLayout.LayoutParams((px(largura) * fracao.coerceIn(0f, 1f)).roundToInt(), px(altura)))
    }

    companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

/** "1h 31min", "43 min". */
fun tempo(seg: Long): String {
    val m = (seg + 59) / 60
    return if (m < 60) "$m min" else "${m / 60}h ${"%02d".format(m % 60)}min"
}

fun falta(pos: Double, dur: Double): String =
    if (dur <= 0) "" else "Faltam " + tempo((dur - pos).toLong().coerceAtLeast(0))

/** Posicao no formato do relogio LED: "0:48:10". */
fun hms(seg: Double): String {
    val s = seg.toLong().coerceAtLeast(0)
    return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}
