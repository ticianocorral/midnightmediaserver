"""Metadados via TMDB — o editor que substitui o tinyMediaManager.

Preenche a MESMA tabela movie_meta que o leitor de NFO ja preenche
(nfo.py._save_nfo_to_db): o formato interno que _para_movie_meta() produz e
identico ao que _parse_nfo() devolve, entao o resto do app (queries.py,
templates, frontend) nao sabe nem precisa saber de onde os dados vieram.

A chave e gratuita e da propria pessoa que instala (Ajustes > Metadados),
nunca embutida no projeto — uma chave compartilhada por todo mundo esbarraria
no mesmo limite de uso do TMDB e quebraria pra todos se fosse revogada. Sem
chave configurada, o app funciona exatamente como hoje: so o nome da pasta.

O casamento nunca e automatico e silencioso: buscar() so devolve candidatos —
quem escolhe qual e o filme certo e sempre uma pessoa, na tela de revisao.
Isso evita o erro classico de scraper automatico (Alien de 1979 vs o remake,
vs a franquia) sem exigir nenhuma logica de desambiguacao esperta.

Grava em dois lugares, por decisao de produto:
  - SEMPRE no banco (movie_meta). E o unico caminho para a nuvem, que o app
    trata como SOMENTE LEITURA: nada e escrito, movido nem renomeado la.
  - COMO .nfo + poster.jpg (so a capa, nunca fanart) nas pastas LOCAIS, pra interoperar com
    Kodi/Plex — e so quando ainda nao existe nada la. As tres regras abaixo
    (confinamento, nao sobrescrever, escrita atomica) sao o que separa
    "conveniente" de "estragou a biblioteca de alguem".

Renomear e mover arquivos (organizar) mora em organizador.py e tambem so age
em fontes locais.
"""

import json
import ssl
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import http.client
from .log import aviso
from pathlib import Path
from xml.sax.saxutils import escape as _xml_escape

from .config import TMDB_KEY_PATH
from .db import get_db
from . import sources as _sources
from .nfo import _save_nfo_to_db

TMDB_BASE = "https://api.themoviedb.org/3"
# Tamanhos estaveis da API do TMDB (developer.themoviedb.org/reference/configuration-details).
# Nao vale gastar uma chamada em /configuration so pra confirmar isso a cada boot.
IMG_POSTER = "https://image.tmdb.org/t/p/w500"
IMG_THUMB = "https://image.tmdb.org/t/p/w185"
IMG_CAPA = "https://image.tmdb.org/t/p/w780"
_TIMEOUT = 15
_MAX_IMG_BYTES = 8 * 1024 * 1024

_RE_TITULO_ANO = re.compile(r"^(.*?)\s*\((\d{4})\)\s*$")


# ── Chave ────────────────────────────────────────────────────

def get_api_key():
    try:
        dados = json.loads(TMDB_KEY_PATH.read_text(encoding="utf-8"))
        return str(dados.get("api_key") or "")
    except (OSError, ValueError):
        return ""


