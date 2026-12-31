package com.mediaserver.tv.nativo

import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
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
    private val principal = ui.coluna(0)

    override val view: View = raiz.apply {
        addView(principal.apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(Logo(ui, 60))
            addView(ui.texto("Quem está assistindo?", 40, 600, Cor.CREME).apply { setPadding(0, ui.px(44), 0, ui.px(44)) })
            addView(grade)
            addView(msg.apply { setPadding(0, ui.px(28), 0, 0) })
        }.let { Ajustar(ui, it) }, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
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
                val quadro = ui.focavel(4, { escolher(p) }, afastar = 4f, larg = 5f).apply {
                    addView(ImageView(app).apply { setImageResource(avatarRes(p.optString("avatar"))); ui.arredondar(this, 4) },
                        FrameLayout.LayoutParams(ui.px(180), ui.px(180)))
                    if (p.optBoolean("hasPin")) {
                        // Selo do PIN no canto, como no site.
                        addView(FrameLayout(app).apply {
                            background = ui.caixa(0xD90E0E10.toInt(), 4)
                            addView(ImageView(app).apply { setImageResource(R.drawable.cadeado) },
                                FrameLayout.LayoutParams(ui.px(22), ui.px(22), Gravity.CENTER))
                        }, FrameLayout.LayoutParams(ui.px(38), ui.px(38), Gravity.END or Gravity.BOTTOM).apply {
                            setMargins(0, 0, ui.px(8), ui.px(8))
                        })
                    }
                    contentDescription = p.optString("name") + if (p.optBoolean("hasPin")) ", com PIN" else ""
                }
                item.addView(quadro, ui.lp())
                item.addView(ui.texto(p.optString("name"), 24, 600).apply { gravity = Gravity.CENTER_HORIZONTAL; maxWidth = ui.px(180) }, ui.lp())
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
            setBackgroundColor(0xFC0E0E10.toInt())
            isClickable = true
            addView(ui.coluna(18).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(ui.texto("PIN de ${p.optString("name")}", 32, 600, Cor.CREME), ui.lp())
                addView(pontos, ui.lp())
                addView(teclado, ui.lp())
                addView(aviso, ui.lp())
            }, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
            isFocusableInTouchMode = false
            setOnKeyListener { _, code, ev ->
                if (ev.action == KeyEvent.ACTION_DOWN && code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                    tecla((code - KeyEvent.KEYCODE_0).toString()); true
                } else false
            }
        }
        // Caminho fixo das setas entre as teclas (grade 3 x 4, o vazio fica de fora).
        val teclas = (0 until teclado.childCount).map { teclado.getChildAt(it) }
        teclas.forEach { if (it.isFocusable) it.id = View.generateViewId() }
        fun em(l: Int, c: Int): View? = if (l in 0..3 && c in 0..2) teclas[l * 3 + c].takeIf { it.isFocusable } else null
        for (l in 0..3) for (c in 0..2) {
            val v = em(l, c) ?: continue
            v.nextFocusLeftId = (em(l, c - 1) ?: v).id
            v.nextFocusRightId = (em(l, c + 1) ?: v).id
            v.nextFocusUpId = (em(l - 1, c) ?: em(l - 1, c + 1) ?: v).id
            v.nextFocusDownId = (em(l + 1, c) ?: em(l + 1, c + 1) ?: v).id
        }
        // Os avatares continuam atras do teclado: sem isto as setas pulavam para eles
        // (e o 4 e o 6 ficavam inalcancaveis).
        principal.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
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
        principal.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    override fun voltar(): Boolean {
        if (pin == null) return false
        fecharPin(); msg.text = ""
        grade.getChildAt(0)?.let { (it as LinearLayout).getChildAt(0).requestFocus() }
        return true
    }
}
