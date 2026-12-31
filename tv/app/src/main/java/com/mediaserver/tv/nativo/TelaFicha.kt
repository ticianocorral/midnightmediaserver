package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Ficha do filme, como no prototipo: capa 352 x 528 e, ao lado, titulo (do
 * tamanho que couber), ano · duracao · generos · nota, a frase, a sinopse e
 * os botoes. Embaixo, Detalhes e Equipe e elenco (cada nome abre os titulos
 * dele).
 */
class TelaFicha(app: NativoActivity, private val pasta: String, private var tocarJa: Boolean = false) : Tela(app) {
    private val corpo = FrameLayout(app)
    private var primeiroBotao: View? = null
    private var rola: RolaMin? = null

    override val view: View = corpo

    override fun aoMostrar() = carregar(true)
    override fun recarregar() = carregar(false)

    private fun carregar(focar: Boolean) {
        val focoAntes = app.currentFocus?.tag as? String
        app.lifecycleScope.launch {
            val d = async { Rede.get("/api/movie-detail?path=" + Rede.enc(pasta)) }
            val p = async { Rede.get("/api/progress?path=" + Rede.enc(pasta)) }
            val c = async { Catalogo.carregar(app, forcar = !focar) }
            val r = d.await()
            if (app.sessaoCaiu(r)) return@launch
            c.await()
            val det = r.json()
            val prog = p.await().json()
            val midia = montar(det, prog)
            if (tocarJa && midia != null) {
                tocarJa = false
                val pos = prog.optDouble("position", 0.0)
                tocar(app, listOf(midia), if (prog.optBoolean("watched")) 0 else pos.toLong())
            }
            val alvo = if (focar) null else focoAntes?.let { corpo.findViewWithTag<View>(it) }
            (alvo ?: primeiroBotao)?.requestFocus()
        }
    }

    private fun s(o: JSONObject?, k: String): String = o?.optString(k)?.takeIf { it.isNotEmpty() && it != "null" } ?: ""

