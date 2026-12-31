"""Metadados NFO (formato Kodi / tinyMediaManager).

Usado tanto pelo scanner (grava no banco durante a varredura) quanto pelas
consultas (le do banco, com fallback pra nuvem).
"""

import json
import re
import subprocess
import sys
import unicodedata
import time
from .log import aviso
import xml.etree.ElementTree as ET

from .config import MAX_NFO_BYTES
from .db import get_db
from .paths import rc_remote as _rc_remote
from . import localfs as _localfs
from . import sources as _sources

# Campos do NFO sem coluna propria em movie_meta: vao juntos, em JSON, na coluna
# `extras`. O valor e o que a ficha recebe quando o NFO nao traz o campo.
_EXTRAS_VAZIOS = {
    "originaltitle": None, "outline": None, "runtime": None, "mpaa": None,
    "country": [], "premiered": None, "studios": [], "tags": [], "source": None,
    "set_name": None, "set_overview": None, "tmdbid": None,
}


def _extras_json(nfo_data):
    """Os campos de _EXTRAS_VAZIOS presentes em nfo_data, em JSON."""
    extras = {k: nfo_data[k] for k in _EXTRAS_VAZIOS if nfo_data.get(k)}
    if nfo_data.get("_tmdb_id"):        # nome do campo quando vem do scraper
        extras.setdefault("tmdbid", str(nfo_data["_tmdb_id"]))
    return json.dumps(extras, ensure_ascii=False)


def _numero(valor, decimais):
    """Normaliza nota/votos de NFO para numero em texto, ou None (qualquer outra coisa)."""
    if valor is None:
        return None
    t = str(valor).strip().replace(",", ".") if decimais else re.sub(r"[.,\s]", "", str(valor).strip())
    if not re.fullmatch(r"\d{1,9}(\.\d{1,3})?" if decimais else r"\d{1,12}", t):
        return None
    return t


def _parse_nfo(xml_text):
    """Parse Kodi-style NFO XML into a dict of metadata."""
    # NFOs legitimos nao declaram entidades. Recusar <!ENTITY fecha o vetor de
    # bomba XML (billion laughs) do ElementTree sem dependencia externa.
    if xml_text and "<!ENTITY" in xml_text.upper():
        sys.stderr.write("[Midnight Media Server] NFO recusado: declara entidades XML\n")
        return None
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return None

    def text(tag):
        el = root.find(tag)
        return el.text.strip() if el is not None and el.text else None

    def texts(tag):
        return [el.text.strip() for el in root.findall(tag) if el.text]

    def rating_info():
        """Extract rating value + votes from <ratings><rating>."""
        r = root.find("ratings/rating")
        if r is not None:
            val = r.findtext("value", "").strip()
            votes = r.findtext("votes", "").strip()
            return val, votes
        return text("rating"), None

    rating_val, rating_votes = rating_info()
    # nota e votos so existem como numero: texto livre do NFO nao segue para a interface
    rating_val = _numero(rating_val, decimais=True)
    rating_votes = _numero(rating_votes, decimais=False)

    # Actors
    actors = []
    for actor in root.findall("actor"):
        name = actor.findtext("name", "").strip()
        role = actor.findtext("role", "").strip()
        thumb = actor.findtext("thumb", "").strip()
        if name:
            actors.append({"name": name, "role": role, "thumb": thumb})

    # Directors / Writers / Producers
    directors = texts("director")
    writers = texts("credits")

    # NFO can have <streamdetails> with video/audio info
    video_info = {}
    v = root.find("fileinfo/streamdetails/video")
    if v is not None:
        for child in v:
            video_info[child.tag] = child.text.strip() if child.text else ""

    audio_info = {}
    for a in root.findall("fileinfo/streamdetails/audio"):
        for child in a:
            audio_info[child.tag] = child.text.strip() if child.text else ""

    # Colecao (movie set). O tinyMediaManager grava assim ao agrupar um
    # conjunto; o Kodi tambem le esse formato. Aceita as duas formas que
    # aparecem na pratica: <set><name>X</name></set> e o antigo <set>X</set>.
    set_name = None
    set_overview = None
    set_el = root.find("set")
    if set_el is not None:
        nome = set_el.findtext("name")
        if nome and nome.strip():
            set_name = nome.strip()
            resumo = set_el.findtext("overview")
            set_overview = resumo.strip() if resumo and resumo.strip() else None
        elif set_el.text and set_el.text.strip():
            set_name = set_el.text.strip()

    return {
        "set_name": set_name,
        "set_overview": set_overview,
        "title": text("title"),
        "originaltitle": text("originaltitle"),
        "year": text("year"),
        "plot": text("plot"),
        "outline": text("outline"),
        "tagline": text("tagline"),
        "runtime": text("runtime"),
        "mpaa": text("mpaa"),
        "country": texts("country"),
        "premiered": text("premiered"),
        "rating": rating_val,
        "votes": rating_votes,
        "genres": texts("genre"),
        "studios": texts("studio"),
        "directors": directors,
        "writers": writers,
        "tags": texts("tag"),
        "actors": actors,
        "video_info": video_info,
        "audio_info": audio_info,
        "source": text("source"),
        "tmdbid": text("tmdbid"),
    }


