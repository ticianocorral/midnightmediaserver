package com.mediaserver.tv.nativo

import android.content.Intent
import android.widget.Toast
import com.mediaserver.tv.PlayerActivity
import org.json.JSONArray
import org.json.JSONObject

/** Algo para tocar. `chave` e onde o progresso fica: a pasta do filme, ou o proprio arquivo. */
class Midia(val arquivo: String, val chave: String, val titulo: String, val contexto: String,
            val legenda: String?, val capa: String?)

private fun assinada(rota: String, caminho: String, token: String) =
    "${Rede.base}$rota?path=${Rede.enc(caminho)}&t=${Rede.enc(token)}"

/** Pede os tokens do video, da legenda e da capa: o player busca a midia sem cookie. */
private suspend fun assinar(m: Midia): JSONObject? {
    val corpo = JSONObject().put("path", m.arquivo).put("subtitle", m.legenda ?: "")
        .put("images", JSONArray().apply { m.capa?.let { put(it) } })
    val r = Rede.post("/api/cast-token", corpo)
    if (!r.ok) return null
    val t = r.json()
    return JSONObject()
        .put("path", m.chave)
        .put("url", assinada("/api/stream", m.arquivo, t.optString("t")))
        .put("legenda", if (m.legenda != null && t.has("sub")) assinada("/api/subtitle", m.legenda, t.optString("sub")) else "")
        .put("titulo", m.titulo)
        .put("contexto", m.contexto)
        .put("capa", m.capa?.let { c -> t.optJSONObject("imgs")?.optString(c)?.takeIf { it.isNotEmpty() }?.let { assinada("/api/stream", c, it) } } ?: "")
}

/**
 * Abre o player (o mesmo do app de sempre) no primeiro item; os seguintes vao
 * na fila, para os episodios emendarem um no outro. O player grava o progresso
 * sozinho, com a sessao que vai no intent.
 */
suspend fun tocar(app: NativoActivity, lista: List<Midia>, posicao: Long) {
    val primeiro = lista.firstOrNull()?.let { assinar(it) }
    if (primeiro == null) {
        Toast.makeText(app, "Não deu para abrir este vídeo.", Toast.LENGTH_LONG).show()
        return
    }
    val fila = JSONArray()
    for (m in lista.drop(1).take(6)) fila.put(assinar(m) ?: break)
    val prefs = app.getSharedPreferences("player", 0)
    app.abrirPlayer(Intent(app, PlayerActivity::class.java)
        .putExtra(PlayerActivity.EXTRA_URL, primeiro.optString("url"))
        .putExtra(PlayerActivity.EXTRA_LEGENDA, primeiro.optString("legenda"))
        .putExtra(PlayerActivity.EXTRA_POSICAO, posicao)
        .putExtra(PlayerActivity.EXTRA_TITULO, primeiro.optString("titulo"))
        .putExtra(PlayerActivity.EXTRA_CONTEXTO, primeiro.optString("contexto"))
        .putExtra(PlayerActivity.EXTRA_CAPA, primeiro.optString("capa"))
        .putExtra(PlayerActivity.EXTRA_PATH, primeiro.optString("path"))
        .putExtra(PlayerActivity.EXTRA_FILA, fila.toString())
        .putExtra(PlayerActivity.EXTRA_LEG_TAM, prefs.getInt("leg_tam", 1))
        .putExtra(PlayerActivity.EXTRA_LEG_COR, prefs.getInt("leg_cor", 1))
        .putExtra(PlayerActivity.EXTRA_SAIR_NO_FIM, true)
        .putExtra(PlayerActivity.EXTRA_COOKIE, Rede.cabecalhoCookie()))
}
