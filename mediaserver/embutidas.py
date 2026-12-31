"""Legendas embutidas no video (MKV/MP4 com varias linguas).

Quando nao ha .srt ao lado do filme, o player olha as faixas de texto de dentro
do arquivo. Cada faixa vira um caminho virtual "<video>#sub=N" (N = posicao
entre as faixas de legenda), servido como WebVTT pelo /api/subtitle.

So fontes locais: o ffprobe/ffmpeg leem o arquivo no disco. Sem ffprobe/ffmpeg
instalado, devolve vazio e tudo segue como antes. Legenda de imagem (PGS,
DVD) fica de fora: nao ha como virar texto.
"""

import hashlib
import json
import re
import subprocess

from . import prepare
from .config import SUBS_CACHE_DIR

_TEXTO = {"subrip", "srt", "ass", "ssa", "mov_text", "webvtt", "text"}
_VIRTUAL = re.compile(r"^(.*)#sub=(\d+)$")
_cache = {}  # (caminho, mtime, tamanho) -> faixas


def separa(caminho):
    """'/x/filme.mkv#sub=2' -> ('/x/filme.mkv', 2); None se nao for virtual."""
    m = _VIRTUAL.match(str(caminho))
    return (m.group(1), int(m.group(2))) if m else None


def faixas(real):
    """Faixas de legenda em texto: [{n, lang, title, default}]."""
    try:
        st = real.stat()
    except OSError:
        return []
    chave = (str(real), st.st_mtime_ns, st.st_size)
    if chave in _cache:
        return _cache[chave]
    ffprobe = prepare._ffprobe_bin()
    out = []
    if ffprobe:
        try:
            r = subprocess.run(
                [ffprobe, "-v", "error"] + prepare._SO_ARQUIVO +
                ["-select_streams", "s", "-print_format", "json",
                 "-show_streams", str(real)],
                capture_output=True, timeout=30)
            if r.returncode == 0:
                subs = json.loads(r.stdout or b"{}").get("streams", [])
                for n, s in enumerate(subs):
                    if s.get("codec_name") not in _TEXTO:
                        continue
                    tags = s.get("tags") or {}
                    out.append({
                        "n": n,
                        "lang": (tags.get("language") or "").lower(),
                        "title": tags.get("title") or "",
                        "default": bool((s.get("disposition") or {}).get("default")),
                    })
        except (OSError, subprocess.SubprocessError, ValueError):
            out = []
    if len(_cache) > 500:
        _cache.clear()
    _cache[chave] = out
    return out


_PREFERIDAS = ("por", "pt", "pob", "pb", "eng", "en")


def escolhe(lista):
    """Portugues primeiro, depois ingles, depois a marcada como padrao, depois a 1a."""
    for pref in _PREFERIDAS:
        for f in lista:
            if f["lang"].startswith(pref) and "forced" not in f["title"].lower():
                return f
    return next((f for f in lista if f["default"]), lista[0] if lista else None)


def vtt(real, n):
    """WebVTT (bytes) da faixa n, com cache em disco; None se falhar."""
    try:
        st = real.stat()
    except OSError:
        return None
    chave = hashlib.sha256(
        f"emb|{real}|{st.st_mtime_ns}|{st.st_size}|{n}".encode()).hexdigest()[:32]
    arq = SUBS_CACHE_DIR / (chave + ".vtt")
    try:
        if arq.exists():
            return arq.read_bytes()
    except OSError:
        pass
    ffmpeg = prepare._ffmpeg_bin()
    if not ffmpeg:
        return None
    try:
        r = subprocess.run(
            [ffmpeg, "-v", "error"] + prepare._SO_ARQUIVO +
            ["-i", str(real), "-map", f"0:s:{n}", "-f", "webvtt", "-"],
            capture_output=True, timeout=180)
    except (OSError, subprocess.SubprocessError):
        return None
    if r.returncode != 0 or not r.stdout.startswith(b"WEBVTT"):
        return None
    try:
        arq.write_bytes(r.stdout)
    except OSError:
        pass
    return r.stdout
