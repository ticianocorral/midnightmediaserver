package com.mediaserver.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.webkit.CookieManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * O filme em si, no ExoPlayer.
 *
 * A URL ja chega assinada pela pagina (mesmo token do Chromecast), entao aqui
 * nao ha cookie nem sessao: e so tocar. Ao sair devolvemos posicao e duracao,
 * que a MainActivity entrega de volta para a pagina gravar o progresso.
 *
 * Por cima do video ficam a capa e o nome do que esta tocando e o botao
 * Legenda (tamanho, cor e liga/desliga), que aparecem junto com os controles.
 *
 * Em serie, a pagina manda tambem os proximos episodios ja assinados: nos
 * ultimos segundos aparece o aviso "Proximo em" no canto e, ao acabar, o
 * seguinte comeca sozinho (ou na hora, com OK; Voltar dispensa). O resultado leva
 * o progresso de cada episodio que passou por aqui.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var barraTopo: View

    // Mesmos tamanhos e cores da pagina (app.js: subtitleSizes / subtitleColors),
    // para a escolha valer nos dois lugares. O indice volta no resultado.
    private var tamanhoLegenda = 1          // Média
    private var corLegenda = 1              // Branco
    private var legendaAtiva = true

    // Fila de episodios: [0] e o que a pagina abriu; os demais vem depois.
    private class Episodio(
        val path: String, val url: String, val legenda: String,
        val titulo: String, val contexto: String, val capa: String
    )
    private var fila: List<Episodio> = emptyList()
    private var indice = 0
    private val saidas = JSONArray()           // episodios que ja passaram: {path,pos,dur}
    private var proximoCancelado = false
    private var cartaoVisivel = false
    private var teclaDoAviso = 0            // apertada com o aviso na tela: engole ate soltar
    private var mostrarAoTocar = false      // controles do episodio novo: so ao tocar
    private val handler = Handler(Looper.getMainLooper())
    private val vigia = object : Runnable {
        override fun run() {
            atualizarCartaoProximo()
            handler.postDelayed(this, 500)
        }
    }

    // Filme aberto aqui — tocando OU pausado — nao e ocioso: avisa o servidor
    // a cada minuto para o Mac nao suspender. Vai no mesmo token assinado do
    // filme (o app nao tem cookie). Saiu do player, os avisos param.
    private val avisoAssistindo = object : Runnable {
        override fun run() {
            fila.getOrNull(indice)?.url?.let { url ->
                val aviso = Uri.parse(url).buildUpon().path("/api/assistindo").build().toString()
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        (URL(aviso).openConnection() as java.net.HttpURLConnection).run {
                            connectTimeout = 8000
                            readTimeout = 8000
                            inputStream.use { it.readBytes() }
                            disconnect()
                        }
                    } catch (e: Exception) {
                        Log.w("Midnight Media Server", "aviso de player aberto falhou: $e")
                    }
                }
            }
            handler.postDelayed(this, 60_000)
        }
    }

    // Progresso gravado pelo PROPRIO player, direto no servidor. Antes ele so
    // voltava para a pagina no Voltar (finish -> tvPlaybackEnded): Home, TV
    // desligada, troca de entrada ou o sistema fechando a Activity passavam
    // pelo onStop, que solta o player — e o episodio nunca ficava assistido
    // nem entrava no Continuar Assistindo.
    private val salvaProgresso = object : Runnable {
        override fun run() {
            salvarAtual()
            handler.postDelayed(this, 30_000)
        }
    }

    /** Grava a posicao do que esta tocando agora (se houver player). */
    private fun salvarAtual() {
        val p = player ?: return
        val ep = fila.getOrNull(indice) ?: return
        enviarProgresso(ep.path, p.currentPosition / 1000L, maxOf(p.duration, 0L) / 1000L)
    }

    /**
     * POST /api/progress com o cookie da sessao da WebView — e o perfil dela
     * (cada perfil tem o seu progresso). Mesmas regras do _saveProgress da
     * pagina: ignora os primeiros 5 s; passou de 95% = assistido (posicao 0).
     * Thread propria: no onStop a Activity pode morrer logo em seguida.
     */
    private fun enviarProgresso(path: String, pos: Long, dur: Long) {
        if (path.isEmpty() || dur <= 0 || pos < 5) return
        val fim = pos * 100 > dur * 95
        val corpo = JSONObject()
            .put("path", path)
            .put("position", if (fim) 0 else pos)
            .put("duration", if (fim) 0 else dur)
            .toString()
        val base = fila.firstOrNull()?.url?.let { Uri.parse(it) } ?: return
        val origem = "${base.scheme}://${base.encodedAuthority}"
        // App nativo: a sessao vem no intent (ele nao usa a WebView). App web: a da WebView.
        val cookie = intent.getStringExtra(EXTRA_COOKIE)?.takeIf { it.isNotEmpty() }
            ?: CookieManager.getInstance().getCookie(origem) ?: return
        Thread {
            try {
                (URL("$origem/api/progress").openConnection() as java.net.HttpURLConnection).run {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Content-Type", "application/json")
                    // O servidor so aceita escrita com Origin do proprio servidor.
                    setRequestProperty("Origin", origem)
                    setRequestProperty("Cookie", cookie)
                    outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }
                    if (responseCode != 200) {
                        Log.w("Midnight Media Server", "progresso recusado: HTTP $responseCode")
                    }
                    disconnect()
                }
            } catch (e: Exception) {
                Log.w("Midnight Media Server", "falha ao gravar progresso: $e")
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        val url = intent.getStringExtra(EXTRA_URL) ?: run { finish(); return }
        val legenda = intent.getStringExtra(EXTRA_LEGENDA).orEmpty()
        val posicao = intent.getLongExtra(EXTRA_POSICAO, 0L)
        // Na TV a legenda SEMPRE abre em Média e Branca: nao herda a escolha da
        // pagina. O que for mudado vale so ate sair do filme.

        val item = montarItem(url, legenda)
        fila = montarFila(url, legenda)

        // Prefere decodificador de HARDWARE. Em varias TVs a lista traz o
        // OMX.google.* (software) antes do da fabricante, e o ExoPlayer pega o
        // primeiro: o video "toca certinho" mas sem fluidez, no limite da CPU.
        val seletor = MediaCodecSelector { mime, seguro, tunelado ->
            MediaCodecSelector.DEFAULT.getDecoderInfos(mime, seguro, tunelado)
                .sortedBy { d ->
                    if (d.softwareOnly || d.name.startsWith("OMX.google") || d.name.startsWith("c2.android")) 1 else 0
                }
        }
        val fabrica = DefaultRenderersFactory(this)
            .setMediaCodecSelector(seletor)
            .setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, fabrica).build().also { p ->
            // Registra no log qual decodificador entrou e quantos quadros caem.
            p.addAnalyticsListener(object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime, decoderName: String,
                    initializedTimestampMs: Long, initializationDurationMs: Long
                ) {
                    Log.i("Midnight Media ServerPlayer", "decodificador de video: $decoderName")
                }

                override fun onDroppedVideoFrames(
                    eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long
                ) {
                    Log.i("Midnight Media ServerPlayer", "quadros descartados: $droppedFrames em ${elapsedMs}ms")
                }
            })
            val view = findViewById<PlayerView>(R.id.player)
            playerView = view
            view.player = p
            aplicarEstiloLegenda()
            montarBarraTopo(view)
            // Sem isto todo erro de reproducao e uma tela preta muda: nem o
            // log mostra o motivo. O Toast e o minimo para o dono da TV saber
            // que o app ouviu o comando e foi o servidor/codec que recusou.
            p.addListener(object : androidx.media3.common.Player.Listener {
                override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                    mostrarLegenda(cueGroup.cues.joinToString("\n") { it.text?.toString().orEmpty() })
                }

                override fun onIsPlayingChanged(tocando: Boolean) {
                    if (tocando && mostrarAoTocar) {
                        mostrarAoTocar = false
                        playerView.showController()
                    }
                }

                override fun onPlaybackStateChanged(estado: Int) {
                    if (estado != Player.STATE_ENDED) return
                    // Fim do episodio: emenda o seguinte, se houver e nao foi
                    // cancelado (avancar grava o que acabou); senao grava aqui.
                    if (temProximo() && !proximoCancelado) avancar()
                    else {
                        salvarAtual()
                        // App nativo: acabou de vez, volta para mostrar o "fim".
                        if (intent.getBooleanExtra(EXTRA_SAIR_NO_FIM, false)) finish()
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    Log.e("Midnight Media ServerPlayer", "erro de reproducao: $error")
                    android.widget.Toast.makeText(
                        this@PlayerActivity,
                        "Falha ao tocar: ${error.errorCodeName}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            })
            p.setMediaItem(item)
            if (posicao > 0) p.seekTo(posicao * 1000L)
            p.prepare()
            p.playWhenReady = true
        }
        montarCartaoProximo()
        handler.post(vigia)
        handler.post(avisoAssistindo)
        handler.postDelayed(salvaProgresso, 30_000)
    }

    private fun montarItem(url: String, legenda: String): MediaItem =
        MediaItem.Builder().setUri(url).apply {
            if (legenda.isNotEmpty()) {
                setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(legenda))
                            // O servidor sempre entrega WebVTT, mesmo quando o
                            // arquivo no disco e .srt.
                            .setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage("pt")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            }
        }.build()

    /** O episodio aberto + os que a pagina mandou depois dele. */
    private fun montarFila(url: String, legenda: String): List<Episodio> {
        val lista = mutableListOf(
            Episodio(
                intent.getStringExtra(EXTRA_PATH).orEmpty(), url, legenda,
                intent.getStringExtra(EXTRA_TITULO).orEmpty(),
                intent.getStringExtra(EXTRA_CONTEXTO).orEmpty(),
                intent.getStringExtra(EXTRA_CAPA).orEmpty()
            )
        )
        try {
            val arr = JSONArray(intent.getStringExtra(EXTRA_FILA) ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(
                    Episodio(
                        o.optString("path"), o.optString("url"), o.optString("legenda"),
                        o.optString("titulo"), o.optString("contexto"), o.optString("capa")
                    )
                )
            }
        } catch (e: Exception) {
            Log.w("Midnight Media Server", "fila de episodios invalida: $e")
        }
        return lista
    }

    private fun temProximo() = indice < fila.size - 1

    private fun montarCartaoProximo() {
        // Toque/mouse; no controle remoto quem responde e o dispatchKeyEvent.
        findViewById<View>(R.id.card_proximo).apply {
            setOnClickListener { avancar() }
            isFocusable = false
        }
    }

    private fun esconderCartao() {
        cartaoVisivel = false
        findViewById<View>(R.id.card_proximo).visibility = View.GONE
    }

    /**
     * Nos ultimos segundos de um episodio com sucessor: mostra o aviso no canto
     * com a contagem. Com os controles na tela (ou pausado) ele some, para nao
     * cobrir a barra de tempo.
     */
    private fun atualizarCartaoProximo() {
        val p = player ?: return
        val card = findViewById<View>(R.id.card_proximo)
        val duracao = p.duration
        if (!temProximo() || proximoCancelado || duracao == C.TIME_UNSET || duracao <= 0 ||
            !p.playWhenReady || playerView.isControllerFullyVisible
        ) {
            if (cartaoVisivel) esconderCartao()
            return
        }
        val resta = (duracao - p.currentPosition) / 1000L
        if (resta !in 0 until AVISO_PROXIMO_SEG) {
            if (cartaoVisivel) esconderCartao()
            return
        }
        findViewById<TextView>(R.id.prox_conta).text = "${resta + 1}"
        if (!cartaoVisivel) {
            cartaoVisivel = true
            card.contentDescription =
                "Próximo episódio: ${fila[indice + 1].titulo}. OK assiste agora, Voltar dispensa."
            card.visibility = View.VISIBLE
        }
    }

    /** Passa para o proximo episodio sem sair do player e registra o que ficou para tras. */
    private fun avancar() {
        val p = player ?: return
        if (!temProximo()) return
        val atual = fila[indice]
        enviarProgresso(atual.path, p.currentPosition / 1000L, maxOf(p.duration, 0L) / 1000L)
        saidas.put(
            JSONObject()
                .put("path", atual.path)
                .put("pos", p.currentPosition / 1000L)
                .put("dur", maxOf(p.duration, 0L) / 1000L)
        )
        indice += 1
        proximoCancelado = false
        esconderCartao()
        val prox = fila[indice]
        p.setMediaItem(montarItem(prox.url, prox.legenda))
        p.prepare()
        p.playWhenReady = true
        mostrarTopo(prox)
        // Nao mostra os controles agora: com o episodio ainda carregando o
        // ExoPlayer os deixa na tela sem prazo, e eles so sumiam pausando e
        // dando play de novo. Mostra quando comecar a tocar (onIsPlayingChanged),
        // ai somem sozinhos depois do tempo normal.
        playerView.hideController()
        mostrarAoTocar = true
    }

    private fun mostrarTopo(ep: Episodio) {
        findViewById<TextView>(R.id.titulo).text = ep.titulo
        findViewById<TextView>(R.id.contexto).apply {
            text = ep.contexto
            visibility = if (ep.contexto.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<ImageView>(R.id.capa).visibility = View.GONE
        carregarCapa(ep.capa)
    }

    /**
     * Legenda no estilo da Apple TV (sans medio, caixa preta translucida de
     * 40%), com o tamanho e a cor escolhidos no botao Legenda.
     */
    private fun aplicarEstiloLegenda() {
        // O SubtitleView do ExoPlayer fica desligado: quem desenha e o TextView
        // legenda_apple (caixa arredondada, fonte Inter).
        playerView.subtitleView?.visibility = View.GONE
        val tv = findViewById<TextView>(R.id.legenda_apple)
        val dm = resources.displayMetrics
        tv.typeface = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.inter_medium)
        tv.setTextColor(CORES[corLegenda].cor)
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, TAMANHOS[tamanhoLegenda].fracao * dm.heightPixels)
        tv.maxWidth = (dm.widthPixels * 0.7f).toInt()
        (tv.layoutParams as android.widget.FrameLayout.LayoutParams).bottomMargin = (dm.heightPixels * 0.07f).toInt()
        tv.requestLayout()
    }

    /** Mostra (ou esconde) o texto da legenda na caixa. */
    private fun mostrarLegenda(texto: String) {
        val tv = findViewById<TextView>(R.id.legenda_apple)
        val t = texto.trim()
        tv.text = t
        tv.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Capa + nome no topo e o botao Legenda; somem junto com os controles. */
    private fun montarBarraTopo(view: PlayerView) {
        barraTopo = findViewById(R.id.barra_topo)
        findViewById<TextView>(R.id.titulo).text = intent.getStringExtra(EXTRA_TITULO).orEmpty()
        val contexto = intent.getStringExtra(EXTRA_CONTEXTO).orEmpty()
        findViewById<TextView>(R.id.contexto).apply {
            text = contexto
            visibility = if (contexto.isEmpty()) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.btn_legenda).setOnClickListener { abrirMenuLegenda() }
        carregarCapa(intent.getStringExtra(EXTRA_CAPA).orEmpty())
        view.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibilidade ->
                barraTopo.visibility = if (visibilidade == View.VISIBLE) View.VISIBLE else View.GONE
            }
        )
        // Ao abrir o filme os controles ja aparecem uns segundos, com o nome.
        view.showController()
    }

    /** A capa vem assinada (mesmo token do video); sem lib de imagem, baixa e reduz aqui. */
    private fun carregarCapa(url: String) {
        if (url.isEmpty()) return
        lifecycleScope.launch {
            val bmp: Bitmap? = withContext(Dispatchers.IO) {
                try {
                    val con = URL(url).openConnection().apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                    }
                    val bytes = con.getInputStream().use { it.readBytes() }
                    val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limites)
                    var amostra = 1
                    while (limites.outWidth / (amostra * 2) >= 300) amostra *= 2
                    val opcoes = BitmapFactory.Options().apply { inSampleSize = amostra }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opcoes)
                } catch (e: Exception) {
                    Log.w("Midnight Media Server", "capa nao carregou: $e")
                    null
                }
            }
            if (bmp != null) {
                findViewById<ImageView>(R.id.capa).apply {
                    setImageBitmap(bmp)
                    visibility = View.VISIBLE
                }
            }
        }
    }

    /**
     * Menu da legenda: cada item muda de valor ao clicar e o menu continua
     * aberto. Enquanto ele esta aberto o filme pausa e aparece uma legenda de
     * exemplo, para ver o tamanho e a cor na hora.
     */
    private fun abrirMenuLegenda() {
        val p = player ?: return
        val tocava = p.isPlaying
        p.pause()
        mostrarLegenda("Exemplo de legenda")

        fun linhas() = listOf(
            "Legenda: " + if (legendaAtiva) "ativada" else "desativada",
            "Tamanho: " + TAMANHOS[tamanhoLegenda].nome,
            "Cor: " + CORES[corLegenda].nome,
            "Fechar"
        )
        val adaptador = ArrayAdapter(this, android.R.layout.simple_list_item_1, linhas().toMutableList())
        val dialogo = AlertDialog.Builder(this)
            .setTitle("Legenda")
            .setAdapter(adaptador, null)
            .create()
        dialogo.setOnDismissListener {
            mostrarLegenda(p.currentCues.cues.joinToString("\n") { it.text?.toString().orEmpty() })
            if (tocava) p.play()
            playerView.showController()
        }
        dialogo.show()
        // Instalado depois do show(): o listener do Builder fecharia o menu a cada clique.
        dialogo.listView.setOnItemClickListener { _, _, posicao, _ ->
            when (posicao) {
                0 -> alternarLegenda(!legendaAtiva)
                1 -> { tamanhoLegenda = (tamanhoLegenda + 1) % TAMANHOS.size; aplicarEstiloLegenda() }
                2 -> { corLegenda = (corLegenda + 1) % CORES.size; aplicarEstiloLegenda() }
                else -> { dialogo.dismiss(); return@setOnItemClickListener }
            }
            adaptador.clear()
            adaptador.addAll(linhas())
            adaptador.notifyDataSetChanged()
        }
    }

    private fun alternarLegenda(ativa: Boolean) {
        legendaAtiva = ativa
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !ativa)
            .build()
    }

    /**
     * Aviso de proximo episodio na tela: OK passa para ele, Voltar dispensa o
     * aviso (e nao sai do player). As outras teclas seguem o caminho normal.
     * Engole tambem as repeticoes e o soltar da mesma tecla, que chegam com o
     * aviso ja escondido e pausariam o episodio novo ou fechariam o player.
     */
    private fun teclaNoAviso(event: KeyEvent): Boolean {
        if (teclaDoAviso != 0 && event.keyCode == teclaDoAviso) {
            val novoToque = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
            if (novoToque || event.action == KeyEvent.ACTION_UP) teclaDoAviso = 0
            if (!novoToque) return true
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0 ||
            !cartaoVisivel || playerView.isControllerFullyVisible
        ) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> avancar()
            KeyEvent.KEYCODE_BACK -> {
                proximoCancelado = true
                esconderCartao()
            }
            else -> return false
        }
        teclaDoAviso = event.keyCode
        return true
    }

    /** MENU ou o botao CC do controle abrem o menu da legenda direto. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (teclaNoAviso(event)) return true
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_CAPTIONS)
        ) {
            abrirMenuLegenda()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT
            && temProximo()
        ) {
            avancar()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     *Sair do filme e a unica hora em que sabemos a posicao final, entao o
     * resultado sai daqui e nao do onDestroy — que pode nem rodar a tempo.
     */
    override fun finish() {
        player?.let { p ->
            setResult(
                Activity.RESULT_OK,
                Intent()
                    .putExtra(EXTRA_POSICAO, p.currentPosition / 1000L)
                    .putExtra(EXTRA_DURACAO, maxOf(p.duration, 0L) / 1000L)
                    .putExtra(EXTRA_LEG_TAM, tamanhoLegenda)
                    .putExtra(EXTRA_LEG_COR, corLegenda)
                    .putExtra(EXTRA_SAIDAS, saidas.toString())
                    .putExtra(EXTRA_ATUAL, fila.getOrNull(indice)?.path.orEmpty())
            )
        }
        super.finish()
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(vigia)
        handler.removeCallbacks(avisoAssistindo)
        handler.removeCallbacks(salvaProgresso)
        // Ultima chance de saber a posicao: logo abaixo o player e solto.
        salvarAtual()
        player?.release()
        player = null
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_LEGENDA = "legenda"
        const val EXTRA_POSICAO = "posicao"
        const val EXTRA_DURACAO = "duracao"
        const val EXTRA_TITULO = "titulo"
        const val EXTRA_CONTEXTO = "contexto"
        const val EXTRA_CAPA = "capa"
        const val EXTRA_LEG_TAM = "leg_tam"
        const val EXTRA_LEG_COR = "leg_cor"
        const val EXTRA_PATH = "path"
        const val EXTRA_FILA = "fila"
        const val EXTRA_SAIDAS = "saidas"
        const val EXTRA_ATUAL = "atual"
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_SAIR_NO_FIM = "sair_no_fim"

        // Quantos segundos antes do fim aparece o aviso "Proximo em".
        private const val AVISO_PROXIMO_SEG = 20L

        private class OpcaoTamanho(val nome: String, val fracao: Float)
        private class OpcaoCor(val nome: String, val cor: Int)

        // Espelham subtitleSizes e subtitleColors do app.js (mesma ordem).
        private val TAMANHOS = listOf(
            OpcaoTamanho("Pequena", 0.045f),
            OpcaoTamanho("Média", 0.06f),
            OpcaoTamanho("Grande", 0.075f),
            OpcaoTamanho("Extra grande", 0.095f)
        )
        private val CORES = listOf(
            OpcaoCor("Amarelo", 0xFFFFD700.toInt()),
            OpcaoCor("Branco", 0xFFFFFFFF.toInt())
        )
    }
}
