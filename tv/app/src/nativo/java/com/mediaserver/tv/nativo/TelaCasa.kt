package com.mediaserver.tv.nativo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Lista aberta pelo Explorar, pela ficha (Colecao) ou pelo elenco. */
data class Lista(val tipo: String, val valor: String)   // gen, col, pes

/** Algo em andamento, como vem de /api/continue-watching. */
class Andamento(val t: Titulo, val path: String, val pos: Double, val dur: Double,
                val s: Int?, val e: Int?, val quando: String) {
    val sub get() = if (s != null) "Temporada $s, episódio $e" else t.sub
}

/** Rolagem vertical que so anda o necessario, com folga (`data-sy="min"` do prototipo). */
@SuppressLint("ViewConstructor")
class RolaMin(ctx: Context, private val mt: Int, private val mb: Int) : ScrollView(ctx) {
    /** Se definido, decide sozinho para onde rolar (o Inicio poe a fileira no topo). */
    var manual = false
    init { isVerticalScrollBarEnabled = false; clipToPadding = false; overScrollMode = OVER_SCROLL_NEVER }
    override fun computeScrollDeltaToGetChildRectOnScreen(r: Rect): Int {
        if (manual || childCount == 0) return 0
        val topo = scrollY
        val h = height
        return when {
            r.top < topo + mt -> r.top - mt - topo
            r.bottom > topo + h - mb -> r.bottom + mb - (topo + h)
            else -> 0
        }
    }
}

/** Fileira horizontal: quem rola e a tela (o item com foco fica a 56 da borda). */
@SuppressLint("ViewConstructor")
class FilaH(ctx: Context) : HorizontalScrollView(ctx) {
    init { isHorizontalScrollBarEnabled = false; clipToPadding = false; overScrollMode = OVER_SCROLL_NEVER }
    override fun computeScrollDeltaToGetChildRectOnScreen(r: Rect) = 0
}

/**
 * As telas com o cabecalho (logo, abas e avatar): Inicio, Filmes, Series,
 * Shows, Explorar, Buscar, Continuar assistindo e as listas. Como no
 * prototipo "Videoteca", cada aba troca o conteudo embaixo; Voltar refaz o
 * caminho (historico proprio) e, no Inicio, volta a escolha de perfil.
 */
