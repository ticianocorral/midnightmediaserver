package com.mediaserver.tv.nativo

import android.graphics.Bitmap
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Primeira vez: a TV pede um codigo e espera alguem liberar no site (/tv),
 * ja logado como administrador. Ninguem digita senha no controle.
 */
class TelaParear(app: NativoActivity) : Tela(app) {
    private val qr = ImageView(app).apply { setBackgroundColor(0xFFFFFFFF.toInt()); setPadding(ui.px(12), ui.px(12), ui.px(12), ui.px(12)) }
    private val endereco = ui.texto("", 26, 600, Cor.CREME)
    private val codigo = ui.texto("······", 64, 600, Cor.CREME).apply { letterSpacing = 0.18f }
    private val estado = ui.texto("Pedindo um código ao servidor…", 18, 400, Cor.TEXTO3)
    private var tarefa: Job? = null
    private val trocar = ui.botao("Trocar de servidor") { app.trocarServidor() }

    override val view: View = FrameLayout(app).apply {
        val col = ui.coluna(0).apply { gravity = Gravity.CENTER_HORIZONTAL }
        // Cada item com a propria largura (WRAP): o padrao da coluna e ocupar a largura
        // dela toda, e com o botao como unico item WRAP a tela encolhia para a largura dele.
        col.addView(Logo(ui, 50), ui.lp())
        col.addView(ui.texto("Ligar esta TV ao seu servidor", 38, 600, Cor.CREME).apply { setPadding(0, ui.px(40), 0, ui.px(36)) }, ui.lp())
        col.addView(ui.linha(56, Gravity.TOP).apply {
            addView(qr, ui.lp(ui.px(240), ui.px(240)))
            addView(ui.coluna(10).apply {
                addView(ui.texto("No site do servidor, entrando como administrador (no computador ou no celular), abra", 20, 400, Cor.TEXTO2, 2).apply { maxWidth = ui.px(520) }, ui.lp())
                addView(endereco, ui.lp())
                addView(ui.texto("e digite o código abaixo. Ou aponte a câmera do celular para o QR.", 20, 400, Cor.TEXTO2, 2).apply { maxWidth = ui.px(520); setPadding(0, ui.px(12), 0, 0) }, ui.lp())
                addView(codigo, ui.lp())
                addView(estado, ui.lp())
            }, ui.lp())
        }, ui.lp())
        col.addView(trocar, ui.lp().apply { topMargin = ui.px(40) })
        addView(Ajustar(ui, col), FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun aoMostrar() {
        trocar.requestFocus()
        pedir()
    }

    private fun pedir() {
        tarefa?.cancel()
        tarefa = app.lifecycleScope.launch {
            val r = Rede.post("/api/tv/parear", JSONObject().put("nome", Build.MODEL ?: "TV"))
            if (!r.ok) {
                estado.text = if (r.codigo == 429) "Muitas TVs pedindo agora. Tentando de novo em 30 segundos."
                              else "O servidor não respondeu. Tentando de novo…"
                delay(if (r.codigo == 429) 30_000 else 5_000)
                pedir(); return@launch
            }
            val j = r.json()
            val cod = j.optString("codigo")
            val link = Rede.base + "/tv?c=" + cod
            endereco.text = Rede.base.removePrefix("http://") + "/tv"
            codigo.text = cod
            qr.setImageBitmap(gerarQr(link, ui.px(216)))
            estado.text = "O código vale 10 minutos."
            while (true) {
                delay(2_000)
                val e = Rede.post("/api/tv/parear/estado", JSONObject().put("id", j.optString("id")))
                when (e.json().optString("estado")) {
                    "aprovado" -> { app.trocar(TelaPerfis(app)); return@launch }
                    "expirado" -> { pedir(); return@launch }
                }
            }
        }
    }

    private fun gerarQr(texto: String, lado: Int): Bitmap {
        val m = QRCodeWriter().encode(texto, BarcodeFormat.QR_CODE, lado, lado, mapOf(EncodeHintType.MARGIN to 0))
        val px = IntArray(lado * lado) { i -> if (m[i % lado, i / lado]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return Bitmap.createBitmap(px, lado, lado, Bitmap.Config.ARGB_8888)
    }
}
