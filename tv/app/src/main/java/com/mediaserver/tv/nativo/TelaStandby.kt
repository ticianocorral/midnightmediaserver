package com.mediaserver.tv.nativo

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Espera: depois de um minuto sem tecla, a tela escurece e mostra a hora no
 * relogio LED (12 h, com AM/PM e os dois-pontos piscando) e uma sugestao
 * "Porque voce comecou X", trocando a cada 10 s e mudando de lugar para nao
 * marcar a tela. OK abre a ficha; qualquer outra tecla volta.
 */
class TelaStandby(app: NativoActivity) : Tela(app) {
    private val led = Led(ui, 72).apply { piscar = true }
    private val ap = ui.texto("", 22, 700, Cor.LED, 1, 16)
    private val capa = ImageView(app).apply { scaleType = ImageView.ScaleType.CENTER_CROP; ui.arredondar(this, 3) }
    private val motivo = ui.texto("", 20, 400, Cor.TEXTO2, 1)
    private val titulo = ui.texto("", 40, 600, Cor.CREME, 2, 45)
    private val sub = ui.texto("", 20, 400, Cor.TEXTO_LISTA, 1)
    private val bloco = ui.linha(64)
    private var lista: List<Titulo> = emptyList()
    private var base: Titulo? = null
    private var n = 0
    private val relogio = Handler(Looper.getMainLooper())
    private val tique = object : Runnable {
        override fun run() {
            hora()
            n++
            if (n % 10 == 0) sugestao()
            relogio.postDelayed(this, 1000)
        }
    }

    override val view: View = FrameLayout(app).apply {
        setBackgroundColor(0xFF000000.toInt())
        val txt = ui.coluna(14)
        txt.addView(ui.linha(8, Gravity.BOTTOM).apply { addView(led, ui.lp()); addView(ap, ui.lp()) }, ui.lp())
        txt.addView(motivo, ui.lp().apply { topMargin = ui.px(40) })
        txt.addView(titulo, ui.lp(Ui.MATCH, Ui.WRAP))
        txt.addView(sub, ui.lp(Ui.MATCH, Ui.WRAP))
        txt.addView(ui.texto("OK abre a ficha. Qualquer outra tecla volta.", 18, 400, Cor.TEXTO3, 1), ui.lp().apply { topMargin = ui.px(34) })
        bloco.gravity = Gravity.CENTER_VERTICAL
        bloco.addView(capa, ui.lp(ui.px(340), ui.px(510)))
        bloco.addView(txt, ui.lp(0, Ui.WRAP).apply { weight = 1f })
        addView(bloco, FrameLayout.LayoutParams(ui.px(980), Ui.WRAP).apply { topMargin = ui.px(105); leftMargin = ui.px(110) })
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { relogio.post(tique) }
            override fun onViewDetachedFromWindow(v: View) { relogio.removeCallbacks(tique) }
        })
    }

    override fun aoMostrar() {
        hora()
        app.lifecycleScope.launch {
            if (Catalogo.carregar(app) == null) return@launch
            val r = Rede.get("/api/continue-watching").lista()
            val primeiro = (0 until r.length()).firstNotNullOfOrNull { i ->
                val p = r.getJSONObject(i).optString("path")
                Catalogo.porPath[p] ?: Catalogo.seriePorEpisodio(p)
            }
            base = primeiro ?: Catalogo.recentes().firstOrNull()
            lista = base?.let { b -> Catalogo.sugestoes(b).map { it.first }.take(8) }.orEmpty()
                .ifEmpty { Catalogo.recentes().take(8) }
            sugestao(primeira = true)
        }
    }

    private fun hora() {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        led.texto = "%2d:%02d".format(if (h % 12 == 0) 12 else h % 12, c.get(Calendar.MINUTE))
        ap.text = if (h < 12) "AM" else "PM"
        led.contentDescription = led.texto.trim() + " " + ap.text
    }

    private var sb = 0
    private fun sugestao(primeira: Boolean = false) {
        if (lista.isEmpty()) return
        if (!primeira) sb++
        val d = lista[sb % lista.size]
        Rede.carregar(capa, d.capa)
        motivo.text = base?.let { "Porque você começou ${it.t}" }.orEmpty()
        titulo.text = d.t
        sub.text = d.sub
        bloco.layoutParams = (bloco.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = ui.px(if (sb % 2 == 1) 190 else 110) }
    }

    override fun tecla(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_UP) return true
        val ok = e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER || e.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        val d = lista.getOrNull(sb % maxOf(1, lista.size))
        app.voltar()
        if (ok && d != null) {
            if (d.serie) app.abrir(TelaSerie(app, d.path)) else app.abrir(TelaFicha(app, d.path))
        }
        return true
    }
}
