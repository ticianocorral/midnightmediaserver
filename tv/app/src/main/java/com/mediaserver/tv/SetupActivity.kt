package com.mediaserver.tv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Escolha do servidor: o que a varredura achou, ou um endereco digitado. */
class SetupActivity : AppCompatActivity() {

    private lateinit var estado: TextView
    private lateinit var achados: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        estado = findViewById(R.id.estado)
        achados = findViewById(R.id.achados)

        val manual = findViewById<EditText>(R.id.manual)
        findViewById<Button>(R.id.conectar).setOnClickListener {
            conectar(Servidor.normalizar(manual.text.toString()))
        }
        findViewById<Button>(R.id.procurar).setOnClickListener { varrer() }

        varrer()
    }

    private fun varrer() {
        achados.removeAllViews()
        estado.setText(R.string.procurando)
        lifecycleScope.launch {
            // Primeiro o anuncio Bonjour do Mac: uma mensagem so na rede. A varredura
            // (um pedido para cada endereco da faixa) pesa no Wi-Fi de uma TV fraca, e
            // fica como ultimo recurso.
            var lista = Servidor.procurarViaBonjour(this@SetupActivity)
                ?.let { base -> Servidor.identificar(base)?.let { listOf(Servidor.Achado(base, it)) } }
                ?: emptyList()
            if (lista.isEmpty()) lista = Servidor.procurarDetalhado()
            if (lista.isEmpty()) {
                estado.setText(R.string.nenhum)
                return@launch
            }
            estado.text = getString(R.string.app_name)
            for (achado in lista) {
                achados.addView(botao(achado.base, achado.nome))
            }
            // Foco no primeiro achado: com controle remoto, nada pior do que
            // uma tela com opcoes e nenhuma delas selecionada.
            achados.getChildAt(0)?.requestFocus()
        }
    }

    private fun botao(base: String, nome: String = ""): View = Button(this).apply {
        // Com mais de um servidor na rede, o nome do computador e o que os distingue.
        val endereco = base.removePrefix("http://")
        text = if (nome.isEmpty()) endereco else "$nome ($endereco)"
        setOnClickListener { conectar(base) }
    }

    private fun conectar(base: String) {
        if (base.isEmpty()) return
        lifecycleScope.launch {
            if (!Servidor.responde(base)) {
                estado.setText(R.string.nenhum)
                return@launch
            }
            Servidor.salvar(this@SetupActivity, base, Servidor.identificar(base))
            // A tela inicial de cada versao do app (WebView ou nativa): quem abriu esta tela.
            packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it) }
            finish()
        }
    }
}
