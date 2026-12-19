package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.mediaserver.tv.R
import kotlinx.coroutines.launch
import org.json.JSONObject

fun avatarRes(nome: String): Int = when (nome) {
    "a01" -> R.drawable.avatar_a01; "a02" -> R.drawable.avatar_a02; "a03" -> R.drawable.avatar_a03
    "a04" -> R.drawable.avatar_a04; "a05" -> R.drawable.avatar_a05; "a06" -> R.drawable.avatar_a06
    "a07" -> R.drawable.avatar_a07; "a08" -> R.drawable.avatar_a08; "a09" -> R.drawable.avatar_a09
    "a10" -> R.drawable.avatar_a10; "a11" -> R.drawable.avatar_a11; else -> R.drawable.avatar_a12
}

/** "Quem está assistindo?" — com o PIN de 4 números quando o perfil tem. */
class TelaPerfis(app: NativoActivity) : Tela(app) {
    private val grade = ui.linha(56, Gravity.TOP)
    private val msg = ui.texto("", 20, 400, 0xFFFF8A80.toInt())
    private val raiz = FrameLayout(app)
    private var pin: FrameLayout? = null

    override val view: View = raiz.apply {
        addView(ui.coluna(0).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(Logo(ui, 60))
            addView(ui.texto("Quem está assistindo?", 40, 600, Cor.CREME).apply { setPadding(0, ui.px(44), 0, ui.px(44)) })
            addView(grade)
            addView(msg.apply { setPadding(0, ui.px(28), 0, 0) })
        }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    override fun aoMostrar() = carregar()

    private fun carregar() {
        app.lifecycleScope.launch {
            val r = Rede.get("/api/profiles")
            if (app.sessaoCaiu(r)) return@launch
            val lista = r.json().optJSONArray("profiles") ?: return@launch
            grade.removeAllViews()
            for (i in 0 until lista.length()) {
                val p = lista.getJSONObject(i)
                val item = ui.coluna(18).apply { gravity = Gravity.CENTER_HORIZONTAL }
                val quadro = ui.focavel(6) { escolher(p) }.apply {
                    addView(ImageView(app).apply { setImageResource(avatarRes(p.optString("avatar"))); ui.arredondar(this, 4) },
                        FrameLayout.LayoutParams(ui.px(180), ui.px(180)))
                    contentDescription = p.optString("name")
                }
                item.addView(quadro)
                item.addView(ui.texto(p.optString("name"), 24, 600))
                grade.addView(item)
            }
            grade.getChildAt(0)?.let { (it as LinearLayout).getChildAt(0).requestFocus() }
        }
    }

    private fun escolher(p: JSONObject, digitos: String = "") {
        if (p.optBoolean("hasPin") && digitos.length < 4) { abrirPin(p); return }
        app.lifecycleScope.launch {
            val corpo = JSONObject().put("id", p.optString("id"))
            if (digitos.isNotEmpty()) corpo.put("pin", digitos)
            val r = Rede.post("/api/profiles/select", corpo)
            when {
                r.ok -> { fecharPin(); app.trocar(TelaCasa(app)) }
                r.json().optBoolean("precisaSenha") -> mostrar("Para sair do perfil infantil, troque de perfil pelo site.")
                r.codigo == 401 && digitos.isNotEmpty() -> { mostrar("PIN incorreto."); abrirPin(p) }
                else -> mostrar(r.erro.ifEmpty { "Não deu para entrar nesse perfil." })
            }
        }
    }

    private fun mostrar(t: String) { msg.text = t; pin?.let { (it.tag as? android.widget.TextView)?.text = t } }

    /** Teclado numerico na tela: as setas andam pelos numeros, e as teclas 0-9 do controle tambem valem. */
    private fun abrirPin(p: JSONObject) {
        fecharPin()
        var digitado = ""
        val pontos = ui.texto("○ ○ ○ ○", 40, 500, Cor.CREME).apply { letterSpacing = 0.1f }
        val aviso = ui.texto(msg.text, 18, 400, 0xFFFF8A80.toInt())
        fun tecla(t: String) {
            if (t == "⌫") digitado = digitado.dropLast(1) else if (digitado.length < 4) digitado += t
            pontos.text = (0 until 4).joinToString(" ") { if (it < digitado.length) "●" else "○" }
            if (digitado.length == 4) escolher(p, digitado)
        }
        val teclado = GridLayout(app).apply { columnCount = 3 }
        for (t in listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")) {
            val v: View = if (t.isEmpty()) View(app) else ui.focavel(4) { tecla(t) }.apply {
                background = ui.caixa(Cor.PAINEL)
                addView(ui.texto(t, 28, 600).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                contentDescription = if (t == "⌫") "Apagar" else t
            }
            teclado.addView(v, GridLayout.LayoutParams().apply {
                width = ui.px(84); height = ui.px(64); setMargins(ui.px(5), ui.px(5), ui.px(5), ui.px(5))
            })
        }
        val camada = FrameLayout(app).apply {
            tag = aviso
            setBackgroundColor(0xF00E0E10.toInt())
            isClickable = true
            addView(ui.coluna(18).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(ui.texto("PIN de ${p.optString("name")}", 32, 600, Cor.CREME))
                addView(pontos)
                addView(teclado)
                addView(aviso)
            }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
            isFocusableInTouchMode = false
            setOnKeyListener { _, code, ev ->
                if (ev.action == KeyEvent.ACTION_DOWN && code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    tecla((code - KeyEvent.KEYCODE_0).toString()); true
                } else false
            }
        }
        raiz.addView(camada, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        pin = camada
        teclado.getChildAt(0).requestFocus()
        // As teclas numericas chegam na view com foco: repassa para a camada.
        for (i in 0 until teclado.childCount) teclado.getChildAt(i).setOnKeyListener { _, code, ev ->
            if (ev.action == KeyEvent.ACTION_DOWN && code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                tecla((code - KeyEvent.KEYCODE_0).toString()); true
            } else false
        }
    }

    private fun fecharPin() {
        pin?.let { raiz.removeView(it) }
        pin = null
    }

    override fun voltar(): Boolean {
        if (pin == null) return false
        fecharPin(); msg.text = ""
        grade.getChildAt(0)?.let { (it as LinearLayout).getChildAt(0).requestFocus() }
        return true
    }
}