def _local_nfo_file(folder_path):
    """Arquivo .nfo de uma pasta local.

    Prefere o nome da pasta (convencao do Kodi/tinyMediaManager) e cai para
    qualquer .nfo presente — no disco listar a pasta e barato, entao vale
    aceitar acervos gravados como "movie.nfo".
    """
    folder = _sources.local_real_path(folder_path)
    if folder is None or not folder.is_dir():
        return None

    def _confinado(nome):
        # Cada candidato passa pela fronteira da fonte (local_real_path): um .nfo que e
        # symlink para FORA da fonte (um acervo malicioso: .nfo -> arquivo de outra pasta)
        # era lido e o conteudo entrava nos metadados do filme.
        real = _sources.local_real_path(folder_path.rstrip("/") + "/" + nome)
        return real if real is not None and real.is_file() else None

    preferred = _confinado(folder.name + ".nfo")
    if preferred is not None:
        return preferred
    try:
        for entry in sorted(folder.iterdir()):
            if entry.suffix.lower() == ".nfo":
                real = _confinado(entry.name)
                if real is not None:
                    return real
    except OSError:
        pass
    return None


def _glob_literal(nome):
    """Nome de arquivo como filtro literal do rclone (escapa os curingas)."""
    return re.sub(r"([\\*?\[\]{}])", r"\\\1", nome)


def _fetch_nfo_raw(folder_path, nome_nfo=None):
    """Texto XML do NFO de um filme, direto da fonte. Sem cache.

    Despacha por fonte: pasta local le do disco, nuvem continua no rclone cat.
    """
    if _sources.is_local(folder_path):
        nfo_file = _local_nfo_file(folder_path)
        if nfo_file is None:
            return None
        raw = _localfs.read_bytes(nfo_file, MAX_NFO_BYTES)
        if raw is None:
            sys.stderr.write("[Midnight Media Server] NFO ignorado (acima de %d bytes): %s\n"
                             % (MAX_NFO_BYTES, nfo_file))
            return None
        try:
            return raw.decode("utf-8")
        except UnicodeDecodeError:
            return raw.decode("latin-1", errors="replace")

    pasta = folder_path.strip('/')
    nome = nome_nfo or (pasta.split('/')[-1] + ".nfo")
    nfo_path = f"{pasta}/{nome}"
    try:
        remote_dir = _rc_remote(pasta)
    except ValueError:
        return None
    try:
        # "rclone cat <pasta> --include <nome>" e nao "rclone cat <pasta>/<nome>":
        # no B2 um nome com acento decomposto (NFD, como o macOS grava) volta
        # VAZIO e sem erro quando o arquivo e pedido direto; listando a pasta
        # e filtrando pelo nome (em NFC: e assim que o rclone compara o filtro),
        # o rclone acha o objeto.
        result = subprocess.run(
            ["rclone", "cat", "--max-depth", "1", "--include",
             "/" + _glob_literal(unicodedata.normalize("NFC", nome)), remote_dir],
            capture_output=True, text=True, timeout=15
        )
        if result.returncode != 0:
            return None
        if len(result.stdout) > MAX_NFO_BYTES:
            sys.stderr.write("[Midnight Media Server] NFO ignorado (acima de %d bytes): %s\n"
                             % (MAX_NFO_BYTES, nfo_path))
            return None
        return result.stdout
    except (OSError, ValueError, subprocess.SubprocessError) as e:
        aviso("nfo: rclone cat falhou em %s" % nfo_path, e)
        return None


