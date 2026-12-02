"""Scan, backup/restauracao e cache de video.

Metodos _get_<caminho> chamados pela tabela de rotas do MediaServerHandler (handler.py).
"""

import json
import urllib.parse
import urllib.request
import urllib.error
import threading
import time
import sqlite3
from ..log import aviso
from .. import rclone_auth
from pathlib import Path
from ..config import (
    RCLONE_SERVE_PORT,
    DB_PATH,
    CACHED_FILES_PATH,
)
from ..paths import (
    remote_configurado,
    serve_path as _serve_path,
)
from ..db import (
    invalidar_uso_cache,
    get_db,
    get_cache_time,
    is_cache_stale,
    get_cache_usage,
)
from ..rclone import (
    _vfs_segment_match,
    _mark_file_cached,
    _is_file_cached,
    _cached_files,
    _cached_files_lock,
)
from .. import scanner as _scanner
from .. import sources as _sources
from .. import cachefila as _fila
from ..queries import (
    cached_all_movies,
    cached_movie_count,
    cached_series_count,
    cached_series_list,
    cached_serie,
)
from .estado import _download_progress, _download_progress_lock


class CacheRotas:
    """Scan, backup/restauracao e cache de video."""

    # API: Refresh cache (escaneia todas as fontes, ou so uma)
    def _bloqueia_infantil(self):
        """Perfil infantil nao dispara trabalho pesado (scan, download, limpeza de cache):
        gasta CPU, banda e disco do servidor e nao faz parte do que ele precisa."""
        if self._so_infantil():
            self._send_json({"status": "error", "error": "Indisponível neste perfil"}, 403)
            return True
        return False

    def _get_api_refresh(self, path, params):
        """GET /api/refresh"""
        if self._bloqueia_infantil():
            return
        source_id = params.get("source", [""])[0].strip() or None
        self._send_json({"status": _scanner.start_background_scan(source_id)})
        return

    # API: Scan progress
    def _get_api_scan_progress(self, path, params):
        """GET /api/scan-progress"""
        prog = _scanner.get_progress()
        if self._so_infantil():
            # os campos *_current trazem o nome do filme/fonte sendo escaneado: nao pode
            # mostrar ao perfil infantil titulos que ele nao tem permissao de ver
            prog = {k: ("" if k.endswith("_current") else v) for k, v in prog.items()}
        self._send_json(prog)
        return

    # API: Download backup (.zip)
    def _get_api_backup(self, path, params):
        """GET /api/backup"""
        self._serve_backup()
        return

    # API: Backup local (salva em ~/Downloads/ + serve)
    def _get_api_backup_local(self, path, params):
        """GET /api/backup/local"""
        db_path = DB_PATH
        if not db_path.exists():
            self._send_error("Database not found", 404)
            return

        downloads = Path.home() / "Downloads"
        downloads.mkdir(exist_ok=True)
        today = time.strftime("%Y-%m-%d")
        backup_name = f"media-server-backup-{today}.db"
        backup_path = downloads / backup_name

        try:
            import shutil as _shutil
            _shutil.copy2(db_path, backup_path)
            saved_path = str(backup_path)
        except Exception:
            saved_path = str(db_path)

        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Disposition", f'attachment; filename="{backup_name}"')
        self.send_header("Content-Length", str(db_path.stat().st_size))
        self._send_media_cors()
        self.send_header("X-Backup-Path", saved_path)
        self.end_headers()
        with open(db_path, "rb") as f:
            self.wfile.write(f.read())
        return

    # API: Backup para a nuvem
    def _get_api_backup_b2(self, path, params):
        """GET /api/backup/b2"""
        if not remote_configurado():
            self._send_error(
                "Nuvem nao configurada — conecte em Ajustes > Nuvem.", 400)
            return
        result = self._backup_to_cloud()
        if result["ok"]:
            self._send_json({"status": "ok", "path": result["path"]})
        else:
            self._send_json({"status": "error", "error": result["error"]}, 500)
        return

    # API: Restore do backup da nuvem
    def _get_api_restore_b2(self, path, params):
        """GET /api/restore/b2"""
        if not remote_configurado():
            self._send_error(
                "Nuvem nao configurada — conecte em Ajustes > Nuvem.", 400)
            return
        self._handle_restore_from_cloud()
        return

    # API: Cache manager — returns all movies with cached status
    def _get_api_cache_manager(self, path, params):
        """GET /api/cache-manager"""
        try:
            movies = cached_all_movies(so_infantil=self._so_infantil(),
                                       categoria=None)
            # Um unico SELECT para o primeiro video de cada pasta. Antes eram
            # 1 a 2 conexoes SQLite (com 3 PRAGMAs) por filme a cada abertura
            # do app: 5.000 filmes = ate 10 mil conexoes.
            conn_ck = get_db()
            try:
                primeiro = {r["folder_path"]: (r["name"], r["size"] or 0) for r in conn_ck.execute(
                    "SELECT folder_path, name, size FROM files WHERE file_type='video' "
                    "AND rowid IN (SELECT MIN(rowid) FROM files "
                    "WHERE file_type='video' GROUP BY folder_path)")}
            finally:
                conn_ck.close()
            result = []
            for m in movies:
                folder_path = m["path"]
                nome, tamanho = primeiro.get(folder_path) or primeiro.get(folder_path.strip("/")) or (None, 0)
                video = (folder_path.strip("/") + "/" + nome) if nome else None
                cached = bool(nome) and _is_file_cached(video)
                result.append({
                    "path": folder_path,
                    "name": m["name"],
                    "title": m["title"],
                    "poster": m["poster"],
                    "cached": cached,
                    "size": tamanho,
                    "video": video,
                })
            self._send_json(result)
        except Exception as e:
            self._send_exception(e)
        return

    # API: Baixa UM filme para o cache (entra na fila de downloads)
    def _get_api_cache_download(self, path, params):
        """GET /api/cache-download"""
        if self._bloqueia_infantil():
            return
        folder_path = params.get("path", [""])[0]
        if not folder_path:
            self._send_json({"status": "error", "error": "Missing path"}, 400)
            return
        if _sources.is_local(folder_path):
            self._send_json({"status": "ok", "local": True,
                             "message": "Filme em fonte local — ja disponivel offline."})
            return
        try:
            video = self._video_do_filme(folder_path)
            if not video:
                self._send_json({"status": "error", "error": "No video found"}, 404)
                return
            video_path, size = video
            if _is_file_cached(video_path):
                self._send_json({"status": "already_cached", "path": video_path})
                return
            _fila.adicionar([(video_path, size, folder_path.rstrip("/").rsplit("/", 1)[-1], "")])
            self._send_json({"status": "started", "path": video_path,
                             "name": video_path.rsplit("/", 1)[-1], "size": size})
        except Exception as e:
            self._send_exception(e)
        return

    @staticmethod
    def _video_do_filme(folder_path):
        """(path do video, tamanho) do primeiro video da pasta do filme, ou None."""
        conn = get_db()
        try:
            for pasta in (folder_path, folder_path.strip("/")):
                row = conn.execute(
                    "SELECT name, size FROM files WHERE folder_path=? AND file_type='video' "
                    "ORDER BY rowid LIMIT 1", (pasta,)).fetchone()
                if row:
                    return folder_path.strip("/") + "/" + row["name"], int(row["size"] or 0)
        finally:
            conn.close()
        return None

    @staticmethod
    def _episodios_para_cache(serie_path, temporada=None, so_infantil=False):
        """[(path, size, titulo, grupo)] dos episodios da serie (ou de uma
        temporada, pelo nome dela). Serie em fonte local nao entra: ja esta no disco."""
        if _sources.is_local(serie_path):
            return []
        serie = cached_serie(serie_path, so_infantil=so_infantil)
        if not serie:
            return []
        saida = []
        for t in serie["temporadas"]:
            if temporada is not None and t["nome"] != temporada:
                continue
            for ep in t["episodios"]:
                saida.append((ep["path"], ep["size"], ep["title"], serie["name"] + " · " + t["nome"]))
        return saida

    # API: Entra na fila: filmes (path), episodios (file), serie ou temporada (serie[, temporada])
    def _get_api_cache_fila_add(self, path, params):
        """GET /api/cache-fila-add"""
        if self._bloqueia_infantil():
            return
        try:
            arquivos = []
            for pasta in params.get("path", []):
                if pasta and not _sources.is_local(pasta):
                    v = self._video_do_filme(pasta)
                    if v:
                        arquivos.append((v[0], v[1], pasta.rstrip("/").rsplit("/", 1)[-1], ""))
            serie = params.get("serie", [""])[0]
            if serie:
                temp = params.get("temporada", [None])[0]
                arquivos += self._episodios_para_cache(serie, temp or None)
            for arq in params.get("file", []):
                if not arq or _sources.is_local(arq):
                    continue
                pasta, _, nome = arq.rpartition("/")
                conn = get_db()
                try:
                    row = conn.execute("SELECT size FROM files WHERE folder_path=? AND name=? "
                                       "AND file_type='video'", (pasta, nome)).fetchone()
                finally:
                    conn.close()
                if row:
                    arquivos.append((arq, row["size"], nome, ""))
            novos, bytes_ = _fila.adicionar(arquivos)
            self._send_json({"status": "ok", "added": novos, "bytes": bytes_})
        except Exception as e:
            self._send_exception(e)
        return

    def _get_api_cache_fila(self, path, params):
        """GET /api/cache-fila"""
        self._send_json(_fila.estado())
        return

    def _get_api_cache_fila_cancelar(self, path, params):
        """GET /api/cache-fila-cancelar"""
        if self._bloqueia_infantil():
            return
        self._send_json({"status": "ok", "cancelled": _fila.cancelar(params.get("path", [""])[0] or None)})
        return

    # API: Series na nuvem com o que ja esta offline
    def _get_api_cache_series(self, path, params):
        """GET /api/cache-series"""
        try:
            saida = []
            conn = get_db()
            try:
                for s in cached_series_list(so_infantil=self._so_infantil()):
                    if _sources.is_local(s["path"]):
                        continue
                    videos = conn.execute(
                        "SELECT folder_path, name, size FROM files WHERE file_type='video' AND "
                        "(folder_path=? OR substr(folder_path, 1, length(?) + 1) = ? || '/')",
                        (s["path"], s["path"], s["path"])).fetchall()
                    off = [v for v in videos if _is_file_cached(v["folder_path"] + "/" + v["name"])]
                    saida.append({
                        "path": s["path"], "title": s["title"], "poster": s["poster"],
                        "episodios": len(videos), "offline": len(off),
                        "size": sum(v["size"] or 0 for v in videos),
                        "size_offline": sum(v["size"] or 0 for v in off),
                    })
            finally:
                conn.close()
            self._send_json(saida)
        except Exception as e:
            self._send_exception(e)
        return

    # API: Temporadas e episodios de UMA serie, com o estado de cada um
    def _get_api_cache_serie(self, path, params):
        """GET /api/cache-serie"""
        serie = cached_serie(params.get("path", [""])[0], so_infantil=self._so_infantil())
        if not serie:
            self._send_json({"temporadas": []})
            return
        self._send_json({"temporadas": [
            {"nome": t["nome"], "episodios": [
                {"path": e["path"], "title": e["title"], "size": e["size"],
                 "cached": _is_file_cached(e["path"])} for e in t["episodios"]]}
            for t in serie["temporadas"]]})
        return

    # API: Tira do cache episodios (file), uma temporada ou a serie inteira
    def _get_api_uncache_arquivos(self, path, params):
        """GET /api/uncache-arquivos"""
        if self._bloqueia_infantil():
            return
        arquivos = [a for a in params.get("file", []) if a and not _sources.is_local(a)]
        serie = params.get("serie", [""])[0]
        if serie:
            temp = params.get("temporada", [None])[0]
            arquivos += [e[0] for e in self._episodios_para_cache(serie, temp or None)]
        for pasta in params.get("path", []):
            v = self._video_do_filme(pasta) if pasta and not _sources.is_local(pasta) else None
            if v:
                arquivos.append(v[0])
        self._send_json({"status": "ok", "removed": _fila.apagar(arquivos)})
        return

    # API: Download progress for a video being cached
    def _get_api_cache_download_progress(self, path, params):
        """GET /api/cache-download-progress"""
        file_path = params.get("path", [""])[0]
        if not file_path:
            self._send_json({"percent": 0, "status": "unknown"})
            return
        with _download_progress_lock:
            prog = dict(_download_progress.get(file_path, {"percent": 0, "status": "unknown"}))
        self._send_json(prog)
        return

    # API: Check if file is fully cached in rclone VFS
    def _get_api_check_cached(self, path, params):
        """GET /api/check-cached"""
        file_path = params.get("path", [""])[0]
        if not file_path:
            self._send_json({"cached": False})
            return
        # Arquivo em fonte local ja esta no disco: offline por definicao,
        # e o cache VFS do rclone nao tem nada a ver com ele.
        if _sources.is_local(file_path):
            self._send_json({"cached": True, "local": True})
            return
        self._send_json({"cached": _is_file_cached(file_path)})
        return

    # API: Clear all caches (VFS, DB cache markers)
    def _get_api_clear_cache(self, path, params):
        """GET /api/clear-cache"""
        try:
            import shutil as sh
            invalidar_uso_cache()
            # Clear VFS cache (downloaded videos)
            vfs_cache = Path.home() / ".cache" / "rclone" / "vfs"
            if vfs_cache.exists():
                for entry in vfs_cache.iterdir():
                    if entry.is_dir():
                        sh.rmtree(entry)
            # Clear cached files list
            with _cached_files_lock:
                _cached_files.clear()
                if CACHED_FILES_PATH.exists():
                    CACHED_FILES_PATH.unlink()
            # Clear DB cache timestamps
            conn = get_db()
            conn.execute("DELETE FROM cache_meta")
            conn.commit()
            conn.close()
            self._send_json({"status": "ok"})
        except Exception as e:
            self._send_exception(e)
        return

    # API: Remove single movie from VFS cache
    def _get_api_uncache(self, path, params):
        """GET /api/uncache"""
        if self._bloqueia_infantil():
            return
        folder_path = params.get("path", [""])[0]
        if not folder_path:
            self._send_json({"status": "error", "error": "Missing path"}, 400)
            return
        # Um caminho vazio ou minusculo casaria com todo o cache VFS.
        if len(folder_path.strip("/")) < 2 or folder_path.strip("/") in (".", ".."):
            self._send_json({"status": "error", "error": "Caminho invalido"}, 400)
            return
        # Fonte local nao passa pelo cache VFS: apagar aqui seria apagar o
        # filme do HD do usuario.
        if _sources.is_local(folder_path):
            self._send_json(
                {"status": "error",
                 "error": "Esse filme esta numa fonte local — nao ha cache a remover."},
                400)
            return
        try:
            # Get the video file name from the database directly
            video_name = ""
            try:
                conn = get_db()
                folder = folder_path.strip("/")
                cur = conn.execute(
                    "SELECT name FROM files WHERE folder_path = ? AND extension IN ('.mp4','.mkv','.avi','.mov','.webm') LIMIT 1",
                    (folder,)
                )
                row = cur.fetchone()
                if row:
                    video_name = row[0]
                conn.close()
            except (sqlite3.Error, OSError) as e:
                aviso("uncache: nome do video nao veio do banco", e)
            
            # Remove from cached_files list
            with _cached_files_lock:
                to_remove = {p for p in _cached_files if folder_path.strip("/") in p}
                # No do_GET original um `global _cached_files` (de outra rota) valia para a funcao
                # inteira; como metodo isolado, `-=` viraria variavel local. Altera o proprio conjunto.
                _cached_files.difference_update(to_remove)
                CACHED_FILES_PATH.write_text(json.dumps(list(_cached_files)))

            # Remove VFS cache files from rclone cache directory
            vfs_cache = Path.home() / ".cache" / "rclone" / "vfs"
            if vfs_cache.exists():
                removed = 0
                # rclone VFS cache stores files under <remote>{hash}/<full remote path>
                # Search recursively for any file/dir containing the folder path
                folder_stripped = folder_path.strip("/")
                for entry in vfs_cache.rglob("*"):
                    if entry.is_file():
                        if _vfs_segment_match(str(entry), folder_stripped):
                            entry.unlink()
                            removed += 1
                    elif entry.is_dir() and _vfs_segment_match(str(entry), folder_stripped):
                        import shutil
                        shutil.rmtree(entry, ignore_errors=True)
                        removed += 1
                # Also try matching just the folder name (last path component)
                folder_last = folder_stripped.split("/")[-1]
                for entry in vfs_cache.rglob("*"):
                    if entry.is_file() and _vfs_segment_match(str(entry), folder_last):
                        # Check if it's a parent match (not already deleted)
                        if entry.exists():
                            entry.unlink()
                            removed += 1
                if removed > 0:
                    print(f"[Midnight Media Server] Removed {removed} VFS cache entries for {folder_path}", flush=True)
                else:
                    # Fallback: clear entire VFS cache for this folder path using simple hash search
                    for entry in vfs_cache.iterdir():
                        if entry.is_dir():
                            for cached_file in entry.rglob("*"):
                                if cached_file.is_file():
                                    cached_str = str(cached_file)
                                    _flat = folder_path.strip("/").replace("/", "_")
                                    if len(_flat) >= 2 and _flat in cached_str:
                                        cached_file.unlink()
                                        removed += 1
                    if removed > 0:
                        print(f"[Midnight Media Server] Removed {removed} VFS cache entries (deep) for {folder_path}", flush=True)

            self._send_json({"status": "ok"})
        except Exception as e:
            self._send_exception(e)
        return

    # API: Cache status
    def _get_api_cache_status(self, path, params):
        """GET /api/cache-status"""
        cache_time = get_cache_time()
        stale = is_cache_stale()
        usage = get_cache_usage()
        so_infantil = self._so_infantil()
        conn = get_db()
        genres = 0  # gênero por pasta deixou de existir
        files = conn.execute("SELECT COUNT(*) as c FROM files").fetchone()["c"]
        conn.close()
        self._send_json({
            "cached": cache_time is not None,
            "last_updated": cache_time,
            "stale": stale,
            "genres": genres,
            # Contagens com a mesma definição das páginas A-Z e Séries —
            # a home espelha exatamente o que o usuário vê ao clicar.
            "movies": cached_movie_count(so_infantil),
            "shows": cached_movie_count(so_infantil, "shows"),
            "series": cached_series_count(so_infantil),
            "files": files,
            "usage": usage,
        })
        return