class TelaCasa(app: NativoActivity, modoInicial: String = "inicio", listaInicial: Lista? = null,
               private val empilhada: Boolean = false) : Tela(app) {
    private class Passo(val modo: String, val lista: Lista?, val foco: String?, val filtro: String)

    private var modo = modoInicial
    private var lista = listaInicial
    private var filtro = ""                  // grade de filmes: "", "#" (nao vistos) ou um genero
    private var busca = ""
    private val hist = ArrayList<Passo>()
    private val botoesAba = LinkedHashMap<String, FrameLayout>()
    private val nav = ui.linha(6)
    private val conteudo = FrameLayout(app)
    private val avatar = ImageView(app)
    private val topo = FrameLayout(app)
    private var andamento: List<Andamento> = emptyList()

    // Inicio: fileiras e qual esta ativa.
    private class Fileira(val n: Int, val secao: LinearLayout, val fila: FilaH, val itens: ArrayList<CartaoFila>, val todos: FrameLayout?)
    private val fileiras = ArrayList<Fileira>()
    private var ativa = -1
    private var rolaInicio: RolaMin? = null

    private inner class Raiz : FrameLayout(app) {
        /** Subir do conteudo para o cabecalho cai na aba ativa, como no prototipo. */
        override fun focusSearch(focused: View?, direction: Int): View? {
            val r = super.focusSearch(focused, direction)
            if (direction == View.FOCUS_UP && focused != null && !dentro(focused, topo) && r != null && dentro(r, topo))
                return botoesAba[abaAtiva()] ?: r
            return r
        }
    }

    private val focoGlobal = ViewTreeObserver.OnGlobalFocusChangeListener { _, novo -> aoFocar(novo) }

    override val view: View = Raiz().apply {
        // Cabecalho: 104 de altura, padding 36/56/18; logo, abas no meio e avatar.
        topo.setBackgroundColor(Cor.FUNDO)
        topo.setPadding(ui.px(56), ui.px(36), ui.px(56), ui.px(18))
        val barra = ui.linha(0)
        barra.addView(Logo(ui, 40), ui.lp())
        barra.addView(View(app), ui.lp(0, 1).apply { weight = 1f })
        barra.addView(nav, ui.lp())
        barra.addView(View(app), ui.lp(0, 1).apply { weight = 1f })
        val perfil = ui.focavel(4, { trocarPerfil() }, afastar = 0f).apply {
            contentDescription = "Trocar perfil"
            tag = "perfil"
            addView(avatar.apply { scaleType = ImageView.ScaleType.CENTER_CROP; ui.arredondar(this, 4) }, FrameLayout.LayoutParams(ui.px(48), ui.px(48)))
        }
        barra.addView(perfil, ui.lp(ui.px(48), ui.px(48)))
        topo.addView(barra, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(conteudo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { topMargin = ui.px(104) })
        addView(topo, FrameLayout.LayoutParams(Ui.MATCH, ui.px(104)))
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnGlobalFocusChangeListener(focoGlobal) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnGlobalFocusChangeListener(focoGlobal) }
        })
    }

    private fun dentro(v: View, pai: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === pai) return true; p = p.parent }
        return false
    }

    private fun abaAtiva() = when (modo) { "continuar" -> "inicio"; "lista" -> "explorar"; else -> modo }

    private fun montarAbas() {
        nav.removeAllViews(); botoesAba.clear()
        val abas = listOf("inicio" to "Início", "filmes" to "Filmes", "series" to "Séries", "shows" to "Shows",
            "explorar" to "Explorar", "buscar" to "Buscar").filter { it.first != "shows" || !Catalogo.infantil }
        for ((k, nome) in abas) {
            val b = ui.focavel(4, { aba(k) }, afastar = 0f).apply {
                tag = "aba-$k"
                addView(ui.texto(nome, 20, 500, Cor.TEXTO3, 1).apply { setPadding(ui.px(16), ui.px(8), ui.px(16), ui.px(8)) })
            }
            botoesAba[k] = b
            nav.addView(b)
        }
        pintarAbas()
    }

    private fun pintarAbas() {
        val a = abaAtiva()
        for ((k, b) in botoesAba) {
            val on = k == a
            b.background = if (on) ui.caixa(Cor.PAINEL, 4) else null
            (b.getChildAt(0) as TextView).apply { setTextColor(if (on) Cor.CREME else Cor.TEXTO3); typeface = ui.jost(if (on) 600 else 500) }
        }
    }

    override fun aoMostrar() {
        app.lifecycleScope.launch {
            Rede.get("/api/auth/status").json().optJSONObject("user")?.let { avatar.setImageResource(avatarRes(it.optString("avatar"))) }
        }
        app.lifecycleScope.launch {
            if (Catalogo.carregar(app) == null) return@launch
            montarAbas()
            mostrar(null)
        }
    }

    override fun recarregar() {
        val foco = app.currentFocus?.tag as? String
        app.lifecycleScope.launch {
            if (Catalogo.carregar(app, forcar = true) == null) return@launch
            mostrar(foco)
        }
    }

    override fun voltar(): Boolean {
        if (hist.isNotEmpty()) {
            val p = hist.removeAt(hist.size - 1)
            modo = p.modo; lista = p.lista; filtro = p.filtro
            pintarAbas()
            app.lifecycleScope.launch { mostrar(p.foco) }
            return true
        }
        if (empilhada) return false
        if (modo != "inicio") { aba("inicio"); return true }
        trocarPerfil()
        return true
    }

    /** Clique numa aba: o historico vira so o Inicio, como no prototipo. */
    private fun aba(k: String) {
        hist.clear()
        if (k != "inicio" && !empilhada) hist += Passo("inicio", null, null, "")
        modo = k; lista = null; filtro = ""
        pintarAbas()
        app.lifecycleScope.launch { mostrar(null) }
    }

    /** Vai para outra tela de dentro do cabecalho, guardando onde estava. */
    private fun ir(novo: String, l: Lista? = null) {
        hist += Passo(modo, lista, app.currentFocus?.tag as? String, filtro)
        modo = novo; lista = l; filtro = ""
        pintarAbas()
        app.lifecycleScope.launch { mostrar(null) }
    }

    private fun trocarPerfil() {
        app.lifecycleScope.launch {
            Rede.post("/api/profiles/leave")
            Catalogo.esquecer()
            app.trocar(TelaPerfis(app))
        }
    }

    fun abrir(t: Titulo) {
        if (t.serie) app.abrir(TelaSerie(app, t.path)) else app.abrir(TelaFicha(app, t.path))
    }

    private suspend fun mostrar(foco: String?) {
        fileiras.clear(); ativa = -1; rolaInicio = null
        val v = when (modo) {
            "inicio" -> inicio() ?: return
            "continuar" -> continuar() ?: return
            "explorar" -> explorar()
            "buscar" -> buscar()
            else -> grade()
        }
        conteudo.removeAllViews()
        conteudo.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val alvo = foco?.let { conteudo.findViewWithTag<View>(it) ?: topo.findViewWithTag(it) }
        (alvo ?: primeiroFocavel(conteudo))?.requestFocus()
    }

    private fun primeiroFocavel(v: View): View? {
        if (v.isFocusable && v.visibility == View.VISIBLE && v !is ScrollView && v !is HorizontalScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) primeiroFocavel(v.getChildAt(i))?.let { return it }
        return null
    }

    // ---------------------------------------------------------------- Inicio

    private suspend fun carregarAndamento(): Boolean {
        val r = Rede.get("/api/continue-watching")
        if (app.sessaoCaiu(r)) return false
        val l = r.lista()
        andamento = (0 until l.length()).mapNotNull { i ->
            val j = l.getJSONObject(i)
            val path = j.optString("path")
            val pos = j.optDouble("position", 0.0)
            val dur = j.optDouble("duration", 0.0)
            val q = quando(j.optDouble("updated", 0.0))
            if (j.optString("tipo") == "episodio") {
                val s = Catalogo.seriePorEpisodio(path) ?: return@mapNotNull null
                val nome = path.substringAfterLast('/')
                val m = Regex("[Ss](\\d{1,2})[ ._-]*[Ee](\\d{1,3})").find(nome)
                val sn = m?.groupValues?.get(1)?.toIntOrNull() ?: Regex("\\d+").find(j.optString("temporada"))?.value?.toIntOrNull() ?: 1
                val en = m?.groupValues?.get(2)?.toIntOrNull() ?: 1
                Andamento(s, path, pos, dur, sn, en, q)
            } else {
                val t = Catalogo.porPath[path] ?: return@mapNotNull null
                Andamento(t, path, pos, dur, null, null, q)
            }
        }
        return true
    }

    private suspend fun inicio(): View? {
        if (!carregarAndamento()) return null
        val col = ui.coluna(0)
        val filas = listOf(
            "Continuar assistindo" to andamento.map { it.t to it },
            "Adicionados recentemente" to Catalogo.recentes().take(14).map { it to null },
            "Séries" to Catalogo.doTipo("serie").map { it to null },
            "Shows" to Catalogo.doTipo("show").map { it to null },
        ).filter { it.second.isNotEmpty() }
        for ((n, par) in filas.withIndex()) {
            val (nome, l) = par
            col.addView(fileira(n, nome, l), ui.lp(Ui.MATCH, Ui.WRAP))
        }
        if (filas.isEmpty()) col.addView(ui.texto("Nada no acervo ainda.", 22, 400, Cor.TEXTO2).apply { setPadding(ui.px(56), ui.px(8), 0, 0) })
        col.addView(View(app), ui.lp(Ui.MATCH, ui.px(260)))
        return RolaMin(app, 0, 0).apply { manual = true; addView(col); rolaInicio = this }
    }

    private fun fileira(n: Int, nome: String, l: List<Pair<Titulo, Andamento?>>): View {
        val secao = ui.coluna(0).apply { setPadding(0, ui.px(8), 0, 0) }
        secao.addView(ui.h2(nome).apply { setPadding(ui.px(56), 0, ui.px(56), 0) }, ui.lp(Ui.MATCH, Ui.WRAP))
        val linha = ui.linha(0, Gravity.BOTTOM).apply { setPadding(ui.px(56), 0, ui.px(700), 0) }
        val itens = ArrayList<CartaoFila>()
        for ((t, a) in l) {
            val c = CartaoFila(ui, t, a, n == 0) { abrir(t) }
            c.tag = "l$n-" + (a?.path ?: t.path)
            itens += c
            linha.addView(c)
        }
        var todos: FrameLayout? = null
        if (n == 0) {
            todos = ui.focavel(3, { ir("continuar") }).apply {
                tag = "l0-todos"
                background = ui.caixa(Cor.SUPERFICIE, 3)
                addView(ui.texto("Ver todos", 20, 600, Cor.TEXTO, 1).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            }
            linha.addView(todos)
        }
        val fila = FilaH(app).apply { addView(linha, FrameLayout.LayoutParams(Ui.WRAP, Ui.MATCH)) }
        // A prateleira: 12 px #3b3b40 com 6 px #1a1a1d embaixo; os cartoes pousam nela.
        val prat = FrameLayout(app)
        prat.addView(View(app).apply {
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.ColorDrawable(0xFF1A1A1D.toInt()), android.graphics.drawable.ColorDrawable(Cor.BORDA)))
                .apply { setLayerInset(1, 0, 0, 0, ui.px(6)) }
        }, FrameLayout.LayoutParams(Ui.MATCH, ui.px(18), Gravity.BOTTOM).apply { leftMargin = ui.px(56) })
        prat.addView(fila, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { bottomMargin = ui.px(18 - 8) })
        secao.addView(prat, ui.lp(Ui.MATCH, ui.px(12 + 225 + 18)))
        secao.addView(View(app), ui.lp(Ui.MATCH, ui.px(18)))
        val f = Fileira(n, secao, fila, itens, todos)
        fileiras += f
        tamanhos(f, false, null)
        return secao
    }

    /** Tamanhos da fileira: 150 parada; 200 ativa; o item com foco abre em 228 + painel (590). */
    private fun tamanhos(f: Fileira, on: Boolean, focado: View?) {
        val alt = if (on) 16 + 342 + 8 else 12 + 225 + 8
        (f.fila.parent as View).layoutParams = (f.fila.parent as View).layoutParams.apply { height = ui.px(alt + 10) }
        (f.fila.getChildAt(0) as LinearLayout).setPadding(ui.px(56), ui.px(if (on) 16 else 12), ui.px(700), ui.px(8))
        for ((i, c) in f.itens.withIndex()) {
            val w = if (c === focado) 228 else if (on) 200 else 150
            c.estado(w, c === focado)
            (c.layoutParams as LinearLayout.LayoutParams).leftMargin = if (i == 0) 0 else ui.px(if (on) 20 else 16)
        }
        f.todos?.let { t ->
            t.layoutParams = LinearLayout.LayoutParams(ui.px(132), ui.px(if (on) 300 else 225)).apply { leftMargin = ui.px(if (on) 20 else 16) }
        }
    }

    private fun aoFocar(novo: View?) {
        if (modo != "inicio" || fileiras.isEmpty() || novo == null) return
        val f = fileiras.firstOrNull { dentro(novo, it.secao) }
        val n = f?.n ?: -1
        val anterior = fileiras.getOrNull(ativa)
        if (anterior != null && anterior !== f) tamanhos(anterior, false, null)
        ativa = n
        if (f == null) return
        tamanhos(f, true, novo)
        // Depois do layout: a fileira sobe para o topo e o item vai para 56 da borda.
        novo.post {
            rolaInicio?.scrollTo(0, f.secao.top)
            var x = 0; var v: View = novo
            while (v.parent !== f.fila.getChildAt(0) && v.parent is View) v = v.parent as View
            x = v.left
            f.fila.scrollTo(maxOf(0, x - ui.px(56)), 0)
        }
    }

    // ------------------------------------------------------- Continuar assistindo

    private suspend fun continuar(): View? {
        if (!carregarAndamento()) return null
        val raiz = FrameLayout(app)
        val cab = ui.linha(22)
        cab.addView(ui.texto("Continuar assistindo", 34, 600, Cor.CREME, 1, 44))
        cab.addView(ui.texto(if (andamento.size == 1) "1 título" else "${andamento.size} títulos", 18, 400, Cor.TEXTO3, 1))
        raiz.addView(cab, FrameLayout.LayoutParams(Ui.WRAP, ui.px(44)).apply { leftMargin = ui.px(56); topMargin = ui.px(8) })
        val lista = ui.coluna(0).apply { setPadding(ui.px(42), 0, ui.px(42), 0) }
        for ((i, a) in andamento.withIndex()) {
            val l = ui.linha(12)
            val b = ui.linhaLista { tocarAndamento(a) }.apply {
                tag = "c-" + a.path
                setPadding(ui.px(14), ui.px(10), ui.px(14), ui.px(10))
                contentDescription = a.t.t + ", " + a.sub
            }
            val img = ui.capa(60, 90); Rede.carregar(img, a.t.capa)
            b.addView(img, ui.lp(ui.px(60), ui.px(90)))
            val txt = ui.coluna(0)
            txt.addView(ui.texto(a.t.t, 23, 600, Cor.TEXTO, 1, 29), ui.lp(Ui.MATCH, Ui.WRAP))
            val sub = if (a.s != null) "Temporada ${a.s}, episódio ${a.e}" else a.t.sub
            txt.addView(ui.texto(sub, 18, 400, Cor.TEXTO2, 1, 24), ui.lp(Ui.MATCH, Ui.WRAP))
            txt.addView(ui.linha(16).apply {
                addView(BarraV(ui, if (a.dur > 0) (a.pos / a.dur).toFloat() else 0f, Cor.BORDA), ui.lp(ui.px(420), ui.px(5)))
                addView(ui.texto(faltaP(a.pos, a.dur), 18, 400, Cor.TEXTO2, 1))
            }, ui.lp().apply { topMargin = ui.px(8) })
            b.addView(txt, ui.lp(0, Ui.WRAP).apply { weight = 1f; leftMargin = ui.px(20) })
            b.addView(ui.texto(a.quando, 18, 400, Cor.TEXTO2, 1), ui.lp().apply { leftMargin = ui.px(20) })
            ui.pintarLista(b)
            l.addView(b, ui.lp(0, Ui.WRAP).apply { weight = 1f })
            l.addView(ui.botaoTexto("Já assisti") { marcarAndamento(i, a, true) }.apply { tag = "cv-" + a.path })
            l.addView(ui.botaoTexto("Remover") { marcarAndamento(i, a, false) }.apply { tag = "cr-" + a.path })
            lista.addView(l, ui.lp(Ui.MATCH, Ui.WRAP).apply { bottomMargin = ui.px(4) })
        }
        if (andamento.isEmpty()) {
            lista.addView(ui.coluna(20).apply {
                setPadding(ui.px(14), ui.px(24), ui.px(14), ui.px(24))
                addView(ui.texto("Nada pela metade. Escolha algo para assistir.", 22, 400, Cor.TEXTO), ui.lp())
                addView(ui.botaoTexto("Ir para o início") { aba("inicio") }.apply { tag = "c-ini" }, ui.lp())
            })
        }
        raiz.addView(RolaMin(app, 14, 14).apply { setPadding(0, 0, 0, ui.px(40)); addView(lista) },
            FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { topMargin = ui.px(64) })
        return raiz
    }

    private fun tocarAndamento(a: Andamento) {
        if (a.s != null) app.abrir(TelaSerie(app, a.t.path, a.path, tocarJa = true))
        else app.abrir(TelaFicha(app, a.t.path, tocarJa = true))
    }

    /** "Ja assisti" marca como visto; "Remover" tira do Continuar. O foco vai para o seguinte. */
    private fun marcarAndamento(i: Int, a: Andamento, visto: Boolean) {
        app.lifecycleScope.launch {
            Rede.post("/api/watched", JSONObject().put("path", a.path).put("on", visto))
            val prox = andamento.getOrNull(i + 1) ?: andamento.getOrNull(i - 1)
            Catalogo.carregar(app, forcar = true)
            mostrar(prox?.let { "c-" + it.path })
        }
    }

    // ------------------------------------------------------------------ Grades

    private fun grade(): View {
        val col = lista?.takeIf { it.tipo == "col" }?.let { l -> Catalogo.colecoes.firstOrNull { it.first == l.valor } }
        var base: List<Titulo> = when (modo) {
            "lista" -> when (lista?.tipo) {
                "pes" -> Catalogo.az(Catalogo.itens.filter { t -> t.equipe().any { it.first == lista?.valor } })
                "col" -> col?.second?.mapNotNull { Catalogo.porPath[it] }.orEmpty()
                else -> Catalogo.az(Catalogo.itens.filter { lista?.valor in it.generos })
            }
            "series" -> Catalogo.doTipo("serie")
            "shows" -> Catalogo.doTipo("show")
            else -> Catalogo.doTipo("filme")
        }
        val generos = if (modo == "filmes") base.flatMap { it.generos }.distinct()
            .sortedWith(java.text.Collator.getInstance(java.util.Locale("pt", "BR"))) else emptyList()
        if (modo == "filmes" && filtro == "#") base = base.filter { !it.visto }
        else if (modo == "filmes" && filtro.isNotEmpty()) base = base.filter { filtro in it.generos }
        val nome = if (modo == "lista") lista?.valor.orEmpty() else mapOf("filmes" to "Filmes", "series" to "Séries", "shows" to "Shows")[modo].orEmpty()

        val raiz = FrameLayout(app)
        val cab = ui.linha(22)
        cab.addView(ui.texto(nome, 34, 600, Cor.CREME, 1, 44), ui.lp())
        cab.addView(ui.texto(if (base.size == 1) "1 título" else "${base.size} títulos", 18, 400, Cor.TEXTO3, 1), ui.lp())
        if (generos.isNotEmpty()) {
            val chips = ui.linha(10).apply { setPadding(ui.px(8), ui.px(8), ui.px(8), ui.px(8)) }
            for (g in listOf("", "#") + generos) {
                chips.addView(ui.chip(if (g == "#") "Não vistos" else g.ifEmpty { "Todos" }, filtro == g) {
                    filtro = g
                    app.lifecycleScope.launch { mostrar("fil-$g") }
                }.apply { tag = "fil-$g" })
            }
            cab.addView(HorizontalScrollView(app).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(chips) },
                ui.lp(0, Ui.WRAP).apply { weight = 1f })
        }
        raiz.addView(cab, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { leftMargin = ui.px(56); rightMargin = ui.px(56); topMargin = ui.px(8) })

        val larg = ui.px(1280 - 92 - 56 - 12)
        val itens = base.map { t -> itemGrade(t) }
        val g = ui.grade(6, 20, 20, itens, larg).apply { setPadding(ui.px(56), ui.px(12), ui.px(12), ui.px(12)) }
        raiz.addView(RolaMin(app, 14, 84).apply { addView(g) },
            FrameLayout.LayoutParams(ui.px(1280 - 92), Ui.MATCH).apply { topMargin = ui.px(66) })
        if (base.isEmpty()) raiz.addView(ui.texto("Nada aqui ainda.", 22, 400, Cor.TEXTO2),
            FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = ui.px(56); topMargin = ui.px(86) })

        if (col == null && base.size >= 7) {
            val letras = ui.coluna(6)
            for (x in base.map { Catalogo.letra(it) }.distinct()) {
                letras.addView(ui.focavel(4, {
                    base.firstOrNull { Catalogo.letra(it) == x }?.let { raiz.findViewWithTag<View>("g-" + it.path)?.requestFocus() }
                }).apply {
                    tag = "let-$x"
                    addView(ui.texto(x, 21, 600, Cor.TEXTO2, 1).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                }, ui.lp(ui.px(44), ui.px(40)))
            }
            raiz.addView(RolaMin(app, 14, 14).apply { addView(letras) },
                FrameLayout.LayoutParams(ui.px(44), Ui.MATCH, Gravity.END).apply { rightMargin = ui.px(34); topMargin = ui.px(74) })
        }
        return raiz
    }

    /** Capa 2:3 e, embaixo, o nome so no item com foco (66 px reservados). */
    private fun itemGrade(t: Titulo): View {
        val c = ui.coluna(0)
        val capa = CapaV(ui, t, 170, 255)
        val q = ui.focavel(3, { abrir(t) }).apply {
            tag = "g-" + t.path
            contentDescription = t.t + if (t.visto) ", visto" else if (t.parcial.isNotEmpty()) ", ${t.vistos} de ${t.total} episódios vistos" else ""
            addView(capa, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        val nome = ui.texto(t.t, 18, 400, Cor.TEXTO_LISTA, 2, 23).apply { visibility = View.INVISIBLE; setPadding(0, ui.px(10), 0, 0) }
        q.setOnFocusChangeListener { _, f -> capa.foco(f); nome.visibility = if (f) View.VISIBLE else View.INVISIBLE }
        c.addView(q, ui.lp(Ui.MATCH, ui.px(255)))
        c.addView(nome, ui.lp(Ui.MATCH, ui.px(66)))
        return c
    }

    // ---------------------------------------------------------------- Explorar

    private fun explorar(): View {
        val col = ui.coluna(0).apply { setPadding(ui.px(56), ui.px(8), ui.px(56), 0) }
        val larg = ui.px(1280 - 112)
        if (!Catalogo.infantil && Catalogo.colecoes.isNotEmpty()) {
            col.addView(ui.h2("Coleções"), ui.lp().apply { bottomMargin = ui.px(14) })
            val cards = Catalogo.colecoes.map { (nome, paths) ->
                ui.focavel(3, { ir("lista", Lista("col", nome)) }).apply {
                    tag = "col-$nome"
                    background = ui.caixa(Cor.SUPERFICIE, 3)
                    contentDescription = nome
                    val l = ui.linha(0)
                    for (p in paths.take(3)) {
                        val img = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Cor.PAINEL) }
                        Rede.carregar(img, Catalogo.porPath[p]?.capa)
                        l.addView(img, ui.lp(ui.px(112), ui.px(222)))
                    }
                    val txt = FrameLayout(app).apply { setPadding(ui.px(22), ui.px(22), ui.px(22), ui.px(22)) }
                    txt.addView(ui.texto(nome, 26, 600, Cor.CREME, 3, 30), FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
                    txt.addView(ui.texto("${paths.size} filmes", 18, 400, Cor.TEXTO2, 1), FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM))
                    l.addView(txt, ui.lp(0, Ui.MATCH).apply { weight = 1f })
                    addView(l, FrameLayout.LayoutParams(Ui.MATCH, ui.px(222)))
                    ui.arredondar(l, 3)
                }.also { it.layoutParams = LinearLayout.LayoutParams(Ui.MATCH, ui.px(222)) }
            }
            col.addView(ui.grade(2, 24, 24, cards.map { wrapAlt(it, 222) }, larg), ui.lp(Ui.MATCH, Ui.WRAP).apply { bottomMargin = ui.px(30) })
        }
        col.addView(ui.h2("Gêneros"), ui.lp().apply { bottomMargin = ui.px(14) })
        val usadas = HashSet<String>()
        val gens = Catalogo.generos().map { g ->
            val l = Catalogo.itens.filter { g in it.generos }
            val d = l.firstOrNull { it.path !in usadas } ?: l.first()
            usadas += d.path
            ui.focavel(4, { ir("lista", Lista("gen", g)) }).apply {
                tag = "gen-$g"
                contentDescription = "$g, ${l.size}"
                background = android.graphics.drawable.LayerDrawable(arrayOf(ui.caixa(0xA6000000.toInt(), 4), ui.caixa(Cor.PAINEL, 4)))
                    .apply { setLayerInset(0, 0, ui.px(3), 0, 0); setLayerInset(1, 0, 0, 0, ui.px(3)) }
                val linha = ui.linha(0)
                val img = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                Rede.carregar(img, d.capa)
                linha.addView(img, ui.lp(ui.px(64), ui.px(84)))
                linha.addView(ui.texto(g, 20, 600, Cor.TEXTO, 2, 24).apply { setPadding(ui.px(14), 0, ui.px(14), 0) }, ui.lp(0, Ui.WRAP).apply { weight = 1f })
                linha.addView(ui.texto(l.size.toString(), 18, 400, Cor.TEXTO2, 1).apply { setPadding(0, 0, ui.px(16), 0) })
                ui.arredondar(linha, 4)
                addView(linha, FrameLayout.LayoutParams(Ui.MATCH, ui.px(84)))
            }
        }
        col.addView(ui.grade(4, 18, 18, gens.map { wrapAlt(it, 87) }, larg), ui.lp(Ui.MATCH, Ui.WRAP))
        return RolaMin(app, 14, 14).apply { setPadding(0, 0, 0, ui.px(48)); addView(col) }
    }

    private fun wrapAlt(v: View, alt: Number): View = FrameLayout(app).apply {
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v, FrameLayout.LayoutParams(Ui.MATCH, ui.px(alt)))
    }

    // ------------------------------------------------------------------ Buscar

    private var campo: TextView? = null
    private var resultados: FrameLayout? = null

    private fun buscar(): View {
        val raiz = ui.linha(40, Gravity.TOP).apply { setPadding(ui.px(56), ui.px(8), 0, 0) }
        val esq = ui.coluna(16)
        val caixa = ui.linha(0).apply {
            background = ui.caixa(Cor.PAINEL, 4, Cor.BORDA, 1)
            setPadding(ui.px(18), 0, ui.px(18), 0)
        }
        campo = ui.texto(busca, 27, 600, Cor.TEXTO, 1).apply { ellipsize = android.text.TextUtils.TruncateAt.START }
        caixa.addView(campo, ui.lp())
        caixa.addView(View(app).apply { setBackgroundColor(Cor.VERMELHO) }, ui.lp(ui.px(3), ui.px(32)).apply { leftMargin = ui.px(3) })
        esq.addView(caixa, ui.lp(Ui.MATCH, ui.px(64)))
        val teclas = ("abcdefghijklmnopqrstuvwxyz1234567890").map { c ->
            tecla(c.uppercase(), "k-$c", 22) { digitar(busca + c) }
        }
        esq.addView(ui.grade(6, 8, 8, teclas, ui.px(372)), ui.lp(Ui.MATCH, Ui.WRAP))
        val extras = listOf(
            tecla("Espaço", "k-esp", 19) { digitar("$busca ") },
            tecla("Apagar", "k-apg", 19) { digitar(busca.dropLast(1)) },
            tecla("Limpar", "k-lim", 19) { digitar("") },
        )
        esq.addView(ui.grade(3, 8, 8, extras, ui.px(372)), ui.lp(Ui.MATCH, Ui.WRAP))
        raiz.addView(esq, ui.lp(ui.px(372), Ui.WRAP))
        resultados = FrameLayout(app)
        raiz.addView(resultados, ui.lp(0, Ui.MATCH).apply { weight = 1f })
        mostrarResultados()
        return raiz
    }

    private fun tecla(nome: String, tag: String, tam: Number, acao: () -> Unit): View = ui.focavel(4, acao).apply {
        this.tag = tag
        background = ui.caixa(Cor.SUPERFICIE, 4)
        addView(ui.texto(nome, tam, 500, Cor.TEXTO, 1).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, ui.px(52)))
    }.also { it.minimumHeight = ui.px(52) }

    private fun digitar(novo: String) {
        busca = novo.take(24)
        campo?.text = busca
        mostrarResultados()
    }

    private fun mostrarResultados() {
        val box = resultados ?: return
        val r = Catalogo.buscar(busca)
        val q = busca.trim()
        val titulo = when {
            q.isEmpty() -> "Adicionados recentemente"
            r.isEmpty() -> "Nenhum título com esse nome"
            r.size == 1 -> "1 resultado"
            else -> "${r.size} resultados"
        }
        val col = ui.coluna(0)
        col.addView(ui.h2(titulo).apply { setPadding(ui.px(12), 0, 0, 0) }, ui.lp(Ui.MATCH, Ui.WRAP))
        val larg = ui.px(1280 - 56 - 372 - 40 - 12 - 56)
        val itens = r.map { t ->
            val c = ui.coluna(8)
            val capa = CapaV(ui, t, 171, 256, barra = false)
            val alt = ((larg - ui.px(60)) / 4 * 1.5f).toInt()
            c.addView(ui.focavel(3, { abrir(t) }).apply {
                tag = "b-" + t.path
                contentDescription = t.t
                addView(capa, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                setOnFocusChangeListener { _, f -> capa.foco(f) }
            }, ui.lp(Ui.MATCH, alt))
            c.addView(ui.texto(t.t, 18, 500, Cor.TEXTO, 1, 22), ui.lp(Ui.MATCH, Ui.WRAP))
            c
        }
        col.addView(RolaMin(app, 14, 40).apply {
            addView(ui.grade(4, 20, 20, itens, larg).apply { setPadding(ui.px(12), ui.px(14), ui.px(56), ui.px(40)) })
        }, ui.lp(Ui.MATCH, Ui.MATCH))
        box.removeAllViews()
        box.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }
}

