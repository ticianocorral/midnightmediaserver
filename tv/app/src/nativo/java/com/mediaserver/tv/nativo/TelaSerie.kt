package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serie: capa e sinopse a esquerda; temporadas numa fileira e os episodios
 * embaixo. Abre na temporada do episodio pedido (ou do proximo nao visto).
 */
class TelaSerie(app: NativoActivity, private val pasta: String, private val episodioInicial: String? = null) : Tela(app) {
    private var dados = JSONObject()
    private var temporada = 0
    private val abas = ui.linha(10)
    private val lista = ui.coluna(10)
    private val rolagem = ScrollView(app).apply { isVerticalScrollBarEnabled = false; isFillViewport = false }
    private val esquerda = ui.coluna(0)
    private var primeira = true

    override val view: View = FrameLayout(app).apply {
        val linha = ui.linha(48, Gravity.TOP).apply { setPadding(ui.px(64), ui.px(48), ui.px(64), 0) }
        linha.addView(esquerda, ui.lp(ui.px(300), Ui.MATCH))
        val direita = ui.coluna(18)
        direita.addView(HorizontalScrollView(app).apply { isHorizontalScrollBarEnabled = false; addView(abas) })
        rolagem.addView(lista.apply { setPadding(ui.px(4), ui.px(4), ui.px(4), ui.px(40)) })
        direita.addView(rolagem, ui.lp(Ui.MATCH, 0).apply { weight = 1f })
        linha.addView(direita, ui.lp(0, Ui.MATCH).apply { weight = 1f })
        addView(linha, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun aoMostrar() = carregar()
    override fun recarregar() = carregar()

    private fun temporadas(): JSONArray = dados.optJSONArray("temporadas") ?: JSONArray()
    private fun eps(t: Int): JSONArray = temporadas().optJSONObject(t)?.optJSONArray("episodios") ?: JSONArray()

    private fun carregar() {
        app.lifecycleScope.launch {
            val r = Rede.get("/api/serie?path=" + Rede.enc(pasta))
            if (app.sessaoCaiu(r)) return@launch
            dados = r.json()
            val focoAntes = app.currentFocus?.tag as? String
            montarEsquerda()
            val alvo = if (primeira) episodioInicial ?: proximoNaoVisto() else focoAntes
            if (primeira) {
                temporada = (0 until temporadas().length()).firstOrNull { t ->
                    (0 until eps(t).length()).any { eps(t).getJSONObject(it).optString("path") == alvo } } ?: 0
            }
            montarAbas()
            montarEpisodios()
            val v = alvo?.let { lista.findViewWithTag<View>(it) } ?: lista.getChildAt(0)?.let { primeiroFoco(it) }
            v?.requestFocus()
            primeira = false
        }
    }

    private fun primeiroFoco(v: View): View? =
        if (v.isFocusable) v else (v as? LinearLayout)?.let { (0 until it.childCount).firstNotNullOfOrNull { i -> primeiroFoco(it.getChildAt(i)) } }

    private fun proximoNaoVisto(): String? {
        for (t in 0 until temporadas().length()) for (i in 0 until eps(t).length()) {
            val e = eps(t).getJSONObject(i)
            if (!e.optBoolean("watched")) return e.optString("path")
        }
        return null
    }

    private fun nome() = dados.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: dados.optString("name")

    private fun montarEsquerda() {
        esquerda.removeAllViews()
        val capa = ui.capa(300, 450)
        Rede.carregar(capa, Rede.capa(pasta, dados.optString("poster").takeIf { it != "null" }))
        esquerda.addView(capa, ui.lp(ui.px(300), ui.px(450)))
        esquerda.addView(ui.texto(nome(), 30, 600, Cor.CREME, 2, 36), ui.lp().apply { topMargin = ui.px(18) })
        var total = 0; var vistos = 0
        for (t in 0 until temporadas().length()) for (i in 0 until eps(t).length()) {
            total++; if (eps(t).getJSONObject(i).optBoolean("watched")) vistos++
        }
        val n = temporadas().length()
        val meta = listOfNotNull(dados.optString("year").takeIf { it.isNotEmpty() && it != "null" },
            if (n == 1) "1 temporada" else "$n temporadas", "$vistos de $total vistos").joinToString("  ·  ")
        esquerda.addView(ui.texto(meta, 17, 500, Cor.TEXTO2, 2), ui.lp().apply { topMargin = ui.px(8) })
        val sinopse = dados.optString("overview").takeIf { it.isNotEmpty() && it != "null" }
        if (sinopse != null) esquerda.addView(ui.texto(sinopse, 16, 400, Cor.TEXTO2, 4, 23), ui.lp().apply { topMargin = ui.px(12) })
    }

    private fun montarAbas() {
        abas.removeAllViews()
        for (t in 0 until temporadas().length()) {
            val sel = t == temporada
            val nomeT = temporadas().getJSONObject(t).optString("nome")
            val vista = (0 until eps(t).length()).all { eps(t).getJSONObject(it).optBoolean("watched") }
            val b = ui.focavel(4) { temporada = t; montarAbas(); montarEpisodios(); abas.getChildAt(t).requestFocus() }.apply {
                background = if (sel) ui.caixa(Cor.PAINEL) else ui.caixa(0, 4, Cor.BORDA, 1)
                tag = "temporada:$t"
                addView(ui.texto(nomeT + if (vista) "  ✓" else "", 18, if (sel) 600 else 500, if (sel) Cor.CREME else Cor.TEXTO2).apply {
                    setPadding(ui.px(16), ui.px(9), ui.px(16), ui.px(9))
                })
            }
            abas.addView(b)
        }
    }

    private fun montarEpisodios() {
        lista.removeAllViews()
        val l = eps(temporada)
        for (i in 0 until l.length()) {
            val e = l.getJSONObject(i)
            val visto = e.optBoolean("watched")
            val pos = e.optDouble("position", 0.0)
            val dur = e.optDouble("duration", 0.0)
            val linha = ui.focavel(4) { tocarDaqui(i) }.apply {
                tag = e.optString("path")
                background = ui.caixa(Cor.FUNDO2, 4)
            }
            val conteudo = ui.linha(20, Gravity.CENTER_VERTICAL).apply { setPadding(ui.px(12), ui.px(12), ui.px(16), ui.px(12)) }
            val quadro = FrameLayout(app)
            val still = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Cor.SUPERFICIE); ui.arredondar(this, 3) }
            // A foto do episodio e um link do TMDB: o app, como o site, nao busca nada fora da rede da casa.
            val arte = listOf("fanart", "poster").map { dados.optString(it) }.firstOrNull { it.isNotEmpty() && it != "null" }
            Rede.carregar(still, Rede.capa(pasta, arte))
            if (visto) still.alpha = 0.5f
            quadro.addView(still, FrameLayout.LayoutParams(ui.px(192), ui.px(108)))
            if (dur > 0 && pos > 0 && !visto) quadro.addView(ui.barra((pos / dur).toFloat(), 192, 5),
                FrameLayout.LayoutParams(ui.px(192), ui.px(5), Gravity.BOTTOM))
            conteudo.addView(quadro, ui.lp(ui.px(192), ui.px(108)))
            val txt = ui.coluna(6)
            val titulo = e.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: e.optString("name")
            txt.addView(ui.linha(12).apply {
                addView(ui.texto("${i + 1}", 20, 600, Cor.TEXTO3))
                addView(ui.texto(titulo, 20, 600, if (visto) Cor.TEXTO2 else Cor.TEXTO, 1))
                if (visto) addView(ui.texto("✓ Visto", 15, 600, Cor.FUNDO).apply {
                    background = ui.caixa(Cor.CREME, 4); setPadding(ui.px(8), ui.px(3), ui.px(8), ui.px(3))
                })
                if (!visto && pos > 5 && dur > 0) addView(ui.texto(falta(pos, dur), 16, 400, Cor.TEXTO2))
            })
            val plot = e.optString("plot").takeIf { it.isNotEmpty() && it != "null" }
            if (plot != null) txt.addView(ui.texto(plot, 16, 400, Cor.TEXTO3, 2, 22))
            conteudo.addView(txt, ui.lp(0, Ui.WRAP).apply { weight = 1f })
            linha.addView(conteudo)
            linha.setOnFocusChangeListener { v, f ->
                v.background = ui.caixa(if (f) Cor.SUPERFICIE else Cor.FUNDO2, 4)
                if (visto) still.alpha = if (f) 1f else 0.5f
            }
            linha.setOnLongClickListener { marcar(e, !visto); true }
            lista.addView(linha, ui.lp(Ui.MATCH, Ui.WRAP))
        }
        lista.addView(ui.linha(14).apply {
            val todos = (0 until l.length()).all { l.getJSONObject(it).optBoolean("watched") }
            addView(ui.botao(if (todos) "Desmarcar a temporada" else "Marcar a temporada como vista") { marcarTemporada(!todos) })
            addView(ui.texto("Segure OK num episódio para marcar só ele.", 15, 400, Cor.TEXTO3))
        }, ui.lp().apply { topMargin = ui.px(14) })
    }

