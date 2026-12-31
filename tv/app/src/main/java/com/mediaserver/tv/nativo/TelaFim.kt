package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Depois do player, quando o video acabou. Episodio com outro em seguida:
 * "Proximo episodio", com Assistir agora e Todos os episodios. Filme (ou serie
 * no fim): "Voce terminou X" e uma sugestao — da mesma colecao ou do mesmo
 * genero — e mais parecidos embaixo.
 */
class TelaFim(app: NativoActivity, private val atual: String) : Tela(app) {
    private val corpo = FrameLayout(app)
    override val view: View = corpo

    override fun aoMostrar() {
        app.lifecycleScope.launch {
            if (Catalogo.carregar(app, forcar = true) == null) return@launch
            val serie = Catalogo.seriePorEpisodio(atual)
            if (serie != null) {
                val r = Rede.get("/api/serie?path=" + Rede.enc(serie.path))
                val prox = proximo(r.json())
                if (prox != null) { proximoEpisodio(serie, r.json(), prox); return@launch }
            }
            fim(serie ?: Catalogo.porPath[atual])
        }
    }

    /** O episodio depois do atual: o seguinte da temporada, ou o primeiro da proxima. */
    private fun proximo(s: JSONObject): Triple<Int, Int, JSONObject>? {
        val ts = s.optJSONArray("temporadas") ?: return null
        for (t in 0 until ts.length()) {
            val eps = ts.getJSONObject(t).optJSONArray("episodios") ?: continue
            for (i in 0 until eps.length()) {
                if (eps.getJSONObject(i).optString("path") != atual) continue
                if (i + 1 < eps.length()) return Triple(t, i + 1, eps.getJSONObject(i + 1))
                val seg = ts.optJSONObject(t + 1)?.optJSONArray("episodios")
                return if (seg != null && seg.length() > 0) Triple(t + 1, 0, seg.getJSONObject(0)) else null
            }
        }
        return null
    }

    private fun base(topo: String, alt: Int, capaL: Int, gap: Int, margemTopo: Int): Pair<android.widget.LinearLayout, android.widget.LinearLayout> {
        val col = ui.coluna(0).apply { setPadding(ui.px(72), ui.px(44), ui.px(72), 0) }
        col.addView(ui.texto(topo, 20, 400, Cor.TEXTO2, 2, 26), ui.lp(Ui.MATCH, Ui.WRAP).apply { bottomMargin = ui.px(22) })
        val cx = ui.linha(gap, Gravity.TOP)
        col.addView(cx, ui.lp(Ui.MATCH, ui.px(alt)).apply { topMargin = ui.px(margemTopo) })
        return col to cx
    }