def set_api_key(chave):
    chave = (chave or "").strip()
    tmp = TMDB_KEY_PATH.with_suffix(".json.tmp")
    tmp.write_text(json.dumps({"api_key": chave}, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, TMDB_KEY_PATH)
    try:
        os.chmod(TMDB_KEY_PATH, 0o600)
    except OSError:
        pass


def configurado():
    return bool(get_api_key())


# ── Cliente HTTP minimo (sem dependencia) ───────────────────

def _ctx_ssl():
    """Contexto TLS com CAs confiaveis mesmo onde o Python nao acha as do sistema
    (Python do python.org no macOS, app empacotado): tenta certifi, depois os
    caminhos comuns, e por fim o padrao."""
    try:
        import certifi
        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        pass
    for f in ("/etc/ssl/cert.pem", "/etc/ssl/certs/ca-certificates.crt"):
        if os.path.exists(f):
            return ssl.create_default_context(cafile=f)
    return ssl.create_default_context()


IDIOMAS = ("pt-BR", "en-US")


def idioma_valido(valor):
    """Idioma do metadado: so pt-BR ou en-US (padrao pt-BR)."""
    return valor if valor in IDIOMAS else "pt-BR"


def _get(caminho, params):
    chave = get_api_key()
    if not chave:
        return None, "Sem chave do TMDB configurada em Ajustes > Metadados"
    params = dict(params)
    params["api_key"] = chave
    params.setdefault("language", "pt-BR")
    url = TMDB_BASE + caminho + "?" + urllib.parse.urlencode(params)
    try:
        with urllib.request.urlopen(url, timeout=_TIMEOUT, context=_ctx_ssl()) as resp:
            corpo = resp.read()
        return json.loads(corpo.decode("utf-8")), None
    except urllib.error.HTTPError as e:
        if e.code == 401:
            return None, "Chave do TMDB invalida ou revogada"
        return None, "TMDB respondeu HTTP %d" % e.code
    except urllib.error.URLError as e:
        return None, "Falha ao alcancar o TMDB: %s" % e.reason
    except (ValueError, TimeoutError) as e:
        return None, "Falha ao falar com o TMDB: %s" % e


def _titulo_ano(nome_pasta):
    """'Nome do Filme (2020)' -> ('Nome do Filme', '2020'); sem ano: (nome, None).

    Mesma convencao de parenteses que queries.py ja usa pro fallback de
    titulo (year_match = re.search(r'\\((\\d{4})\\)', folder_name)) — aqui o
    ano tambem sai do titulo, porque buscar "Nome (2020)" no TMDB da resultado
    pior do que buscar "Nome" com o ano como filtro a parte.
    """
    nome = (nome_pasta or "").strip()
    m = _RE_TITULO_ANO.match(nome)
    if m:
        return m.group(1).strip(), m.group(2)
    return nome, None


# ── Busca (nunca aplica sozinha — so devolve candidatos) ────

def buscar_candidatos(nome_pasta, query=None, tipo="filme", idioma=None):
    """Candidatos do TMDB pro nome de uma pasta. 'query' sobrepoe o titulo
    derivado do nome, pra quando o palpite automatico erra feio."""
    titulo, ano = _titulo_ano(nome_pasta)
    if query:
        titulo, ano = _titulo_ano(query) if _RE_TITULO_ANO.match(query.strip()) else (query.strip(), ano)
    if not titulo:
        return [], None
    params = {"query": titulo, "include_adult": "false", "language": idioma_valido(idioma)}
    serie = tipo == "serie"
    if ano:
        params["first_air_date_year" if serie else "primary_release_year"] = ano
    dados, erro = _get("/search/tv" if serie else "/search/movie", params)
    if erro:
        return [], erro
    candidatos = []
    for r in (dados or {}).get("results", [])[:8]:
        candidatos.append({
            "id": r.get("id"),
            "titulo": (r.get("name") if serie else r.get("title"))
                      or r.get("original_title") or r.get("original_name") or "",
            "ano": (r.get("first_air_date" if serie else "release_date") or "")[:4] or None,
            "poster": (IMG_POSTER + r["poster_path"]) if r.get("poster_path") else None,
            "sinopse": r.get("overview") or "",
        })
    return candidatos, None


def detalhes(tmdb_id, idioma=None):
    return _get("/movie/%d" % int(tmdb_id),
                {"append_to_response": "credits", "language": idioma_valido(idioma)})


def para_movie_meta(dados):
    """Traduz a resposta do TMDB pro MESMO formato que nfo._parse_nfo produz
    — mesmas chaves, mesmos tipos — pra _save_nfo_to_db/_save_collection_to_db
    receberem algo identico ao que ja recebem hoje, sem adaptar nada la."""
    credits_ = dados.get("credits") or {}
    diretores = [c.get("name", "") for c in credits_.get("crew", []) if c.get("job") == "Director"]
    roteiristas = [c.get("name", "") for c in credits_.get("crew", [])
                   if c.get("job") in ("Screenplay", "Writer", "Story")]
    elenco = [{"name": c.get("name", ""), "role": c.get("character", ""), "thumb": ""}
              for c in credits_.get("cast", [])[:20]]
    colecao = dados.get("belongs_to_collection") or {}

    return {
        "title": dados.get("title") or dados.get("original_title"),
        "originaltitle": dados.get("original_title"),
        "year": (dados.get("release_date") or "")[:4] or None,
        "plot": dados.get("overview") or None,
        "outline": None,
        "tagline": dados.get("tagline") or None,
        "runtime": str(dados["runtime"]) if dados.get("runtime") else None,
        "mpaa": None,
        "country": [c.get("name", "") for c in dados.get("production_countries", [])],
        "premiered": dados.get("release_date") or None,
        "rating": ("%.1f" % dados["vote_average"]) if dados.get("vote_average") else None,
        "votes": str(dados["vote_count"]) if dados.get("vote_count") else None,
        "genres": [g.get("name", "") for g in dados.get("genres", [])],
        "studios": [c.get("name", "") for c in dados.get("production_companies", [])],
        "directors": diretores,
        "writers": roteiristas,
        "tags": [],
        "actors": elenco,
        "video_info": {},
        "audio_info": {},
        "source": "tmdb",
        "set_name": colecao.get("name") or None,
        "set_overview": None,
        # Usado so pra baixar a capa; nao faz parte do formato do NFO. O app so
        # baixa CAPA (poster), nunca fanart.
        "_poster_path": dados.get("poster_path"),
    }


# ── Series: detalhes + episodios por temporada ──────────────

def detalhes_serie(tmdb_id, idioma=None):
    return _get("/tv/%d" % int(tmdb_id),
                {"append_to_response": "credits", "language": idioma_valido(idioma)})


def para_serie_meta(dados):
    """Mesmo formato de para_movie_meta, a partir de um /tv/{id}."""
    credits_ = dados.get("credits") or {}
    elenco = [{"name": c.get("name", ""), "role": c.get("character", ""), "thumb": ""}
              for c in credits_.get("cast", [])[:20]]
    duracoes = dados.get("episode_run_time") or []
    estreia = dados.get("first_air_date") or None
    return {
        "title": dados.get("name") or dados.get("original_name"),
        "originaltitle": dados.get("original_name"),
        "year": (estreia or "")[:4] or None,
        "plot": dados.get("overview") or None,
        "outline": None,
        "tagline": dados.get("tagline") or None,
        "runtime": str(duracoes[0]) if duracoes else None,
        "mpaa": None,
        "country": list(dados.get("origin_country") or []),
        "premiered": estreia,
        "rating": ("%.1f" % dados["vote_average"]) if dados.get("vote_average") else None,
        "votes": str(dados["vote_count"]) if dados.get("vote_count") else None,
        "genres": [g.get("name", "") for g in dados.get("genres", [])],
        "studios": [c.get("name", "") for c in dados.get("production_companies", [])],
        "directors": [c.get("name", "") for c in dados.get("created_by", [])],
        "writers": [],
        "tags": [],
        "actors": elenco,
        "video_info": {},
        "audio_info": {},
        "source": "tmdb",
        "set_name": None,
        "set_overview": None,
        "_poster_path": dados.get("poster_path"),
        "_tmdb_id": dados.get("id"),
    }


def _episodios_da_temporada(tmdb_id, numero, idioma=None):
    dados, erro = _get("/tv/%d/season/%d" % (int(tmdb_id), int(numero)),
                       {"language": idioma_valido(idioma)})
    if erro or not dados:
        return [], erro
    saida = []
    for ep in dados.get("episodes", []):
        if ep.get("episode_number") is None:
            continue
        saida.append({
            "season": int(numero),
            "episode": int(ep["episode_number"]),
            "title": ep.get("name") or "",
            "plot": ep.get("overview") or "",
            "air_date": ep.get("air_date") or "",
            "rating": ("%.1f" % ep["vote_average"]) if ep.get("vote_average") else "",
            "runtime": str(ep["runtime"]) if ep.get("runtime") else "",
            "still": (IMG_CAPA + ep["still_path"]) if ep.get("still_path") else "",
        })
    return saida, None


def aplicar_serie(folder_path, tmdb_id, idioma=None, poster_path=None, plot=None, substituir=False):
    """Grava no banco os dados da serie e de todos os episodios de todas as
    temporadas. Devolve (ok, erro, total_episodios)."""
    dados, erro = detalhes_serie(tmdb_id, idioma)
    if erro:
        return False, erro, 0
    if not dados or not dados.get("id"):
        return False, "TMDB nao devolveu dados pra essa serie", 0

    episodios = []
    for temp in dados.get("seasons", []):
        numero = temp.get("season_number")
        if numero is None:
            continue
        eps, erro = _episodios_da_temporada(tmdb_id, numero, idioma)
        if erro:
            return False, erro, 0
        episodios.extend(eps)

    meta = _escolhas(para_serie_meta(dados), poster_path, plot)
    conn = get_db()
    try:
        _save_nfo_to_db(conn, folder_path, meta)
        conn.execute("DELETE FROM episodios_meta WHERE serie_path=?", (folder_path,))
        conn.executemany(
            "INSERT OR REPLACE INTO episodios_meta (serie_path, season, episode, "
            "title, plot, air_date, rating, runtime, still) VALUES (?,?,?,?,?,?,?,?,?)",
            [(folder_path, e["season"], e["episode"], e["title"], e["plot"],
              e["air_date"], e["rating"], e["runtime"], e["still"]) for e in episodios])
        conn.commit()
    finally:
        conn.close()

    # Pasta local: tvshow.nfo e UMA capa (poster.jpg) para a serie inteira;
    # nunca imagem por temporada ou episodio.
    if _sources.is_local(folder_path):
        pasta = _sources.local_real_path(folder_path)
        if pasta is not None and pasta.is_dir():
            _escrever_serie(pasta, meta, substituir)
    return True, None, len(episodios)


def _escrever_serie(pasta, meta, substituir):
    """tvshow.nfo + poster.jpg na pasta da serie. Sem `substituir`, so o que
    falta; com ele, o metadado novo sobrepoe o antigo."""
    nfo = pasta / "tvshow.nfo"
    if substituir or not nfo.exists():
        try:
            _escrever_atomico(nfo, _construir_nfo_xml(meta, "tvshow").encode("utf-8"))
        except OSError:
            pass
    if substituir:
        substituir_arquivos(pasta, meta, sem_nfo=True)
    else:
        escrever_arquivos(pasta, {"_poster_path": meta.get("_poster_path")}, sem_nfo=True)


# ── Escrita local: confinada, nao-destrutiva, atomica ───────

def _escrever_atomico(caminho, dados_bytes):
    tmp = caminho.with_suffix(caminho.suffix + ".tmp")
    tmp.write_bytes(dados_bytes)
    os.replace(tmp, caminho)


def _baixar_imagem(url):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "Midnight Media Server"})
        with urllib.request.urlopen(req, timeout=_TIMEOUT, context=_ctx_ssl()) as resp:
            dados = resp.read(_MAX_IMG_BYTES + 1)
        if len(dados) > _MAX_IMG_BYTES:
            return None
        return dados
    except (OSError, ValueError, http.client.HTTPException) as e:
        aviso("scraper: imagem nao baixou (%s)" % url[:60], e)
        return None


