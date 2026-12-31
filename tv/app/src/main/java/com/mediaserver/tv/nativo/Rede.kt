package com.mediaserver.tv.nativo

import android.content.Context
import android.content.SharedPreferences
import android.widget.ImageView
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Conversa com o servidor. A sessao (cookie ms_session, 90 dias) vem do
 * pareamento e fica guardada no aparelho: o app nunca ve senha.
 */
object Rede {
    lateinit var base: String
    private lateinit var prefs: SharedPreferences
    lateinit var http: OkHttpClient
        private set
    lateinit var imagens: ImageLoader
        private set

    class Resposta(val codigo: Int, val corpo: String) {
        val ok get() = codigo in 200..299
        fun json(): JSONObject = try { JSONObject(corpo) } catch (e: Exception) { JSONObject() }
        fun lista(): JSONArray = try { JSONArray(corpo) } catch (e: Exception) { JSONArray() }
        /** "auth_required", "profile_required"... quando o servidor recusa. */
        val erro: String get() = json().optString("error")
    }

    fun iniciar(ctx: Context, base: String) {
        this.base = base
        if (::http.isInitialized) return
        prefs = ctx.getSharedPreferences("sessao", Context.MODE_PRIVATE)
        http = OkHttpClient.Builder()
            .cookieJar(Jarra)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        // TV tem pouca memoria: cache de capas pequeno (10% da memoria do app) e em
        // RGB_565, metade dos bytes por pixel. As capas sao miniaturas do servidor.
        imagens = ImageLoader.Builder(ctx).okHttpClient(http).crossfade(false)
            .memoryCache { MemoryCache.Builder(ctx).maxSizePercent(0.10).build() }
            .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
            .build()
    }

    /** Guarda os cookies do servidor (sao poucos: a sessao). Max-Age=0 apaga. */
    private object Jarra : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val e = prefs.edit()
            for (c in cookies) {
                if (c.expiresAt < System.currentTimeMillis()) e.remove("c_" + c.name)
                else e.putString("c_" + c.name, c.value)
            }
            e.apply()
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            prefs.all.filterKeys { it.startsWith("c_") }.map { (k, v) ->
                Cookie.Builder().name(k.removePrefix("c_")).value(v.toString()).domain(url.host).build()
            }
    }

    fun cabecalhoCookie(): String =
        prefs.all.filterKeys { it.startsWith("c_") }.entries.joinToString("; ") { "${it.key.removePrefix("c_")}=${it.value}" }

    fun temSessao() = prefs.all.keys.any { it.startsWith("c_") }

    fun esquecerSessao() {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("c_") }.forEach { e.remove(it) }
        e.apply()
    }

    suspend fun get(caminho: String): Resposta = chamar(Request.Builder().url(base + caminho).build())

    /** Escrita: o servidor so aceita com o Origin dele mesmo (barreira contra CSRF). */
    suspend fun post(caminho: String, corpo: JSONObject = JSONObject()): Resposta = chamar(
        Request.Builder().url(base + caminho)
            .header("Origin", base)
            .post(corpo.toString().toRequestBody("application/json".toMediaType()))
            .build()
    )

    private suspend fun chamar(r: Request): Resposta = withContext(Dispatchers.IO) {
        try {
            http.newCall(r).execute().use { Resposta(it.code, it.body?.string().orEmpty()) }
        } catch (e: Exception) {
            Resposta(0, "")
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Imagem do acervo (capa, foto). O servidor manda miniatura quando cabe. */
    fun imagem(caminho: String) = "$base/api/stream?path=${enc(caminho)}&i=2"

    /** Capa: algumas rotas mandam so o nome do arquivo, outras o caminho inteiro. */
    fun capa(pasta: String, poster: String?): String? = when {
        poster.isNullOrEmpty() -> null
        poster.contains('/') -> imagem(poster)
        else -> imagem("$pasta/$poster")
    }

    fun carregar(iv: ImageView, url: String?) {
        if (url == null) { iv.setImageDrawable(null); return }
        iv.load(url, imagens)
    }
}
