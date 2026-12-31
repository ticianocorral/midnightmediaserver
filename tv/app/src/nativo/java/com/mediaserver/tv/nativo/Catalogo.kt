package com.mediaserver.tv.nativo

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** Um titulo do acervo, com o que as telas do prototipo mostram. */
class Titulo(j: JSONObject) {
    val path: String = j.optString("path")
    val tipo: String = j.optString("tipo")          // filme, show, serie
    val solto: Boolean = j.optBoolean("solto")
    val t: String = j.optString("t")
    val capa: String? = j.s("capa")?.let { Rede.imagem(it) }
    val capaArquivo: String? = j.s("capa")
    val ano: String = j.s("a") ?: ""
    val generos: List<String> = j.lista("g")
    val nota: String = j.s("n")?.let { notaBr(it) } ?: ""
    val votos: String = j.s("v") ?: ""
    val sinopse: String = j.s("p") ?: ""
    val frase: String = j.s("f") ?: ""
    val direcao: List<String> = j.lista("dir")
    val roteiro: List<String> = j.lista("r")
    val elenco: List<Pair<String, String>> = j.optJSONArray("el")?.let { a ->
        (0 until a.length()).mapNotNull { a.optJSONArray(it)?.let { p -> p.optString(0) to p.optString(1) } }
    } ?: emptyList()
    val original: String = j.s("o") ?: ""
    val minutos: Int = j.s("m")?.toIntOrNull() ?: 0
    val estudios: List<String> = j.lista("s")
    val paises: List<String> = j.lista("c")
    val estreia: String = j.s("e") ?: ""
    val arquivo: String = j.s("arq") ?: ""
    val legenda: Boolean = j.optBoolean("leg")
    val mod: String = j.optString("mod")
    var visto: Boolean = j.optBoolean("visto")
    var vistos: Int = j.optInt("vistos")
    val total: Int = j.optInt("total")
    var pos: Double = j.optDouble("pos", 0.0)
    var dur: Double = j.optDouble("dur", 0.0)

    val serie get() = tipo == "serie"
    val emAndamento get() = !visto && pos > 0 && dur > 0
    /** "1984, Terror, Thriller": o subtitulo dos cartoes. */
    val sub get() = (listOf(ano) + generos.take(3).joinToString(", ")).filter { it.isNotEmpty() }.joinToString(", ")
    /** Selo da serie vista pela metade: "3 de 26". */
    val parcial get() = if (serie && vistos > 0 && !visto) "$vistos de $total" else ""

    /** Quem fez: direcao, roteiro e elenco, sem repetir nomes (como `equipe` no prototipo). */
    fun equipe(): List<Pair<String, String>> {
        val m = LinkedHashMap<String, String>()
        fun um(n: String, f: String) {
            if (n.isEmpty()) return
            val atual = m[n]
            m[n] = when {
                atual == null -> f
                atual.contains(f) -> atual
                else -> atual + ", " + f.lowercase()
            }
        }
        direcao.forEach { um(it, "Direção") }
        roteiro.forEach { um(it, "Roteiro") }
        elenco.forEach { (n, f) -> um(n, (FUNCAO[f] ?: f.ifEmpty { "Elenco" }).replace(" (voice)", " (voz)")) }
        return m.toList()
    }

    companion object {
        private val FUNCAO = mapOf("Guitars" to "Guitarra", "Bass" to "Baixo", "Keyboards" to "Teclados", "Vocals" to "Vocal", "Drums" to "Bateria")
        private fun JSONObject.s(k: String): String? = optString(k).takeIf { it.isNotEmpty() && it != "null" }
        private fun JSONObject.lista(k: String): List<String> = optJSONArray(k)?.let { a ->
            (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
        } ?: emptyList()
        private fun notaBr(n: String) = n.toDoubleOrNull()?.takeIf { it > 0 }?.let { String.format(Locale("pt", "BR"), "%.1f", it) } ?: ""
    }
}

/**
 * O acervo do perfil, pedido uma vez (/api/tv/catalogo) e guardado enquanto o
 * app esta aberto: Inicio, grades, Explorar e Buscar filtram aqui, sem novos
 * pedidos ao servidor a cada tecla.
 */
object Catalogo {
    var itens: List<Titulo> = emptyList(); private set
    var colecoes: List<Pair<String, List<String>>> = emptyList(); private set
    var infantil = false; private set
    private var carregado = false
    val porPath = HashMap<String, Titulo>()

    fun esquecer() { carregado = false; itens = emptyList(); porPath.clear() }