def _construir_nfo_xml(meta, raiz="movie"):
    """XML no formato que nfo._parse_nfo ja sabe ler de volta — inclusive
    <ratings><rating> aninhado, que e a forma que rating_info() procura
    primeiro, e <set> para colecao. `raiz` e "movie" ou "tvshow"."""
    def tag(nome, valor):
        if not valor:
            return ""
        return "  <%s>%s</%s>\n" % (nome, _xml_escape(str(valor)), nome)

    def tags(nome, valores):
        return "".join(tag(nome, v) for v in (valores or []) if v)

    partes = ["<%s>\n" % raiz]
    partes.append(tag("title", meta.get("title")))
    partes.append(tag("originaltitle", meta.get("originaltitle")))
    if raiz == "tvshow":
        partes.append(tag("showtitle", meta.get("title")))
    partes.append(tag("year", meta.get("year")))
    partes.append(tag("plot", meta.get("plot")))
    partes.append(tag("tagline", meta.get("tagline")))
    partes.append(tag("runtime", meta.get("runtime")))
    partes.append(tag("premiered", meta.get("premiered")))
    if meta.get("rating"):
        partes.append("  <ratings>\n    <rating>\n")
        partes.append("    " + tag("value", meta.get("rating")))
        partes.append("    " + tag("votes", meta.get("votes")))
        partes.append("    </rating>\n  </ratings>\n")
    partes.append(tags("genre", meta.get("genres")))
    partes.append(tags("studio", meta.get("studios")))
    partes.append(tags("country", meta.get("country")))
    partes.append(tags("director", meta.get("directors")))
    partes.append(tags("credits", meta.get("writers")))
    for ator in meta.get("actors") or []:
        if not ator.get("name"):
            continue
        partes.append("  <actor>\n")
        partes.append("    " + tag("name", ator.get("name")))
        partes.append("    " + tag("role", ator.get("role")))
        partes.append("  </actor>\n")
    partes.append(tag("source", meta.get("source")))
    if raiz == "tvshow":
        partes.append(tag("tmdbid", meta.get("_tmdb_id")))
    if meta.get("set_name"):
        partes.append("  <set>\n")
        partes.append("    " + tag("name", meta.get("set_name")))
        if meta.get("set_overview"):
            partes.append("    " + tag("overview", meta.get("set_overview")))
        partes.append("  </set>\n")
    partes.append("</%s>\n" % raiz)
    return "".join(partes)