    private fun marcar(e: JSONObject, on: Boolean) {
        app.lifecycleScope.launch {
            Rede.post("/api/watched", JSONObject().put("path", e.optString("path")).put("on", on))
            carregar()
        }
    }

    private fun marcarTemporada(on: Boolean) {
        app.lifecycleScope.launch {
            val l = eps(temporada)
            for (i in 0 until l.length()) Rede.post("/api/watched", JSONObject().put("path", l.getJSONObject(i).optString("path")).put("on", on))
            carregar()
        }
    }

    /** Toca o episodio e deixa os seguintes (inclusive da proxima temporada) na fila. */
    private fun tocarDaqui(i: Int) {
        val todos = ArrayList<Pair<JSONObject, String>>()
        for (t in temporada until temporadas().length()) {
            val l = eps(t)
            for (k in (if (t == temporada) i else 0) until l.length()) todos += l.getJSONObject(k) to temporadas().getJSONObject(t).optString("nome")
            if (todos.size > 7) break
        }
        val capa = dados.optString("poster").takeIf { it.isNotEmpty() && it != "null" }?.let { if (it.contains('/')) it else "$pasta/$it" }
        val midias = todos.take(7).map { (e, nomeT) ->
            val sub = e.optString("subtitle").takeIf { it.isNotEmpty() && it != "null" }
            Midia(e.optString("path"), e.optString("path"),
                e.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: e.optString("name"),
                "${nome()} · $nomeT", sub, capa)
        }
        val primeiro = todos.first().first
        val pos = if (primeiro.optBoolean("watched")) 0L else primeiro.optDouble("position", 0.0).toLong()
        app.lifecycleScope.launch { tocar(app, midias, pos) }
    }

}