/**
 * Cartao do Inicio. Parado: so a capa (150 ou 200 de largura). Com foco: capa
 * de 228 e, ao lado, o painel com titulo, ano e generos, sinopse e — no
 * Continuar — o relogio LED com o tempo que falta. Tudo em 590 x 342.
 */
@SuppressLint("ViewConstructor")
class CartaoFila(private val ui: Ui, val t: Titulo, val a: Andamento?, private val comBarra: Boolean, acao: () -> Unit) : FrameLayout(ui.ctx) {
    private val capa: CapaV
    private val painel: LinearLayout
    private val tituloV: TextView

    init {
        isFocusable = true
        isClickable = true
        foreground = AnelFora(ui, 3f, 3f)
        naoCortar(this)
        setOnClickListener { acao() }
        contentDescription = t.t + if (t.visto) ", visto" else if (t.parcial.isNotEmpty()) ", ${t.vistos} de ${t.total} episódios vistos" else ""
        capa = CapaV(ui, t, 150, 225, barra = false)
        if (comBarra && a != null && a.dur > 0) {
            capa.addView(BarraV(ui, (a.pos / a.dur).toFloat(), Cor.TRILHO).apply { tag = "barra" },
                LayoutParams(LayoutParams.MATCH_PARENT, ui.px(6), Gravity.BOTTOM))
        }
        addView(capa, LayoutParams(ui.px(150), ui.px(225)))
        painel = ui.coluna(10).apply { setPadding(ui.px(24), ui.px(20), ui.px(24), ui.px(20)); visibility = GONE }
        val longo = t.t.length > 22
        tituloV = ui.texto(t.t, if (longo) 28 else 35, 600, Cor.CREME, 2, if (longo) 32 else 38)
        painel.addView(tituloV, ui.lp(Ui.MATCH, Ui.WRAP))
        painel.addView(ui.texto(a?.sub ?: t.sub, 18, 400, Cor.TEXTO2, 1, 25), ui.lp(Ui.MATCH, Ui.WRAP))
        painel.addView(ui.texto(t.sinopse, 18, 400, Cor.TEXTO, if (a != null && comBarra) 4 else 6, 25), ui.lp(Ui.MATCH, 0).apply { weight = 1f })
        if (a != null && comBarra) {
            val caixa = ui.linha(0).apply {
                background = ui.caixa(0xFF050506.toInt(), 4, Cor.BORDA, 1)
                setPadding(ui.px(14), ui.px(11), ui.px(14), ui.px(11))
                addView(Led(ui, 26).apply { texto = hms(a.pos) }, ui.lp())
                addView(View(ui.ctx), ui.lp(0, 1).apply { weight = 1f })
                addView(ui.texto(faltaP(a.pos, a.dur), 18, 400, Cor.TEXTO2, 1))
            }
            painel.addView(caixa, ui.lp(Ui.MATCH, Ui.WRAP))
        }
        addView(painel, LayoutParams(ui.px(590 - 228), ui.px(342)).apply { leftMargin = ui.px(228) })
        ui.arredondar(capa, 3)
    }

    fun estado(w: Int, aberto: Boolean) {
        val h = (w * 1.5f).toInt()
        layoutParams = LinearLayout.LayoutParams(ui.px(if (aberto) 590 else w), ui.px(h))
        capa.layoutParams = LayoutParams(ui.px(w), ui.px(h))
        painel.visibility = if (aberto) VISIBLE else GONE
        background = if (aberto) ui.caixa(Cor.SUPERFICIE, 3) else null
        capa.foco(aberto)
        capa.findViewWithTag<View>("barra")?.visibility = if (aberto) GONE else VISIBLE
    }
}