def construir_episodio_nfo(serie_titulo, ep):
    """<episodedetails> de um episodio (sem imagem: a capa e unica da serie)."""
    def tag(nome, valor):
        return "  <%s>%s</%s>\n" % (nome, _xml_escape(str(valor)), nome) if valor not in (None, "") else ""
    return ("<episodedetails>\n" + tag("title", ep.get("title")) + tag("showtitle", serie_titulo)
            + tag("season", ep.get("season")) + tag("episode", ep.get("episode"))
            + tag("plot", ep.get("plot")) + tag("runtime", ep.get("runtime"))
            + tag("aired", ep.get("air_date")) + tag("premiered", ep.get("air_date"))
            + ("  <ratings>\n    <rating>\n      <value>%s</value>\n    </rating>\n  </ratings>\n"
               % _xml_escape(str(ep["rating"])) if ep.get("rating") else "")
            + "</episodedetails>\n")


def _escrever_local_se_possivel(folder_path, meta):
    """So mexe em fonte local (a nuvem e somente leitura) e so grava o que
    ainda nao existe — nunca sobrescreve NFO ou arte que ja esteja na pasta,
    porque pode ser curadoria manual de quem organizou o acervo antes."""
    if not _sources.is_local(folder_path):
        return
    pasta = _sources.local_real_path(folder_path)
    if pasta is None or not pasta.is_dir():
        return
    escrever_arquivos(pasta, meta)


