package com.mediaserver.tv.nativo

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Ficha do filme: capa, dados do NFO, Assistir / Continuar, Ja assisti e o elenco. */
class TelaFicha(app: NativoActivity, private val pasta: String) : Tela(app) {
    private val fundo = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.22f }
    private val corpo = FrameLayout(app)
    private var primeiroBotao: View? = null

    override val view: View = FrameLayout(app).apply {
        addView(fundo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        // Escurece da esquerda para a direita: o texto fica sempre legivel sobre o fanart.
        addView(View(app).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF20E0E10.toInt(), 0xD90E0E10.toInt(), 0x990E0E10.toInt()))
        }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(corpo, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun aoMostrar() = carregar(true)
    override fun recarregar() = carregar(false)

    private fun carregar(focar: Boolean) {
        app.lifecycleScope.launch {
            val d = async { Rede.get("/api/movie-detail?path=" + Rede.enc(pasta)) }
            val p = async { Rede.get("/api/progress?path=" + Rede.enc(pasta)) }
            val r = d.await()
            if (app.sessaoCaiu(r)) return@launch
            val det = r.json()
            montar(det, p.await().json())
            if (focar || app.currentFocus == null) primeiroBotao?.requestFocus()
        }
    }

    private fun texto(o: JSONObject?, k: String): String =
        o?.optString(k)?.takeIf { it.isNotEmpty() && it != "null" } ?: ""

    private fun montar(det: JSONObject, prog: JSONObject) {
        val nfo = det.optJSONObject("nfo")
        val solto = det.optBoolean("solto")
        val base = if (solto) texto(det, "base") else pasta
        val video = det.optJSONObject("video")
        val arquivo = video?.let { if (solto) pasta else "$pasta/${it.optString("Name")}" }
        val legenda = det.optJSONObject("subtitle")?.let { "$base/${it.optString("Name")}" }
        val capaArq = det.optJSONObject("poster")?.let { "$base/${it.optString("Name")}" }
        val fanart = det.opt("fanart")
        val fanartArq = when (fanart) {
            is JSONObject -> "$base/${fanart.optString("Name")}"
            is String -> if (fanart.isNotEmpty() && fanart != "null") (if (fanart.contains('/')) fanart else "$base/$fanart") else null
            else -> null
        }
        Rede.carregar(fundo, (fanartArq ?: capaArq)?.let { Rede.imagem(it) })
        val titulo = texto(nfo, "title").ifEmpty { texto(det, "title") }.ifEmpty { pasta.substringAfterLast('/') }
        val visto = prog.optBoolean("watched", det.optBoolean("watched"))
        val pos = prog.optDouble("position", 0.0)
        val dur = prog.optDouble("duration", 0.0)

        val linha = ui.linha(48, Gravity.TOP).apply { setPadding(ui.px(72), ui.px(64), ui.px(72), ui.px(48)) }
        val capa = ui.capa(300, 450)
        Rede.carregar(capa, capaArq?.let { Rede.imagem(it) })
        linha.addView(capa, ui.lp(ui.px(300), ui.px(450)))

        val col = ui.coluna(0)
        col.addView(ui.texto(titulo, 44, 600, Cor.CREME, 2, 50))
        val orig = texto(nfo, "originaltitle")
        if (orig.isNotEmpty() && !orig.equals(titulo, true)) {
            col.addView(ui.texto(orig, 19, 400, Cor.TEXTO3, 1), ui.lp().apply { topMargin = ui.px(6) })
        }
        val meta = listOfNotNull(
            texto(nfo, "year").ifEmpty { texto(det, "year") }.takeIf { it.isNotEmpty() },
            texto(nfo, "runtime").toIntOrNull()?.let { tempo(it * 60L) },
            texto(nfo, "mpaa").takeIf { it.isNotEmpty() },
            (nfo?.optJSONArray("country")?.let { c -> (0 until minOf(c.length(), 2)).joinToString(", ") { c.optString(it) } }
                ?: texto(nfo, "country")).takeIf { it.isNotEmpty() },
            nfo?.optJSONArray("genres")?.let { g -> (0 until minOf(g.length(), 3)).joinToString(", ") { g.optString(it) } }?.takeIf { it.isNotEmpty() },
        ).joinToString("  ·  ")
        if (meta.isNotEmpty()) col.addView(ui.texto(meta, 19, 500, Cor.TEXTO2), ui.lp().apply { topMargin = ui.px(14) })
        val tag = texto(nfo, "tagline")
        if (tag.isNotEmpty()) col.addView(ui.texto(tag, 20, 500, Cor.CREME, 2), ui.lp().apply { topMargin = ui.px(20) })
        val sinopse = texto(nfo, "plot").ifEmpty { texto(nfo, "outline") }
        if (sinopse.isNotEmpty()) col.addView(ui.texto(sinopse, 19, 400, Cor.TEXTO, 5, 28).apply { maxWidth = ui.px(780) },
            ui.lp().apply { topMargin = ui.px(14) })
        val dir = nfo?.optJSONArray("directors")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }.orEmpty()
            .ifEmpty { texto(nfo, "director") }
        val estudio = nfo?.optJSONArray("studios")?.let { a -> (0 until minOf(a.length(), 2)).joinToString(", ") { a.optString(it) } }.orEmpty()
        val creditos = listOfNotNull(dir.takeIf { it.isNotEmpty() }?.let { "Direção: $it" },
            estudio.takeIf { it.isNotEmpty() }?.let { "Estúdio: $it" }).joinToString("     ")
        if (creditos.isNotEmpty()) col.addView(ui.texto(creditos, 17, 400, Cor.TEXTO2, 1), ui.lp().apply { topMargin = ui.px(14) })

        val botoes = ui.linha(14)
        primeiroBotao = null
        if (arquivo != null) {
            val midia = Midia(arquivo, pasta, titulo, texto(nfo, "year"), legenda, capaArq)
            if (pos > 5 && !visto) {
                val b = ui.botao("Continuar de " + hms(pos), true) { app.lifecycleScope.launch { tocar(app, listOf(midia), pos.toLong()) } }
                botoes.addView(b); primeiroBotao = b
            }
            val b2 = ui.botao(if (pos > 5 && !visto) "Do começo" else "Assistir", primeiroBotao == null) {
                app.lifecycleScope.launch { tocar(app, listOf(midia), 0) }
            }
            botoes.addView(b2)
            if (primeiroBotao == null) primeiroBotao = b2
        }
        val bv = ui.botao(if (visto) "✓ Visto" else "Marcar como visto") {
            app.lifecycleScope.launch {
                Rede.post("/api/watched", JSONObject().put("path", pasta).put("on", !visto))
                carregar(false)
                primeiroBotao?.requestFocus()
            }
        }
        botoes.addView(bv)
        if (primeiroBotao == null) primeiroBotao = bv
        if (dur > 0 && pos > 5 && !visto) {
            col.addView(ui.linha(12).apply {
                addView(ui.barra((pos / dur).toFloat(), 240, 5))
                addView(ui.texto(falta(pos, dur), 16, 400, Cor.TEXTO2))
            }, ui.lp().apply { topMargin = ui.px(22) })
        }
        col.addView(botoes, ui.lp().apply { topMargin = ui.px(if (dur > 0 && pos > 5 && !visto) 14 else 28) })

        val atores = nfo?.optJSONArray("actors")
        if (atores != null && atores.length() > 0) {
            col.addView(tituloSecao(ui, "Elenco"), ui.lp().apply { topMargin = ui.px(34) })
            val fila = ui.linha(14, Gravity.TOP).apply { setPadding(ui.px(4), ui.px(4), ui.px(4), ui.px(4)) }
            for (i in 0 until minOf(atores.length(), 20)) {
                val a = atores.getJSONObject(i)
                val foto = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Cor.SUPERFICIE); ui.arredondar(this, 3) }
                val thumb = texto(a, "thumb")
                Rede.carregar(foto, when {
                    thumb.startsWith("http") -> null     // foto da internet: o app nao sai da rede da casa
                    thumb.isNotEmpty() -> Rede.imagem(if (thumb.contains('/')) thumb else "$base/$thumb")
                    else -> null
                })
                val q = ui.focavel(4).apply {
                    contentDescription = texto(a, "name") + ", " + texto(a, "role")
                    addView(foto, FrameLayout.LayoutParams(ui.px(96), ui.px(128)))
                    if (thumb.isEmpty() || thumb.startsWith("http")) addView(ui.texto(iniciais(texto(a, "name")), 28, 600, Cor.TEXTO3).apply { gravity = Gravity.CENTER },
                        FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                }
                fila.addView(ui.coluna(6).apply {
                    addView(q, ui.lp(ui.px(96), ui.px(128)))
                    addView(ui.texto(texto(a, "name"), 15, 500, Cor.TEXTO, 2).apply { maxWidth = ui.px(104) })
                    addView(ui.texto(texto(a, "role"), 14, 400, Cor.TEXTO3, 1).apply { maxWidth = ui.px(104) })
                })
            }
            col.addView(HorizontalScrollView(app).apply { isHorizontalScrollBarEnabled = false; addView(fila) },
                ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = ui.px(10); leftMargin = -ui.px(4) })
        }
        linha.addView(col, ui.lp(0, Ui.WRAP).apply { weight = 1f })
        corpo.removeAllViews()
        corpo.addView(ScrollView(app).apply { isVerticalScrollBarEnabled = false; addView(linha) })
    }

    private fun iniciais(n: String) = n.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()

}