    private fun montar(det: JSONObject, prog: JSONObject): Midia? {
        val nfo = det.optJSONObject("nfo")
        val solto = det.optBoolean("solto")
        val base = if (solto) s(det, "base") else pasta
        val video = det.optJSONObject("video")
        val arquivo = video?.let { if (solto) pasta else "$pasta/${it.optString("Name")}" }
        val legenda = det.optJSONObject("subtitle")?.let { "$base/${it.optString("Name")}" }
        val capaArq = det.optJSONObject("poster")?.let { "$base/${it.optString("Name")}" }
        val d = Catalogo.porPath[pasta] ?: Titulo(JSONObject().put("path", pasta).put("tipo", "filme")
            .put("t", s(nfo, "title").ifEmpty { s(det, "title") }.ifEmpty { pasta.substringAfterLast('/') })
            .put("a", s(nfo, "year")).put("p", s(nfo, "plot")).put("f", s(nfo, "tagline")))
        val visto = prog.optBoolean("watched", det.optBoolean("watched"))
        val pos = prog.optDouble("position", 0.0)
        val dur = prog.optDouble("duration", 0.0)
        val temProg = !visto && pos > 5 && dur > 0
        val midia = arquivo?.let { Midia(it, pasta, d.t, d.ano, legenda, capaArq) }

        val col = ui.coluna(0).apply { setPadding(ui.px(72), ui.px(56), ui.px(72), ui.px(48)) }

        // Topo de 528: capa e dados.
        val topo = ui.linha(48, Gravity.TOP)
        val capa = ui.capa(352, 528)
        Rede.carregar(capa, capaArq?.let { Rede.imagem(it) } ?: d.capa)
        topo.addView(capa, ui.lp(ui.px(352), ui.px(528)))
        val sec = ui.coluna(0)
        val n = d.t.length
        val fs = if (n <= 22) 56 else if (n <= 40) 44 else 36
        sec.addView(ui.texto(d.t, fs, 600, Cor.CREME, 3, fs + 4), ui.lp(Ui.MATCH, Ui.WRAP))
        val meta = listOf(d.ano, if (d.minutos > 0) tempo(d.minutos * 60L) else "", d.generos.take(3).joinToString(", "),
            if (d.nota.isNotEmpty() && d.nota != "0,0") "nota ${d.nota}" else "").filter { it.isNotEmpty() }.joinToString("  ·  ")
        sec.addView(ui.texto(meta, 20, 400, Cor.TEXTO_LISTA, 0, 27), ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(10) })
        if (d.frase.isNotEmpty()) sec.addView(ui.texto(d.frase, 21, 600, Cor.CREME, 0, 28), ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(16) })
        val li = maxOf(1, ceil(n * fs * 0.52 / 700).toInt())
        val livre = 528 - li * (fs + 4) - 37 - (if (d.frase.isNotEmpty()) 44 + (if (d.frase.length > 66) 28 else 0) else 0) - 20 - 54 - (if (temProg) 52 else 0) - 26
        val linhas = maxOf(2, floor(livre / 30.0).toInt())
        sec.addView(ui.texto(d.sinopse.ifEmpty { "Sem sinopse." }, 20, 400, Cor.TEXTO, linhas, 30), ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(16) })
        sec.addView(View(app), ui.lp(Ui.MATCH, 0).apply { weight = 1f })
        if (temProg) {
            sec.addView(ui.linha(20).apply {
                addView(Led(ui, 26).apply { texto = hms(pos) }, ui.lp())
                addView(BarraV(ui, (pos / dur).toFloat(), Cor.BORDA), ui.lp(0, ui.px(4)).apply { weight = 1f })
                addView(ui.texto(faltaP(pos, dur), 19, 400, Cor.TEXTO2, 1))
            }, ui.lp(Ui.MATCH, Ui.WRAP).apply { bottomMargin = ui.px(26) })
        }
        val acoes = ui.linha(16)
        primeiroBotao = null
        if (midia != null) {
            val play = ui.botaoV(if (temProg) "Continuar" else "Assistir", IC.PLAY, Estilo.PRI) {
                app.lifecycleScope.launch { tocar(app, listOf(midia), if (temProg) pos.toLong() else 0) }
            }.apply { tag = "a-play" }
            acoes.addView(play); primeiroBotao = play
            if (temProg) acoes.addView(ui.botaoV("Do início", IC.VOLTA, Estilo.SEC) {
                app.lifecycleScope.launch { tocar(app, listOf(midia), 0) }
            }.apply { tag = "a-zero" })
        }
        val bv = ui.botaoV(if (visto) "Assistido" else "Já assisti", IC.OK, if (visto) Estilo.CREME else Estilo.SEC) {
            app.lifecycleScope.launch {
                Rede.post("/api/watched", JSONObject().put("path", pasta).put("on", !visto))
                carregar(false)
            }
        }.apply { tag = "a-visto" }
        acoes.addView(bv)
        if (primeiroBotao == null) primeiroBotao = bv
        Catalogo.colecaoDe(pasta)?.let { (nome, _) ->
            acoes.addView(ui.botaoV("Coleção", IC.COL, Estilo.SEC) {
                app.abrir(TelaCasa(app, "lista", Lista("col", nome), empilhada = true))
            }.apply { tag = "a-col" })
        }
        sec.addView(acoes, ui.lp())
        for (k in 0 until acoes.childCount) acoes.getChildAt(k).setOnFocusChangeListener { _, f -> if (f) rola?.post { rola?.scrollTo(0, 0) } }
        topo.addView(sec, ui.lp(0, Ui.MATCH).apply { weight = 1f })
        col.addView(topo, ui.lp(Ui.MATCH, ui.px(528)))

        // Detalhes.
        val arq = d.arquivo.ifEmpty {
            video?.let { v -> v.optString("Name").substringAfterLast('.', "").uppercase().let { ext ->
                val b = v.optLong("Size"); if (b > 0 && ext.isNotEmpty()) "$ext, " + tamanho(b) else "" } }.orEmpty()
        }
        val det3 = listOf(
            "Título original" to (if (d.original.isNotEmpty() && Catalogo.semAcento(d.original) != Catalogo.semAcento(d.t)) d.original else ""),
            "Direção" to d.direcao.distinct().take(3).joinToString(", "),
            "Roteiro" to d.roteiro.distinct().take(3).joinToString(", "),
            "Estúdio" to d.estudios.distinct().take(3).joinToString(", "),
            "País" to d.paises.map { pais(it) }.distinct().take(3).joinToString(", "),
            "Estreia" to (if (d.estreia.isNotEmpty()) diaPorExtenso(d.estreia) else ""),
            "Avaliação" to (if (d.nota.isNotEmpty() && d.nota != "0,0") d.nota + (if (d.votos.isNotEmpty()) " com " + milhar(d.votos) + (if (d.votos == "1") " voto" else " votos") else "") else ""),
            "Legenda" to (if (legenda != null || d.legenda) "Disponível" else "Sem legenda"),
            "Arquivo" to arq,
        ).filter { it.second.isNotEmpty() }
        col.addView(ui.h2("Detalhes"), ui.lp().apply { topMargin = ui.px(40); bottomMargin = ui.px(14) })
        val larg = ui.px(1280 - 144)
        val celulas = det3.map { (a, b) ->
            ui.coluna(0).apply {
                addView(ui.texto(a, 17, 400, Cor.TEXTO3, 1, 22), ui.lp(Ui.MATCH, Ui.WRAP))
                addView(ui.texto(b, 20, 400, Cor.TEXTO, 0, 26), ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(2) })
            }
        }
        col.addView(ui.grade(3, 40, 18, celulas, larg), ui.lp(Ui.MATCH, Ui.WRAP))

        // Equipe e elenco: cada nome abre a lista do que ele fez.
        val gente = d.equipe().take(16)
        if (gente.isNotEmpty()) {
            col.addView(ui.h2("Equipe e elenco"), ui.lp().apply { topMargin = ui.px(36); bottomMargin = ui.px(14) })
            val bs = gente.mapIndexed { i, (nome, papel) ->
                ui.linhaLista { app.abrir(TelaCasa(app, "lista", Lista("pes", nome), empilhada = true)) }.apply {
                    tag = "g-$i"
                    contentDescription = "$nome, $papel"
                    setPadding(ui.px(14), ui.px(9), ui.px(14), ui.px(9))
                    addView(ui.coluna(0).apply {
                        addView(ui.texto(nome, 20, 500, Cor.TEXTO, 1, 25), ui.lp(Ui.MATCH, Ui.WRAP))
                        addView(ui.texto(papel, 17, 400, Cor.TEXTO3, 1, 22), ui.lp(Ui.MATCH, Ui.WRAP))
                    }, ui.lp(Ui.MATCH, Ui.WRAP))
                    ui.pintarLista(this)
                }
            }
            col.addView(ui.grade(4, 16, 6, bs, larg + ui.px(28)), ui.lp(Ui.MATCH, Ui.WRAP).apply { leftMargin = -ui.px(14); rightMargin = -ui.px(14) })
        }
        corpo.removeAllViews()
        rola = RolaMin(app, 14, 40).apply { addView(col) }
        corpo.addView(rola, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        return midia
    }

    private fun tamanho(b: Long): String {
        val gb = b / 1e9
        return if (gb >= 1) String.format(java.util.Locale("pt", "BR"), "%.1f GB", gb) else "${maxOf(1, Math.round(b / 1e6))} MB"
    }
}