def escrever_arquivos(pasta, meta, nome_nfo=None, poster_path=None, sem_capa=False,
                      sem_nfo=False):
    """Grava NFO e poster.jpg em `pasta` (Path), so o que falta. Nunca fanart.
    `nome_nfo` e o nome do .nfo novo (sem extensao); padrao: nome da pasta.
    `poster_path` e a capa escolhida (caminho do TMDB); sem ele vale a capa
    principal do filme. `sem_capa` pula a capa."""
    novos = []
    try:
        existentes = list(pasta.iterdir())
    except OSError:
        return novos

    tem_nfo = any(p.suffix.lower() == ".nfo" for p in existentes)
    if not tem_nfo and not sem_nfo:
        nfo_path = pasta / ((nome_nfo or pasta.name) + ".nfo")
        try:
            _escrever_atomico(nfo_path, _construir_nfo_xml(meta).encode("utf-8"))
            novos.append(nfo_path)
        except OSError:
            pass

    tem_poster = any(p.stem.lower() in ("poster", "capa", "cover", "folder")
                     and p.suffix.lower() in (".jpg", ".jpeg", ".png") for p in existentes)
    escolhida = poster_path if _capa_valida(poster_path) else meta.get("_poster_path")
    if not tem_poster and not sem_capa and escolhida:
        dados_img = _baixar_imagem(IMG_POSTER + escolhida)
        if dados_img:
            try:
                _escrever_atomico(pasta / "poster.jpg", dados_img)
                novos.append(pasta / "poster.jpg")
            except OSError:
                pass

    return novos