    /** null = sessao caiu (quem chamou cuida); false = falhou a rede. */
    suspend fun carregar(app: NativoActivity, forcar: Boolean = false): Boolean? {
        if (carregado && !forcar) return true
        val r = Rede.get("/api/tv/catalogo")
        if (app.sessaoCaiu(r)) return null
        if (!r.ok) return false
        val j = r.json()
        infantil = j.optBoolean("infantil")
        val a = j.optJSONArray("itens") ?: JSONArray()
        itens = (0 until a.length()).map { Titulo(a.getJSONObject(it)) }
        porPath.clear(); itens.forEach { porPath[it.path] = it }
        val c = j.optJSONArray("colecoes") ?: JSONArray()
        colecoes = (0 until c.length()).map { i ->
            val o = c.getJSONObject(i)
            val l = o.optJSONArray("itens") ?: JSONArray()
            o.optString("nome") to (0 until l.length()).map { l.optString(it) }.filter { porPath.containsKey(it) }
        }.filter { it.second.isNotEmpty() }
        carregado = true
        return true
    }

    fun az(l: List<Titulo>) = l.sortedWith(compareBy(java.text.Collator.getInstance(Locale("pt", "BR"))) { it.t })
    fun doTipo(tipo: String) = az(itens.filter { it.tipo == tipo })
    fun recentes() = itens.sortedByDescending { it.mod }
    fun generos() = itens.flatMap { it.generos }.distinct().sortedWith(java.text.Collator.getInstance(Locale("pt", "BR")))
    fun colecaoDe(path: String) = colecoes.firstOrNull { path in it.second }
    fun seriePorEpisodio(arquivo: String) = itens.firstOrNull { it.serie && arquivo.startsWith(it.path + "/") }

    /** Parecidos: generos em comum, mesma colecao, mesmo diretor, mesmo tipo (como `sugestoes`). */
    fun sugestoes(d: Titulo): List<Pair<Titulo, Boolean>> {
        val col = colecaoDe(d.path)?.second.orEmpty()
        return itens.filter { it.path != d.path && !it.visto }.mapNotNull { x ->
            val g = x.generos.count { it in d.generos }
            val mc = x.path in col
            if (g == 0 && !mc) null
            else Triple(x, mc, g * 2 + (if (mc) 3 else 0) + (if (x.direcao.isNotEmpty() && x.direcao.firstOrNull() == d.direcao.firstOrNull()) 2 else 0) + (if (x.tipo == d.tipo) 1 else 0))
        }.sortedByDescending { it.third }.map { it.first to it.second }
    }

    fun semAcento(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
    fun letra(t: Titulo): String {
        val c = semAcento(t.t).firstOrNull()?.uppercaseChar() ?: '#'
        return if (c in 'A'..'Z') c.toString() else "#"
    }

    fun buscar(q: String): List<Titulo> {
        val k = semAcento(q.trim())
        if (k.isEmpty()) return recentes().take(8)
        return itens.filter { semAcento(it.t + " " + it.original + " " + it.equipe().joinToString(" ") { e -> e.first }).contains(k) }
    }
}

private val MESES = listOf("janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")

/** "1984-11-09" -> "9 de novembro de 1984". */
fun diaPorExtenso(e: String): String {
    val p = e.split("-").mapNotNull { it.toIntOrNull() }
    if (p.size != 3 || p[1] !in 1..12) return e
    return (if (p[2] == 1) "1º" else p[2].toString()) + " de " + MESES[p[1] - 1] + " de " + p[0]
}

fun milhar(v: String) = v.reversed().chunked(3).joinToString(".").reversed()

private val PAIS = mapOf("US" to "Estados Unidos", "United States" to "Estados Unidos", "United States of America" to "Estados Unidos",
    "Brazil" to "Brasil", "MX" to "México", "Mexico" to "México", "GB" to "Reino Unido", "United Kingdom" to "Reino Unido",
    "CA" to "Canadá", "Canada" to "Canadá", "IE" to "Irlanda", "Spain" to "Espanha", "France" to "França", "Germany" to "Alemanha",
    "Japan" to "Japão", "Italy" to "Itália", "Australia" to "Austrália", "New Zealand" to "Nova Zelândia")
fun pais(c: String) = PAIS[c] ?: c

/** "Faltam 43 min", "Faltam 1h 5min", como `falta` no prototipo. */
fun faltaP(pos: Double, dur: Double): String {
    val m = maxOf(1L, Math.round((dur - pos) / 60))
    return if (m < 60) "Faltam $m min" else "Faltam ${m / 60}h ${m % 60}min"
}

/** Quando foi visto por ultimo: "Hoje", "Ontem", "Há 3 dias". */
fun quando(segundos: Double): String {
    if (segundos <= 0) return ""
    val hoje = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0) }.timeInMillis
    val ms = (segundos * 1000).toLong()
    if (ms >= hoje) return "Hoje"
    val dias = ((hoje - ms) / 86_400_000L) + 1
    return if (dias == 1L) "Ontem" else "Há $dias dias"
}