def _save_nfo_to_db(conn, folder_path, nfo_data):
    """Save parsed NFO metadata into movie_meta table."""
    conn.execute("""INSERT OR REPLACE INTO movie_meta
        (folder_path, title, year, plot, rating, votes, genres, tagline,
         directors, writers, cast_list, video_info, audio_info, extras, updated_at)
        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", (
        folder_path,
        nfo_data.get("title"),
        nfo_data.get("year"),
        nfo_data.get("plot"),
        nfo_data.get("rating"),
        nfo_data.get("votes"),
        json.dumps(nfo_data.get("genres", []), ensure_ascii=False),
        nfo_data.get("tagline"),
        json.dumps(nfo_data.get("directors", []), ensure_ascii=False),
        json.dumps(nfo_data.get("writers", []), ensure_ascii=False),
        json.dumps(nfo_data.get("actors", []), ensure_ascii=False),
        json.dumps(nfo_data.get("video_info", {}), ensure_ascii=False),
        json.dumps(nfo_data.get("audio_info", {}), ensure_ascii=False),
        _extras_json(nfo_data),
        time.time(),
    ))


def _fetch_nfo_from_db(folder_path):
    """Read parsed NFO metadata from movie_meta table."""
    conn = get_db()
    row = conn.execute(
        "SELECT * FROM movie_meta WHERE folder_path=?", (folder_path,)
    ).fetchone()
    conn.close()
    if not row:
        return None
    return {
        **_EXTRAS_VAZIOS,
        **(json.loads(row["extras"]) if row["extras"] else {}),
        "title": row["title"],
        "year": row["year"],
        "plot": row["plot"],
        "rating": row["rating"],
        "votes": row["votes"],
        "genres": json.loads(row["genres"]) if row["genres"] else [],
        "tagline": row["tagline"],
        "directors": json.loads(row["directors"]) if row["directors"] else [],
        "writers": json.loads(row["writers"]) if row["writers"] else [],
        "actors": json.loads(row["cast_list"]) if row["cast_list"] else [],
        "video_info": json.loads(row["video_info"]) if row["video_info"] else {},
        "audio_info": json.loads(row["audio_info"]) if row["audio_info"] else {},
    }


def completar_extras():
    """Le de novo o NFO dos titulos gravados antes da coluna `extras` existir.

    So preenche `extras`: o resto da linha pode ter sido corrigido na tela de
    metadados, e na nuvem (somente leitura) o banco e o unico lugar disso. Pelo
    mesmo motivo, se o NFO fala de outro titulo/ano, nada dele e aproveitado.
    NFO que nao deu para ler fica para a proxima varredura. A leitura, lenta na
    nuvem, acontece fora de transacao. Devolve quantos foram completados.
    """
    conn = get_db()
    feitos = falhas_nuvem = 0
    try:
        pendentes = {}
        for r in conn.execute(
                """SELECT m.folder_path, m.title, m.year, a.name
                   FROM movie_meta m JOIN files a ON a.folder_path = m.folder_path
                   WHERE m.extras IS NULL AND lower(a.name) LIKE '%.nfo'
                   ORDER BY m.folder_path, a.name""").fetchall():
            pendentes.setdefault(r["folder_path"], []).append(r)
        for pasta, linhas in pendentes.items():
            local = _sources.is_local(pasta)
            if not local and falhas_nuvem >= 3:
                continue        # nuvem fora do ar: nao espera o timeout de cada um
            # mesma escolha do scanner: o .nfo com o nome da pasta, senao o primeiro
            nomes = [r["name"] for r in linhas]
            preferido = pasta.rsplit("/", 1)[-1] + ".nfo"
            raw = _fetch_nfo_raw(pasta, preferido if preferido in nomes else nomes[0])
            if not raw:
                falhas_nuvem += 0 if local else 1
                continue
            falhas_nuvem = 0 if not local else falhas_nuvem
            dados = _parse_nfo(raw) or {}
            mesmo = all((dados.get(k) or "") == (linhas[0][k] or "") for k in ("title", "year"))
            conn.execute(
                "UPDATE movie_meta SET extras=? WHERE folder_path=? AND extras IS NULL",
                (_extras_json(dados) if mesmo else "{}", pasta))
            conn.commit()
            feitos += mesmo
    finally:
        conn.close()
    return feitos


def _titulos_nfo_de_pastas(conn, pastas):
    """Título do NFO por pasta, numa consulta só.

    Os laços da home chamavam _fetch_nfo_from_db por linha — cada chamada
    abria a própria conexão. Fatiado em lotes de 400 (teto de variáveis do
    SQLite).
    """
    saida = {}
    pastas = sorted({p for p in pastas if p})
    for i in range(0, len(pastas), 400):
        lote = pastas[i:i + 400]
        marca = ",".join("?" * len(lote))
        for row in conn.execute(
                f"SELECT folder_path, title FROM movie_meta "
                f"WHERE folder_path IN ({marca})", lote):
            saida[row["folder_path"]] = row["title"]
    return saida


def _fetch_nfo(folder_path):
    """Metadados do NFO, do banco quando ja indexado, da fonte quando nao."""
    # Try DB cache first
    from_db = _fetch_nfo_from_db(folder_path)
    if from_db:
        return from_db

    # Fallback: le da fonte (disco ou nuvem) e memoriza pra proxima
    raw = _fetch_nfo_raw(folder_path)
    if not raw:
        return None
    parsed = _parse_nfo(raw)
    if parsed:
        conn = get_db()
        try:
            _save_nfo_to_db(conn, folder_path, parsed)
            conn.commit()
        finally:
            conn.close()
    return parsed