# ── Capas: escolher entre as do TMDB ────────────────────────

_RE_CAPA = re.compile(r"^/[A-Za-z0-9_-]{5,60}\.(jpg|jpeg|png)$")


def _capa_valida(caminho):
    """Caminho de imagem do TMDB (o host e fixo; so o nome vem de fora)."""
    return bool(caminho and _RE_CAPA.match(str(caminho)))


def listar_capas(tmdb_id, tipo="filme", idioma=None):
    """Capas (posters) do filme ou serie para a pessoa escolher: as do idioma
    escolhido primeiro, depois as sem idioma e o resto, cada grupo pela nota."""
    idioma = idioma_valido(idioma)
    dados, erro = _get(("/tv/%d/images" if tipo == "serie" else "/movie/%d/images") % int(tmdb_id),
                       {"include_image_language": "pt,en,null", "language": idioma})
    if erro:
        return [], erro
    saida = []
    for p in (dados or {}).get("posters", [])[:60]:
        caminho = p.get("file_path")
        if not _capa_valida(caminho):
            continue
        saida.append({
            "path": caminho,
            "idioma": p.get("iso_639_1") or "",
            "largura": p.get("width"), "altura": p.get("height"),
            "nota": p.get("vote_average") or 0,
            "thumb": IMG_THUMB + caminho,
        })
    ordem = {"pt": 0, "": 1, "en": 2} if idioma == "pt-BR" else {"en": 0, "": 1, "pt": 2}
    saida.sort(key=lambda c: (ordem.get(c["idioma"], 3), -float(c["nota"] or 0)))
    return saida, None


_NOMES_CAPA = ("poster", "capa", "cover", "folder")


def aplicar_capa(folder_path, tmdb_id, poster_path):
    """Troca a capa de UM filme em pasta LOCAL pela escolhida. A capa antiga
    e sobrescrita (nao guarda copia). Devolve (ok, erro)."""
    if not _capa_valida(poster_path):
        return False, "Capa inválida."
    if not _sources.is_local(folder_path):
        return False, "A nuvem é somente leitura: a capa só pode ser trocada em filmes de fontes locais."
    pasta = _sources.local_real_path(folder_path)
    if pasta is None or not pasta.is_dir():
        return False, "Pasta não encontrada."
    dados_img = _baixar_imagem(IMG_CAPA + poster_path)
    if not dados_img:
        return False, "Não foi possível baixar a capa."
    try:
        for p in sorted(pasta.iterdir()):
            if p.is_file() and p.stem.lower() in _NOMES_CAPA \
                    and p.suffix.lower() in (".jpg", ".jpeg", ".png"):
                if p.name != "poster.jpg":
                    p.unlink()
                break
        _escrever_atomico(pasta / "poster.jpg", dados_img)
    except OSError as e:
        return False, "Não foi possível gravar a capa: %s" % e
    return True, None


# ── Aplicar: o unico caminho que grava alguma coisa ─────────

def substituir_arquivos(pasta, meta, sem_nfo=False):
    """Troca o .nfo e o poster da pasta pelos do TMDB, sobrescrevendo o que
    existia (nao guarda copia anterior). `sem_nfo` troca so a capa (serie).
    Devolve True se gravou o .nfo."""
    try:
        existentes = [p for p in pasta.iterdir() if p.is_file()]
    except OSError:
        return False
    nfos = [p for p in existentes if p.suffix.lower() == ".nfo"]
    nome_nfo = nfos[0].stem if nfos else pasta.name
    gravou = False
    if not sem_nfo:
        try:
            _escrever_atomico(pasta / (nome_nfo + ".nfo"), _construir_nfo_xml(meta).encode("utf-8"))
            gravou = True
        except OSError:
            pass
    escolhida = meta.get("_poster_path")
    if escolhida and _capa_valida(escolhida):
        dados_img = _baixar_imagem(IMG_POSTER + escolhida)
        if dados_img:
            try:
                for p in existentes:
                    if p.stem.lower() in _NOMES_CAPA and p.suffix.lower() in (".jpg", ".jpeg", ".png") \
                            and p.name != "poster.jpg":
                        p.unlink()
                _escrever_atomico(pasta / "poster.jpg", dados_img)
            except OSError:
                pass
    return gravou