    private fun secao(cx: android.widget.LinearLayout, t: String, sub: String, p: String, acoes: List<View>) {
        val sec = ui.coluna(0)
        sec.addView(ui.texto(t, 42, 600, Cor.CREME, 2, 46), ui.lp(Ui.MATCH, Ui.WRAP))
        sec.addView(ui.texto(sub, 20, 400, Cor.TEXTO2, 1, 26), ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(8); bottomMargin = ui.px(16) })
        sec.addView(ui.texto(p, 20, 400, Cor.TEXTO, 4, 29), ui.lp(Ui.MATCH, Ui.WRAP))
        sec.addView(View(app), ui.lp(1, 0).apply { weight = 1f })
        val l = ui.linha(16)
        acoes.forEach { l.addView(it) }
        sec.addView(l, ui.lp())
        cx.addView(sec, ui.lp(0, Ui.MATCH).apply { weight = 1f })
        sec.post { if (sec.width > ui.px(780)) sec.layoutParams = (sec.layoutParams as android.widget.LinearLayout.LayoutParams).apply { width = ui.px(780); weight = 0f } }
    }

    private fun proximoEpisodio(serie: Titulo, s: JSONObject, prox: Triple<Int, Int, JSONObject>) {
        val (t, i, e) = prox
        val nomeT = s.optJSONArray("temporadas")?.optJSONObject(t)?.optString("nome").orEmpty()
        val numT = Regex("\\d+").find(nomeT)?.value ?: (t + 1).toString()
        val numE = Regex("^E(\\d+)").find(e.optString("title"))?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("[Ee](\\d{1,3})").find(e.optString("name"))?.groupValues?.get(1)?.toIntOrNull() ?: (i + 1)
        val titulo = e.optString("title").replace(Regex("^E\\d+ · "), "").ifEmpty { "Episódio $numE" }
        val (col, cx) = base("Próximo episódio", 480, 320, 48, 36)
        val capa = ui.capa(320, 480); Rede.carregar(capa, serie.capa)
        cx.addView(capa, ui.lp(ui.px(320), ui.px(480)))
        val play = ui.botaoV("Assistir agora", IC.PLAY, Estilo.PRI) {
            app.voltar(); app.abrir(TelaSerie(app, serie.path, e.optString("path"), tocarJa = true))
        }
        secao(cx, titulo, "${serie.t}, temporada $numT, episódio $numE",
            e.optString("plot").takeIf { it.isNotEmpty() && it != "null" } ?: serie.sinopse,
            listOf(play, ui.botaoV("Todos os episódios", IC.LISTA, Estilo.SEC) {
                app.voltar(); app.abrir(TelaSerie(app, serie.path, e.optString("path")))
            }))
        mostrar(col, play)
    }

    private fun fim(d: Titulo?) {
        val inicio = ui.botaoV("Início", IC.CASA, Estilo.SEC) { app.trocar(TelaCasa(app)) }
        if (d == null) { val (col, cx) = base("Fim", 348, 232, 40, 0); secao(cx, "Você terminou", "", "", listOf(inicio)); mostrar(col, inicio); return }
        val L = Catalogo.sugestoes(d)
        val x = L.firstOrNull()
        if (x == null) {
            val (col, cx) = base("Fim", 348, 232, 40, 0)
            val capa = ui.capa(232, 348); Rede.carregar(capa, d.capa)
            cx.addView(capa, ui.lp(ui.px(232), ui.px(348)))
            secao(cx, "Você terminou ${d.t}", "", "", listOf(inicio))
            mostrar(col, inicio); return
        }
        val (o, mc) = x
        val g = o.generos.firstOrNull { it in d.generos }.orEmpty()
        val topo = "Você terminou ${d.t}. " + if (mc) "Da mesma coleção:" else "Sugestão pelo gênero ${g.lowercase()}:"
        val (col, cx) = base(topo, 348, 232, 40, 0)
        val capa = ui.capa(232, 348); Rede.carregar(capa, o.capa)
        cx.addView(capa, ui.lp(ui.px(232), ui.px(348)))
        val acoes = ArrayList<View>()
        if (!o.serie) acoes += ui.botaoV("Assistir", IC.PLAY, Estilo.PRI) { app.voltar(); app.abrir(TelaFicha(app, o.path, tocarJa = true)) }
        acoes += ui.botaoV(if (o.serie) "Ver episódios" else "Ver ficha", IC.LISTA, if (o.serie) Estilo.PRI else Estilo.SEC) { app.voltar(); abrir(o) }
        acoes += inicio
        secao(cx, o.t, o.sub, o.sinopse, acoes)
        if (L.size > 1) {
            col.addView(ui.texto("Mais parecidos", 20, 600, Cor.CREME, 1, 24), ui.lp().apply { topMargin = ui.px(26); bottomMargin = ui.px(12) })
            val fila = ui.linha(18).apply { setPadding(ui.px(8), ui.px(8), ui.px(8), ui.px(8)) }
            for ((y, _) in L.drop(1).take(8)) {
                val c = CapaV(ui, y, 112, 168, barra = false)
                fila.addView(ui.focavel(3, { app.voltar(); abrir(y) }).apply {
                    contentDescription = y.t
                    addView(c, FrameLayout.LayoutParams(ui.px(112), ui.px(168)))
                    setOnFocusChangeListener { _, f -> c.foco(f) }
                }, ui.lp(ui.px(112), ui.px(168)))
            }
            col.addView(fila, ui.lp().apply { leftMargin = -ui.px(8) })
        }
        mostrar(col, acoes.first())
    }

    private fun abrir(t: Titulo) { if (t.serie) app.abrir(TelaSerie(app, t.path)) else app.abrir(TelaFicha(app, t.path)) }

    private fun mostrar(col: View, foco: View) {
        corpo.removeAllViews()
        corpo.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        foco.requestFocus()
    }
}
