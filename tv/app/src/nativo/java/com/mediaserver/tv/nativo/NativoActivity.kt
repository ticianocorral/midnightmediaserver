package com.mediaserver.tv.nativo

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mediaserver.tv.PlayerActivity
import com.mediaserver.tv.Servidor
import com.mediaserver.tv.SetupActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Uma tela do app. As telas ficam numa pilha: Voltar desempilha e devolve o foco. */
abstract class Tela(val app: NativoActivity) {
    val ui get() = app.ui
    abstract val view: View
    var focoSalvo: View? = null
    open fun aoMostrar() {}
    /** Voltou de outra tela ou do player: dados podem ter mudado (progresso, vistos). */
    open fun recarregar() {}
    /** true = a tela tratou o Voltar sozinha. */
    open fun voltar(): Boolean = false
}

/**
 * App nativo para a TV: a mesma conta e os mesmos dados do site, mas com telas
 * feitas para o controle remoto. Uma Activity so, com uma pilha de telas; o
 * filme toca na PlayerActivity, a mesma do app de sempre.
 */
class NativoActivity : AppCompatActivity() {
    lateinit var ui: Ui
    private lateinit var raiz: FrameLayout
    private val pilha = ArrayList<Tela>()
    private var noPlayer = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val base = Servidor.salvo(this) ?: run {
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }
        Rede.iniciar(applicationContext, base)
        ui = Ui(this)
        raiz = FrameLayout(this).apply { setBackgroundColor(Cor.FUNDO) }
        setContentView(raiz)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = voltar()
        })
        lifecycleScope.launch { decidir() }
    }

    /** Pareado? Com perfil? Ou o servidor sumiu? */
    suspend fun decidir() {
        if (!Rede.temSessao()) { trocar(TelaParear(this)); return }
        val r = Rede.get("/api/auth/status")
        when {
            r.codigo == 0 -> trocar(TelaErro(this))
            r.json().optBoolean("authenticated") -> trocar(TelaCasa(this))
            r.json().optBoolean("account") -> trocar(TelaPerfis(this))
            else -> { Rede.esquecerSessao(); trocar(TelaParear(this)) }
        }
    }

    /** Resposta de rota protegida que perdeu a sessao ou o perfil: volta ao comeco certo. */
    fun sessaoCaiu(r: Rede.Resposta): Boolean {
        if (r.codigo != 401) return false
        lifecycleScope.launch { decidir() }
        return true
    }

    fun abrir(t: Tela) {
        pilha.lastOrNull()?.let { atual ->
            atual.focoSalvo = currentFocus
            raiz.removeView(atual.view)
        }
        pilha.add(t)
        raiz.addView(t.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        t.aoMostrar()
    }

    fun trocar(t: Tela) {
        pilha.clear()
        raiz.removeAllViews()
        abrir(t)
    }

    fun voltar() {
        val atual = pilha.lastOrNull() ?: return finish()
        if (atual.voltar()) return
        if (pilha.size <= 1) { finish(); return }
        pilha.removeAt(pilha.size - 1)
        raiz.removeView(atual.view)
        val anterior = pilha.last()
        raiz.addView(anterior.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        anterior.focoSalvo?.requestFocus()
        anterior.recarregar()
    }

    /** Tamanho e cor da legenda escolhidos no player valem para o proximo filme. */
    private val player = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.let { d ->
            getSharedPreferences("player", 0).edit()
                .putInt("leg_tam", d.getIntExtra(PlayerActivity.EXTRA_LEG_TAM, 1))
                .putInt("leg_cor", d.getIntExtra(PlayerActivity.EXTRA_LEG_COR, 1))
                .apply()
        }
    }

    fun abrirPlayer(i: Intent) {
        noPlayer = true
        player.launch(i)
    }

    /**
     * Saiu do app (Home, outra entrada, TV em espera) sem ser para o player:
     * fecha de vez. Nada continua consultando o servidor ou piscando escondido —
     * numa TV fraca isso deixava o aparelho todo lento. Ao voltar, abre do zero.
     */
    override fun onStop() {
        super.onStop()
        if (!noPlayer && !isChangingConfigurations) finish()
    }

    override fun onResume() {
        super.onResume()
        if (noPlayer) {
            noPlayer = false
            // O player grava o progresso numa thread ao sair: espera ela chegar ao servidor.
            lifecycleScope.launch { delay(700); pilha.lastOrNull()?.recarregar() }
        }
    }

    fun trocarServidor() {
        Servidor.esquecer(this)
        Rede.esquecerSessao()
        startActivity(Intent(this, SetupActivity::class.java))
        finish()
    }
}

/** Servidor nao respondeu. */
class TelaErro(app: NativoActivity) : Tela(app) {
    override val view: View = ui.coluna(18).apply {
        gravity = Gravity.CENTER
        addView(Logo(ui, 60))
        addView(ui.texto("Não deu para falar com o servidor", 34, 600, Cor.CREME))
        addView(ui.texto("Confira se o computador está ligado e na mesma rede.", 20, 400, Cor.TEXTO2))
        addView(ui.linha(16).apply {
            addView(ui.botao("Tentar de novo", true) { app.lifecycleScope.launch { app.decidir() } })
            addView(ui.botao("Trocar de servidor") { app.trocarServidor() })
        })
    }

    override fun aoMostrar() { (view as ViewGroup).getChildAt(3).let { (it as ViewGroup).getChildAt(0).requestFocus() } }
}