def _escolhas(meta, poster_path=None, plot=None):
    """Aplica as escolhas da pessoa por cima do que veio do TMDB: a capa
    escolhida na grade e a sinopse (que ela pode ter editado)."""
    if poster_path and _capa_valida(poster_path):
        meta["_poster_path"] = poster_path
    if isinstance(plot, str) and plot.strip():
        meta["plot"] = plot.strip()[:5000]
    return meta


def aplicar(folder_path, tmdb_id, substituir=False, idioma=None, poster_path=None, plot=None):
    """Busca os detalhes de UM filme escolhido na tela de revisao, grava no
    banco e, se der, escreve na pasta local. Com `substituir`, o metadado novo
    SOBREPOE o que ja existe (banco, .nfo e poster), sem guardar o antigo.
    Devolve (ok, erro)."""
    dados, erro = detalhes(tmdb_id, idioma)
    if erro:
        return False, erro
    if not dados or not dados.get("id"):
        return False, "TMDB nao devolveu dados pra esse filme"

    meta = _escolhas(para_movie_meta(dados), poster_path, plot)
    conn = get_db()
    try:
        _save_nfo_to_db(conn, folder_path, meta)
        conn.commit()
    finally:
        conn.close()

    if substituir and _sources.is_local(folder_path):
        pasta = _sources.local_real_path(folder_path)
        if pasta is not None and pasta.is_dir():
            substituir_arquivos(pasta, meta)
            return True, None
    _escrever_local_se_possivel(folder_path, meta)
    return True, None


# ── Fila: filmes que nunca tiveram metadado nenhum ──────────

def listar_pendentes(limite=200):
    """Pastas de filme sem nenhuma linha em movie_meta — nunca tiveram NFO
    nem foram enriquecidas pelo TMDB. E a lista que a tela de revisao mostra;
    nao ha estado persistido de fila, e recalculada a cada abertura."""
    conn = get_db()
    try:
        rows = conn.execute(
            """SELECT f.path, f.name, f.tipo FROM folders f
               LEFT JOIN movie_meta m ON m.folder_path = f.path
               WHERE f.has_video = 1 AND f.depth >= 1 AND f.tipo IN ('filme', 'serie')
                 AND ((f.tipo = 'filme' AND m.folder_path IS NULL)
                   OR (f.tipo = 'serie' AND NOT EXISTS (
                         SELECT 1 FROM episodios_meta e WHERE e.serie_path = f.path)))
               ORDER BY f.name COLLATE NOCASE ASC
               LIMIT ?""",
            (limite,),
        ).fetchall()
        total = conn.execute(
            """SELECT COUNT(*) as c FROM folders f
               LEFT JOIN movie_meta m ON m.folder_path = f.path
               WHERE f.has_video = 1 AND f.depth >= 1 AND f.tipo IN ('filme', 'serie')
                 AND ((f.tipo = 'filme' AND m.folder_path IS NULL)
                   OR (f.tipo = 'serie' AND NOT EXISTS (
                         SELECT 1 FROM episodios_meta e WHERE e.serie_path = f.path)))"""
        ).fetchone()["c"]
        # Filmes soltos (local): entram na revisão; ao aplicar viram pasta.
        soltos = [r for r in conn.execute(
            """SELECT fo.path || '/' || fi.name AS path, fi.name AS name
               FROM files fi JOIN folders fo ON fo.path = fi.folder_path
               WHERE fi.file_type = 'video' AND fo.has_video = 0 AND fo.depth >= 1
               ORDER BY fi.name COLLATE NOCASE ASC"""
        ).fetchall() if _sources.is_local(r["path"])]
    finally:
        conn.close()
    itens = [{"path": r["path"], "name": r["name"], "tipo": r["tipo"]} for r in rows]
    itens += [{"path": r["path"], "name": r["name"], "tipo": "filme"} for r in soltos]
    return itens, total + len(soltos)
