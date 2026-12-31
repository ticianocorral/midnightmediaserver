package com.mediaserver.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import kotlin.coroutines.resume

/**
 * Onde mora o Midnight Media Server e como achar.
 *
 * A descoberta e uma varredura da propria faixa da rede: para cada endereco
 * .1 a .254 batemos em /api/auth/status, que e publica e responde um JSON
 * reconhecivel. E rustico, mas nao exige nada do servidor (nenhum mDNS, nenhuma
 * rota nova) e termina em cerca de dois segundos com as sondas em paralelo.
 */
object Servidor {

    const val PORTA = 9187

    private const val PREFS = "media-server"
    private const val CHAVE = "servidor"
    private const val CHAVE_NOME = "servidor_nome"
    // Na varredura, cada endereco tem 1,5 s: com 400 ms um Wi-Fi lento de TV nao
    // respondia a tempo e o servidor "sumia". Endereco conhecido ou digitado: 5 s.
    private const val TIMEOUT_VARREDURA_MS = 1_500
    private const val TIMEOUT_DIRETO_MS = 5_000
    // No maximo 8 conexoes de uma vez: 254 juntas derrubavam o Wi-Fi da TV.
    private const val SONDAS_SIMULTANEAS = 8

    fun salvo(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CHAVE, null)

    /** Nome do computador do servidor salvo (null em instalacoes antigas). */
    fun nomeSalvo(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CHAVE_NOME, null)

    fun salvar(ctx: Context, base: String, nome: String? = null) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CHAVE, base).putString(CHAVE_NOME, nome).apply()
    }

    fun esquecer(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(CHAVE).remove(CHAVE_NOME).apply()
    }

    /** Aceita "192.168.0.10", "192.168.0.10:9187" ou a URL inteira. */
    fun normalizar(entrada: String): String {
        val limpo = entrada.trim().removeSuffix("/")
        if (limpo.isEmpty()) return ""
        val comEsquema = if (limpo.startsWith("http")) limpo else "http://$limpo"
        return if (comEsquema.substringAfter("://").contains(":")) comEsquema
        else "$comEsquema:$PORTA"
    }

    /**
     * True quando o endereco responde algo que so o Midnight Media Server responderia.
     * Nao basta "abriu a porta": qualquer servico poderia estar ali.
     */
    suspend fun responde(base: String): Boolean = identificar(base) != null

    /**
     * Nome do computador do servidor em [base] ("" se for um servidor mais antigo,
     * que ainda nao informa), ou null se ali nao ha um Midnight Media Server.
     * Com dois servidores na rede e o nome que os distingue.
     */
    suspend fun identificar(base: String, ms: Int = TIMEOUT_DIRETO_MS): String? = withContext(Dispatchers.IO) {
        var conexao: HttpURLConnection? = null
        try {
            conexao = (URL("$base/api/auth/status").openConnection() as HttpURLConnection).apply {
                connectTimeout = ms
                readTimeout = ms
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (conexao.responseCode != 200) return@withContext null
            val corpo = conexao.inputStream.bufferedReader().use { it.readText() }
            if (!corpo.contains("\"configured\"")) return@withContext null
            Regex("\"machine\"\\s*:\\s*\"([^\"]*)\"").find(corpo)?.groupValues?.get(1) ?: ""
        } catch (e: Exception) {
            null
        } finally {
            conexao?.disconnect()
        }
    }

    class Achado(val base: String, val nome: String)

    /** Faixas /24 em que este aparelho esta, sem o ultimo octeto. */
    private fun faixasLocais(): List<String> {
        val faixas = mutableListOf<String>()
        try {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (end in iface.interfaceAddresses) {
                    val ip = end.address
                    if (ip !is Inet4Address) continue
                    // Abaixo de /24 a varredura viraria dezenas de milhares de
                    // sondas; acima dela nao ha o que varrer.
                    if (end.networkPrefixLength < 24) continue
                    val texto = ip.hostAddress ?: continue
                    faixas += texto.substringBeforeLast('.')
                }
            }
        } catch (e: Exception) {
            // Sem interfaces legiveis a lista vazia leva a tela de IP manual.
        }
        return faixas.distinct()
    }

    /** Cada Midnight Media Server achado na rede, com o nome do computador. */
    suspend fun procurarDetalhado(): List<Achado> = coroutineScope {
        val achados = mutableListOf<Achado>()
        val vagas = Semaphore(SONDAS_SIMULTANEAS)
        for (faixa in faixasLocais()) {
            val sondas = (1..254).map { n ->
                async(Dispatchers.IO) {
                    val base = "http://$faixa.$n:$PORTA"
                    vagas.withPermit { identificar(base, TIMEOUT_VARREDURA_MS) }?.let { Achado(base, it) }
                }
            }
            achados += sondas.awaitAll().filterNotNull()
        }
        achados
    }

    /** Endereco base de cada Midnight Media Server achado na rede. */
    suspend fun procurar(): List<String> = procurarDetalhado().map { it.base }

    /**
     * Acha o servidor pelo anuncio Bonjour/mDNS que o Mac publica
     * (_media-server._tcp, via dns-sd). E o caminho que sobrevive a troca de
     * IP: nomes .local o Android so resolve nativamente a partir do 12, mas o
     * NsdManager funciona desde as versoes antigas.
     */
    suspend fun procurarViaBonjour(ctx: Context): String? =
        descobrir(ctx, "_media-server._tcp", "media-server", 4_000L)

    @SuppressLint("ServiceCast")
    private suspend fun descobrir(ctx: Context, tipo: String, marca: String, ms: Long): String? =
        withTimeoutOrNull(ms) {
        suspendCancellableCoroutine { cont ->
            val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            var encerrado = false
            var resolvendo = false
            var listener: NsdManager.DiscoveryListener? = null

            fun terminar(base: String?) {
                if (encerrado) return
                encerrado = true
                listener?.let { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
                if (cont.isActive) cont.resume(base)
            }

            listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(tipo: String) {}
                override fun onDiscoveryStopped(tipo: String) {}
                override fun onStartDiscoveryFailed(tipo: String, erro: Int) = terminar(null)
                override fun onStopDiscoveryFailed(tipo: String, erro: Int) {}
                override fun onServiceLost(info: NsdServiceInfo) {}

                override fun onServiceFound(info: NsdServiceInfo) {
                    if (encerrado || resolvendo) return
                    if (!info.serviceName.replace(" ", "-").contains(marca, ignoreCase = true)) return
                    resolvendo = true
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo, erro: Int) {
                            resolvendo = false
                        }

                        override fun onServiceResolved(i: NsdServiceInfo) {
                            val host = i.host?.hostAddress
                            if (host == null) terminar(null)
                            else terminar("http://$host:${i.port}")
                        }
                    })
                }
            }
            nsd.discoverServices(tipo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }
}
