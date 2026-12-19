package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Cabecalho com o logo e as abas, e o conteudo da aba embaixo. */
class TelaCasa(app: NativoActivity) : Tela(app) {
    private val abas = listOf("inicio" to "Início", "filmes" to "Filmes", "series" to "Séries", "shows" to "Shows")
    private var aba = "inicio"
    private val botoesAba = HashMap<String, FrameLayout>()
    private val conteudo = FrameLayout(app)
    private val avatar = ImageView(app)
    private var series = JSONArray()

    override val view: View = FrameLayout(app).apply {
        val topo = FrameLayout(app).apply { setPadding(ui.px(56), ui.px(36), ui.px(56), 0) }
        topo.addView(Logo(ui, 40), FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        val direita = ui.linha(6)
        for ((k, nome) in abas) {
            val b = ui.focavel(4) { mostrar(k) }.apply {
                addView(ui.texto(nome, 20, 500).apply { setPadding(ui.px(16), ui.px(8), ui.px(16), ui.px(8)) })
            }
            botoesAba[k] = b
            direita.addView(b)
        }
        val perfil = ui.focavel(4) { trocarPerfil() }.apply {
            contentDescription = "Trocar de perfil"
            addView(avatar.apply { ui.arredondar(this, 4) }, FrameLayout.LayoutParams(ui.px(44), ui.px(44)))
        }
        direita.addView(perfil, ui.lp().apply { leftMargin = ui.px(28) })
        topo.addView(direita, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        addView(topo, FrameLayout.LayoutParams(Ui.MATCH, ui.px(86)))
        addView(conteudo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { topMargin = ui.px(104) })
    }

    override fun aoMostrar() {
        app.lifecycleScope.launch {
            val r = Rede.get("/api/auth/status")
            r.json().optJSONObject("user")?.let { avatar.setImageResource(avatarRes(it.optString("avatar"))) }
        }
        mostrar("inicio")
    }

    override fun recarregar() = mostrar(aba, manterFoco = true)

    override fun voltar(): Boolean {
        // Voltar numa aba que nao e o Inicio leva ao Inicio; no Inicio, sai do app.
        if (aba != "inicio") { mostrar("inicio"); botoesAba["inicio"]?.requestFocus(); return true }
        return false
    }

    private fun trocarPerfil() {
        app.lifecycleScope.launch {
            Rede.post("/api/profiles/leave")
            app.trocar(TelaPerfis(app))
        }
    }

    private fun mostrar(k: String, manterFoco: Boolean = false) {
        aba = k
        for ((chave, b) in botoesAba) {
            val sel = chave == k
            b.background = if (sel) ui.caixa(Cor.PAINEL) else null
            (b.getChildAt(0) as android.widget.TextView).apply {
                setTextColor(if (sel) Cor.CREME else Cor.TEXTO2)
                typeface = ui.jost(if (sel) 600 else 500)
            }
        }
        val foco = if (manterFoco) app.currentFocus?.tag as? String else null
        app.lifecycleScope.launch {
            val v = when (k) {
                "inicio" -> inicio()
                "series" -> grade("Séries", "/api/series")
                "shows" -> grade("Shows", "/api/all-shows")
                else -> grade("Filmes", "/api/all-movies")
            } ?: return@launch
            conteudo.removeAllViews()
            conteudo.addView(v)
            val alvo = foco?.let { v.findViewWithTag<View>(it) }
            if (alvo != null) alvo.requestFocus()
            else if (!manterFoco && k == "inicio" && app.currentFocus?.let { botoesAba.containsValue(it) } != true) {
                primeiroFocavel(v)?.requestFocus()
            }
        }
    }

    private fun primeiroFocavel(v: View): View? {
        if (v.isFocusable && v.visibility == View.VISIBLE) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) primeiroFocavel(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun itemDe(j: JSONObject): Item {
        val serie = j.optBoolean("is_serie") || j.has("temporadas")
        val path = j.optString("path")
        val titulo = j.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: j.optString("name")
        return Item(path, titulo, Rede.capa(path, j.optString("poster").takeIf { it != "null" }),
            if (serie) "serie" else if (j.optBoolean("is_file")) "solto" else "filme",
            visto = j.optBoolean("watched"))
    }

    fun abrirItem(it: Item) {
        when (it.tipo) {
            "serie" -> app.abrir(TelaSerie(app, it.path))
            "episodio" -> app.abrir(TelaSerie(app, it.seriePath, it.path))
            "solto" -> app.lifecycleScope.launch {
                tocar(app, listOf(Midia(it.path, it.path, it.titulo, "", null, null)), if (it.visto) 0 else it.pos.toLong())
            }
            else -> app.abrir(TelaFicha(app, it.path))
        }
    }

    private suspend fun inicio(): View? {
        val cont = app.lifecycleScope.async { Rede.get("/api/continue-watching") }
        val rec = app.lifecycleScope.async { Rede.get("/api/recent-movies?limit=40") }
        val ser = app.lifecycleScope.async { Rede.get("/api/series") }
        val rc = cont.await()
        if (app.sessaoCaiu(rc)) return null
        series = ser.await().lista()
        val col = ui.coluna(34).apply { setPadding(ui.px(56), ui.px(8), ui.px(56), ui.px(48)) }

        val continuar = ArrayList<Item>()
        val cl = rc.lista()
        for (i in 0 until cl.length()) {
            val j = cl.getJSONObject(i)
            val pos = j.optDouble("position", 0.0)
            val dur = j.optDouble("duration", 0.0)
            when (j.optString("tipo")) {
                "episodio" -> {
                    // A rota nao manda a serie do episodio: acha pela pasta.
                    val s = (0 until series.length()).map { series.getJSONObject(it) }
                        .firstOrNull { j.optString("path").startsWith(it.optString("path") + "/") }
                    continuar += Item(j.optString("path"), j.optString("serie"),
                        Rede.capa("", s?.optString("poster")), "episodio", pos = pos, dur = dur,
                        sub = j.optString("temporada") + ", " + j.optString("episodio"),
                        seriePath = s?.optString("path").orEmpty())
                }
                "solto" -> continuar += Item(j.optString("path"), j.optString("name"), null, "solto", pos = pos, dur = dur, sub = falta(pos, dur))
                else -> {
                    val t = j.optString("title").takeIf { it.isNotEmpty() && it != "null" } ?: j.optString("name")
                    continuar += Item(j.optString("path"), t, Rede.capa(j.optString("path"), j.optString("poster")),
                        "filme", pos = pos, dur = dur, sub = falta(pos, dur))
                }
            }
        }
        if (continuar.isNotEmpty()) col.addView(fileira("Continuar assistindo", continuar))

        val rl = rec.await().lista()
        val recentes = (0 until rl.length()).map { itemDe(rl.getJSONObject(it)) }
        if (recentes.isNotEmpty()) col.addView(fileira("Adicionados recentemente", recentes))
        val sl = (0 until series.length()).map { itemDe(series.getJSONObject(it)) }
        if (sl.isNotEmpty()) col.addView(fileira("Séries", sl))
        if (col.childCount == 0) col.addView(ui.texto("Nada no acervo ainda.", 22, 400, Cor.TEXTO2))
        return ScrollView(app).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(col)
        }
    }

    private fun fileira(titulo: String, itens: List<Item>): View = ui.coluna(14).apply {
        addView(tituloSecao(ui, titulo))
        val l = ui.linha(16, Gravity.TOP).apply { setPadding(ui.px(4), ui.px(4), ui.px(4), ui.px(4)) }
        for (it in itens) l.addView(cartao(ui, it, 150, 225) { abrirItem(it) })
        addView(HorizontalScrollView(app).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(l)
        }, ui.lp(Ui.MATCH, Ui.WRAP).apply { leftMargin = -ui.px(4) })
    }

    private suspend fun grade(titulo: String, rota: String): View? {
        val r = Rede.get(rota)
        if (app.sessaoCaiu(r)) return null
        val l = r.lista()
        val itens = (0 until l.length()).map { itemDe(l.getJSONObject(it)) }
        val col = ui.coluna(26).apply { setPadding(ui.px(56), ui.px(8), ui.px(56), ui.px(48)) }
        col.addView(tituloSecao(ui, titulo, if (itens.size == 1) "1 título" else "${itens.size} títulos"))
        val porLinha = 7
        for (i in itens.indices step porLinha) {
            val linha = ui.linha(16, Gravity.TOP)
            for (it in itens.subList(i, minOf(i + porLinha, itens.size))) linha.addView(cartao(ui, it, 152, 228) { abrirItem(it) })
            col.addView(linha)
        }
        if (itens.isEmpty()) col.addView(ui.texto("Nada aqui ainda.", 22, 400, Cor.TEXTO2))
        return ScrollView(app).apply { isVerticalScrollBarEnabled = false; addView(col) }
    }
}
