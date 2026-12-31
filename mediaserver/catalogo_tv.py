"""Catálogo inteiro do perfil, de uma vez, para o app nativo da TV.

As telas do app (Início, grades com filtro por gênero, Explorar, Buscar,
listas por pessoa ou coleção) trabalham sobre o acervo todo, como o protótipo
"Videoteca". Em vez de dezenas de pedidos — pesados para o Wi-Fi fraco de uma
TV —, uma resposta só com o que essas telas mostram. O detalhe completo de um
título (arquivos, imagens) continua em /api/movie-detail e /api/serie.

Segue as mesmas regras das listagens do site: o perfil infantil só vê o que
foi marcado para ele, e os outros perfis não veem a pasta kids.
"""

import json

from .db import get_db, perfil_atual
from .queries import (_assistidos_alvo, cached_all_movies, cached_all_collections,
                      cached_series_list)

ELENCO_MAX = 16


def _lista_json(valor):
    try:
        v = json.loads(valor) if valor else []
    except ValueError:
        return []
    return v if isinstance(v, list) else []


def _tamanho(bytes_):
    gb = bytes_ / 1e9
    if gb >= 1:
        return ("%.1f GB" % gb).replace(".", ",")
    return "%d MB" % max(1, round(bytes_ / 1e6))


def _metas(conn, caminhos):
    saida = {}
    caminhos = sorted(set(caminhos))
    for i in range(0, len(caminhos), 400):
        lote = caminhos[i:i + 400]
        marca = ",".join("?" * len(lote))
        for r in conn.execute(f"SELECT * FROM movie_meta WHERE folder_path IN ({marca})", lote):
            saida[r["folder_path"]] = r
    return saida


def _videos_e_legendas(conn, pastas):
    """Maior vídeo de cada pasta (para "MP4, 1,9 GB") e se ela tem legenda."""
    video, legenda = {}, set()
    pastas = sorted(set(pastas))
    for i in range(0, len(pastas), 400):
        lote = pastas[i:i + 400]
        marca = ",".join("?" * len(lote))
        for r in conn.execute(
                f"SELECT folder_path, name, size, file_type FROM files "
                f"WHERE folder_path IN ({marca}) AND file_type IN ('video','subtitle')", lote):
            if r["file_type"] == "subtitle":
                legenda.add(r["folder_path"])
            elif r["size"] >= video.get(r["folder_path"], ("", -1))[1]:
                video[r["folder_path"]] = (r["name"], r["size"])
    return video, legenda


def _episodios_das_series(conn, series):
    """Caminho de cada episódio (arquivo de vídeo) de cada série."""
    saida = {}
    for s in series:
        base = s["path"]
        saida[base] = [r["arquivo"] for r in conn.execute(
            """SELECT folder_path || '/' || name AS arquivo FROM files
               WHERE file_type = 'video'
                 AND (folder_path = ? OR substr(folder_path, 1, length(?) + 1) = ? || '/')""",
            (base, base, base))]
    return saida


def montar(so_infantil=False):
    filmes = cached_all_movies(so_infantil, "filmes")
    shows = cached_all_movies(so_infantil, "shows")
    series = cached_series_list(so_infantil)
    colecoes = cached_all_collections(so_infantil)

    conn = get_db()
    try:
        itens = [(m, "filme") for m in filmes] + [(m, "show") for m in shows] + [(s, "serie") for s in series]
        caminhos = [m["path"] for m, _ in itens]
        metas = _metas(conn, caminhos)
        pastas_video = [m["path"] if not m.get("is_file") else m["path"].rsplit("/", 1)[0] for m, _ in itens]
        video, legenda = _videos_e_legendas(conn, pastas_video)
        mods = {}
        for i in range(0, len(caminhos), 400):
            lote = caminhos[i:i + 400]
            marca = ",".join("?" * len(lote))
            for r in conn.execute(f"SELECT path, mod_time FROM folders WHERE path IN ({marca})", lote):
                mods[r["path"]] = r["mod_time"]
        assistidos = _assistidos_alvo(conn)
        episodios = _episodios_das_series(conn, series)
        progresso = {r["folder_path"]: r for r in conn.execute(
            "SELECT folder_path, position_seconds, duration_seconds, updated_at FROM watch_progress "
            "WHERE profile_id = ? AND position_seconds > 0", (perfil_atual(),))}
        membros = {}
        for c in colecoes:
            membros[c["id"]] = [r["folder_path"] for r in conn.execute(
                "SELECT folder_path FROM colecoes_filmes WHERE colecao_id = ? ORDER BY rowid",
                (c["id"],))]
    finally:
        conn.close()

    presentes = set(caminhos)
    saida = []
    for m, tipo in itens:
        caminho = m["path"]
        solto = bool(m.get("is_file"))
        pasta = caminho.rsplit("/", 1)[0] if solto else caminho
        meta = metas.get(caminho)
        extras = {}
        if meta and meta["extras"]:
            try:
                extras = json.loads(meta["extras"]) or {}
            except ValueError:
                extras = {}
        capa = m.get("poster")
        if capa and "/" not in capa:
            capa = pasta + "/" + capa
        item = {
            "path": caminho, "tipo": tipo, "t": m.get("title") or m.get("name"),
            "capa": capa, "mod": mods.get(caminho) or "",
        }
        if solto:
            item["solto"] = True
        if meta:
            elenco = [[a.get("name", ""), a.get("role", "")]
                      for a in _lista_json(meta["cast_list"])[:ELENCO_MAX] if a.get("name")]
            item.update({
                "a": meta["year"] or "", "g": _lista_json(meta["genres"]),
                "n": meta["rating"] or "", "v": meta["votes"] or "",
                "p": meta["plot"] or "", "f": meta["tagline"] or "",
                "dir": _lista_json(meta["directors"]), "r": _lista_json(meta["writers"]),
                "el": elenco,
                "o": extras.get("originaltitle") or "", "m": extras.get("runtime") or "",
                "s": extras.get("studios") or [], "c": extras.get("country") or [],
                "e": extras.get("premiered") or "",
            })
        if tipo == "serie":
            eps = episodios.get(caminho, [])
            item["total"] = len(eps)
            item["vistos"] = sum(1 for e in eps if e in assistidos)
            item["visto"] = bool(eps) and item["vistos"] == len(eps)
        else:
            item["visto"] = caminho in assistidos
            p = progresso.get(caminho)
            if p:
                item["pos"], item["dur"] = p["position_seconds"], p["duration_seconds"]
            nome_video, tamanho = video.get(pasta, ("", 0))
            if nome_video and not solto:
                item["arq"] = nome_video.rsplit(".", 1)[-1].upper() + ", " + _tamanho(tamanho)
            item["leg"] = pasta in legenda
        saida.append(item)

    return {
        "infantil": bool(so_infantil),
        "itens": saida,
        "colecoes": [{"nome": c["name"], "itens": [p for p in membros.get(c["id"], []) if p in presentes]}
                     for c in colecoes],
    }
