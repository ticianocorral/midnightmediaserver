package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Serie, como no prototipo (prancha VEpisodios): capa pequena e dados no topo,
 * "Continuar T1 E3" e "Marcar temporada como vista", temporadas numa coluna a
 * esquerda e os episodios numa lista limpa. A linha com foco fica creme.
 */
class TelaSerie(app: NativoActivity, private val pasta: String, private val episodioInicial: String? = null,
                private var tocarJa: Boolean = false) : Tela(app) {
    private var dados = JSONObject()
    private var temporada = 0
    private var primeira = true
    private val corpo = FrameLayout(app)
    private var primeiroEp: View? = null

    override val view: View = corpo

    override fun aoMostrar() = carregar()
    override fun recarregar() = carregar()

    private fun temporadas(): JSONArray = dados.optJSONArray("temporadas") ?: JSONArray()
    private fun eps(t: Int): JSONArray = temporadas().optJSONObject(t)?.optJSONArray("episodios") ?: JSONArray()
    private fun ep(t: Int, i: Int): JSONObject = eps(t).getJSONObject(i)
    private fun texto(o: JSONObject, k: String) = o.optString(k).takeIf { it.isNotEmpty() && it != "null" }

    /** Numero da temporada ("Temporada 3" -> 3), ou a posicao dela. */
    private fun numT(t: Int) = Regex("\\d+").find(temporadas().getJSONObject(t).optString("nome"))?.value?.toIntOrNull() ?: (t + 1)

    /** Numero do episodio pelo titulo do servidor ("E05 · Nome") ou pelo arquivo (S01E05), senao a posicao. */
    private fun numE(t: Int, i: Int): Int {
        val e = ep(t, i)
        return Regex("^E(\\d+)").find(e.optString("title"))?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("[Ee](\\d{1,3})").find(e.optString("name"))?.groupValues?.get(1)?.toIntOrNull()
            ?: (i + 1)
    }

    private fun tituloEp(e: JSONObject) =
        (texto(e, "title") ?: e.optString("name")).replace(Regex("^E\\d+ · "), "")

    private fun emAndamento(e: JSONObject) = !e.optBoolean("watched") && e.optDouble("position", 0.0) > 5

    /** O episodio que o botao principal toca: o em andamento, senao o primeiro nao visto. */
    private fun alvo(): Pair<Int, Int>? {
        for (t in 0 until temporadas().length()) for (i in 0 until eps(t).length()) if (emAndamento(ep(t, i))) return t to i
        for (t in 0 until temporadas().length()) for (i in 0 until eps(t).length()) if (!ep(t, i).optBoolean("watched")) return t to i
        return if (temporadas().length() > 0 && eps(0).length() > 0) 0 to 0 else null
    }

    private fun carregar() {
        app.lifecycleScope.launch {
            val r = Rede.get("/api/serie?path=" + Rede.enc(pasta))
            if (app.sessaoCaiu(r)) return@launch
            dados = r.json()
            val focoAntes = app.currentFocus?.tag as? String
            if (primeira) {
                val inicial = episodioInicial?.let { p ->
                    (0 until temporadas().length()).firstNotNullOfOrNull { t ->
                        (0 until eps(t).length()).firstOrNull { ep(t, it).optString("path") == p }?.let { t to it } }
                } ?: alvo()
                temporada = inicial?.first ?: 0
            }
            montar()
            val foco = if (primeira) {
                val a = episodioInicial ?: alvo()?.takeIf { it.first == temporada }?.let { ep(it.first, it.second).optString("path") }
                a?.let { corpo.findViewWithTag<View>(it) } ?: primeiroEp
            } else focoAntes?.let { corpo.findViewWithTag<View>(it) }
            (foco ?: corpo.findViewWithTag<View>("s-play"))?.requestFocus()
            primeira = false
            if (tocarJa) {
                tocarJa = false
                val p = episodioInicial
                (0 until temporadas().length()).firstNotNullOfOrNull { t ->
                    (0 until eps(t).length()).firstOrNull { ep(t, it).optString("path") == p }?.let { t to it } }
                    ?.let { (t, i) -> tocarDaqui(t, i) }
            }
        }
    }

    private fun montar() {
        corpo.removeAllViews()
        val col = ui.coluna(0).apply { setPadding(ui.px(72), ui.px(48), ui.px(56), 0) }

        // Topo: capa 150 x 226 e os dados ao lado.
        val topo = ui.linha(32, Gravity.TOP)
        val capa = ui.capa(150, 226)
        Rede.carregar(capa, Rede.capa(pasta, texto(dados, "poster")))
        topo.addView(capa, ui.lp(ui.px(150), ui.px(226)))
        val txt = ui.coluna(0)
        val nome = texto(dados, "title") ?: dados.optString("name")
        txt.addView(ui.texto(nome, 44, 600, Cor.CREME, 2, 48), ui.lp())
        val n = temporadas().length()
        val sub = listOfNotNull(texto(dados, "year"),
            if (n > 1) "$n temporadas" else "temporada ${if (n == 1) numT(0) else 1} com ${eps(0).length()} episódios").joinToString(", ")
        txt.addView(ui.texto(sub, 20, 400, Cor.TEXTO2, 1, 26), ui.lp().apply { topMargin = ui.px(8) })
        texto(dados, "overview")?.let {
            txt.addView(ui.texto(it, 20, 400, Cor.TEXTO, 3, 29).apply { maxWidth = ui.px(900) }, ui.lp().apply { topMargin = ui.px(14) })
        }
        topo.addView(txt, ui.lp(0, Ui.WRAP).apply { weight = 1f })
        col.addView(topo, ui.lp(Ui.MATCH, ui.px(226)))

        // Acoes: tocar e marcar a temporada, com a contagem ao lado.
        val l = eps(temporada)
        val vistos = (0 until l.length()).count { ep(temporada, it).optBoolean("watched") }
        val tudo = l.length() > 0 && vistos == l.length()
        val acoes = ui.linha(14)
        alvo()?.let { (t, i) ->
            val rot = (if (emAndamento(ep(t, i))) "Continuar T" else "Assistir T") + numT(t) + " E" + numE(t, i)
            acoes.addView(botao(rot, Icone.PLAY, true) { tocarDaqui(t, i) }.apply { tag = "s-play" })
        }
        acoes.addView(botao(if (tudo) "Desmarcar temporada" else "Marcar temporada como vista", Icone.OK, false) { marcarTemporada(!tudo) }
            .apply { tag = "s-vis" })
        val conta = when {
            tudo -> "Temporada ${numT(temporada)} vista"
            vistos > 0 -> "$vistos de ${l.length()} episódios vistos"
            else -> ""
        }
        if (conta.isNotEmpty()) acoes.addView(ui.texto(conta, 18, 400, Cor.TEXTO2), ui.lp().apply { leftMargin = ui.px(8) })
        col.addView(acoes, ui.lp().apply { topMargin = ui.px(18) })

        // Temporadas a esquerda (quando ha mais de uma) e episodios.
        val baixo = ui.linha(32, Gravity.TOP)
        var temporadaSel: View? = null
        if (n > 1) {
            val lista = ui.coluna(4)
            for (t in 0 until n) {
                val c = (0 until eps(t).length()).count { ep(t, it).optBoolean("watched") }
                val total = eps(t).length()
                val sel = t == temporada
                val linha = linhaFocavel(if (sel) Cor.PAINEL else 0, ui.px(50), 16).apply { tag = "temp:$t" }
                val nomeT = ui.texto("Temporada ${numT(t)}", 21, if (sel) 600 else 400, if (sel) Cor.CREME else Cor.TEXTO_LISTA)
                linha.addView(nomeT, ui.lp(0, Ui.WRAP).apply { weight = 1f })
                if (c == total && total > 0) linha.addView(Icone(ui, Icone.OK, 18, Cor.TEXTO2, ui.pxf(3.5f / 24 * 18)))
                else linha.addView(ui.texto(if (c > 0) "$c de $total" else "$total", 17, 400, Cor.TEXTO2))
                pintarNoFoco(linha, if (sel) Cor.PAINEL else 0)
                linha.setOnClickListener { temporada = t; montar(); corpo.findViewWithTag<View>("temp:$t")?.requestFocus() }
                if (sel) temporadaSel = linha
                lista.addView(linha, ui.lp(Ui.MATCH, ui.px(50)))
            }
            baixo.addView(rolagem(lista), ui.lp(ui.px(248), Ui.MATCH))
        }
        val listaEps = ui.coluna(0)
        var inicialEp: View? = null
        for (i in 0 until l.length()) {
            val e = ep(temporada, i)
            val visto = e.optBoolean("watched")
            val andando = emAndamento(e)
            val linha = linhaFocavel(0, ui.px(64), 20).apply { tag = e.optString("path") }
            linha.addView(ui.texto(numE(temporada, i).toString(), 22, 400, Cor.TEXTO2), ui.lp(ui.px(34), Ui.WRAP))
            val meio = ui.coluna(0)
            meio.addView(ui.texto(tituloEp(e), 22, 500, if (visto) Cor.TEXTO3 else Cor.TEXTO, 1, 28), ui.lp(Ui.MATCH, Ui.WRAP))
            texto(e, "plot")?.let { meio.addView(ui.texto(it, 18, 400, Cor.TEXTO2, 1, 24), ui.lp(Ui.MATCH, Ui.WRAP)) }
            linha.addView(meio, ui.lp(0, Ui.WRAP).apply { weight = 1f; leftMargin = ui.px(18) })
            if (andando && e.optDouble("duration", 0.0) > 0) {
                linha.addView(ui.barra((e.optDouble("position") / e.optDouble("duration")).toFloat(), 110, 5),
                    ui.lp(ui.px(110), ui.px(5)).apply { leftMargin = ui.px(18) })
            }
            val info = ui.linha(7)
            if (visto) info.addView(Icone(ui, Icone.OK, 18, Cor.TEXTO2, ui.pxf(3.5f / 24 * 18)))
            val infoT = when {
                andando -> falta(e.optDouble("position"), e.optDouble("duration"))
                visto -> "Visto"
                else -> ""
            }
            if (infoT.isNotEmpty()) info.addView(ui.texto(infoT, 18, 400, Cor.TEXTO2))
            linha.addView(info, ui.lp().apply { leftMargin = ui.px(18) })
            pintarNoFoco(linha, 0)
            linha.setOnClickListener { tocarDaqui(temporada, i) }
            linha.setOnLongClickListener { marcar(e, !visto); true }
            linha.contentDescription = "Episódio ${numE(temporada, i)}, ${tituloEp(e)}" + if (visto) ", visto" else if (andando) ", $infoT" else ""
            if (i == 0) { inicialEp = linha; primeiroEp = linha }
            listaEps.addView(linha, ui.lp(Ui.MATCH, Ui.WRAP))
        }
        baixo.addView(rolagem(listaEps), ui.lp(0, Ui.MATCH).apply { weight = 1f })
        col.addView(baixo, ui.lp(Ui.MATCH, 0).apply { weight = 1f; topMargin = ui.px(26) })
        corpo.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        // Setas como no prototipo: da temporada para a direita vai ao episodio,
        // do episodio para a esquerda volta a temporada escolhida.
        val ep0 = inicialEp
        val sel = temporadaSel
        if (sel != null && ep0 != null) {
            sel.id = View.generateViewId()
            ep0.id = View.generateViewId()
            for (k in 0 until listaEps.childCount) listaEps.getChildAt(k).nextFocusLeftId = sel.id
            val lista = sel.parent as LinearLayout
            for (k in 0 until lista.childCount) lista.getChildAt(k).nextFocusRightId = ep0.id
        }
    }

    private fun rolagem(v: View) = ScrollView(app).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        setPadding(0, 0, 0, ui.px(48))
        addView(v)
    }

    /** Linha de lista focavel: sem anel; com foco fica creme e o texto escuro. */
    private fun linhaFocavel(fundo: Int, alturaMin: Int, padH: Number) = ui.linha(0).apply {
        isFocusable = true
        isClickable = true
        minimumHeight = alturaMin
        setPadding(ui.px(padH), ui.px(9), ui.px(padH), ui.px(9))
        background = if (fundo != 0) ui.caixa(fundo, 4) else null
    }

    private fun pintarNoFoco(linha: LinearLayout, fundo: Int) {
        val textos = ArrayList<Pair<TextView, Int>>()
        val icones = ArrayList<Pair<Icone, Int>>()
        fun juntar(v: View) {
            when (v) {
                is TextView -> textos += v to v.currentTextColor
                is Icone -> icones += v to v.cor
                is LinearLayout -> for (k in 0 until v.childCount) juntar(v.getChildAt(k))
            }
        }
        juntar(linha)
        linha.setOnFocusChangeListener { v, f ->
            v.background = if (f) ui.caixa(Cor.CREME, 4) else if (fundo != 0) ui.caixa(fundo, 4) else null
            textos.forEach { (t, c) -> t.setTextColor(if (f) Cor.FUNDO else c) }
            icones.forEach { (i, c) -> i.cor = if (f) Cor.FUNDO else c }
        }
    }

    /** Botao com icone, como os da prancha: 40 de altura, primario vermelho ou cinza. */
    private fun botao(rotulo: String, icone: String, primario: Boolean, acao: () -> Unit) =
        ui.focavel(4, acao).apply {
            val cor = if (primario) 0xFFFFFFFF.toInt() else Cor.TEXTO
            background = ui.caixa(if (primario) Cor.VERMELHO else Cor.BORDA, 4)
            addView(ui.linha(8).apply {
                setPadding(ui.px(15), 0, ui.px(15), 0)
                addView(Icone(ui, icone, 18, cor, ui.pxf(2f / 24 * 18)))
                addView(ui.texto(rotulo, 17, 600, cor))
            }, FrameLayout.LayoutParams(Ui.WRAP, ui.px(40)))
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
    private fun tocarDaqui(t0: Int, i: Int) {
        val todos = ArrayList<Pair<JSONObject, Int>>()
        for (t in t0 until temporadas().length()) {
            for (k in (if (t == t0) i else 0) until eps(t).length()) todos += ep(t, k) to t
            if (todos.size > 7) break
        }
        if (todos.isEmpty()) return
        val nome = texto(dados, "title") ?: dados.optString("name")
        val capa = texto(dados, "poster")?.let { if (it.contains('/')) it else "$pasta/$it" }
        val midias = todos.take(7).map { (e, t) ->
            Midia(e.optString("path"), e.optString("path"), tituloEp(e), "$nome · Temporada ${numT(t)}", texto(e, "subtitle"), capa)
        }
        val primeiro = todos.first().first
        val pos = if (primeiro.optBoolean("watched")) 0L else primeiro.optDouble("position", 0.0).toLong()
        app.lifecycleScope.launch { tocar(app, midias, pos) }
    }
}
