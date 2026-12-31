"""Servidor real (handler do app) numa porta livre: permissoes, cabecalhos e rotas."""
import gzip
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
from unittest import mock

import pytest

from mediaserver import handler

ROTAS_SO_ADMIN = [
    "/api/rclone/serve/restart", "/api/rclone/webgui/start", "/api/rclone/webgui/stop",
    "/api/clear-cache", "/api/sources/add", "/api/backup", "/api/infantil/marcar",
]


def test_pagina_de_login_tem_cabecalhos_anti_iframe(servidor):
    from conftest import Cliente
    c = Cliente(*servidor)
    r = c.get("/login")
    assert r.headers["X-Frame-Options"] == "DENY"
    assert "frame-ancestors 'none'" in r.headers["Content-Security-Policy"]


def test_host_publico_e_recusado(servidor):
    from conftest import Cliente
    r = Cliente(*servidor).get("/login", headers={"Host": "evil.com"})
    assert r.status == 403


@pytest.mark.parametrize("rota", ROTAS_SO_ADMIN)
def test_perfil_comum_nao_acessa_rotas_de_admin(usuario, rota):
    assert usuario.post(rota).status == 403


@pytest.mark.parametrize("rota", ["/api/rclone/serve/restart", "/api/clear-cache"])
def test_admin_acessa(admin, rota):
    with mock.patch.object(handler, "restart_rclone_serve", return_value={"status": "ok"}):
        assert admin.post(rota).status == 200


def test_post_com_origin_de_outra_porta_e_recusado(admin, servidor):
    base, porta = servidor
    r = admin.post("/api/refresh", origin=False,
                   headers={"Origin": "http://127.0.0.1:%d" % (porta + 1)})
    assert r.status == 403


def test_post_com_origin_do_proprio_servidor_passa(admin):
    assert admin.post("/api/refresh").status == 200


def test_sem_nuvem_legenda_arbitraria_nao_chama_rclone(admin):
    # regressao do vazamento: /local:/<path> virava `rclone cat :local:/<path>`
    with mock.patch.object(handler.subprocess, "run") as run, \
            mock.patch.object(handler.subprocess, "Popen") as popen:
        for rota in ("subtitle", "stream"):
            for p in ("/local:/etc/hosts", "/local:/tmp/x.srt", "/local:/tmp/x.srt/../y.srt"):
                r = admin.get("/api/%s?path=%s" % (rota, p.replace("/", "%2F").replace(":", "%3A")))
                assert r.status in (404, 403), (rota, p, r.status)
    assert not run.called and not popen.called


def test_legenda_so_aceita_extensao_de_legenda(admin):
    with mock.patch.object(handler.subprocess, "run") as run:
        r = admin.get("/api/subtitle?path=%2FMedia%20Server%2Fx.mkv")
    assert r.status == 404 and not run.called


def test_estatico_versionado_tem_cache_longo_e_gzip(admin):
    r = admin.get("/static/app/01-base.js?v=123", headers={"Accept-Encoding": "gzip"})
    assert r.headers["Content-Encoding"] == "gzip"
    assert "immutable" in r.headers["Cache-Control"]
    assert gzip.decompress(r.raw).startswith(b"/") or len(gzip.decompress(r.raw)) > 1000
    sem = admin.get("/static/app/01-base.js", headers={"Accept-Encoding": "gzip"})
    assert sem.headers["Cache-Control"] == "max-age=3600"


def test_json_grande_vai_comprimido_e_pequeno_nao(admin):
    grande = [{"name": "Filme %d" % i, "path": "/p/%d" % i} for i in range(2000)]
    h = handler.MediaServerHandler.__new__(handler.MediaServerHandler)
    h.headers = {"Accept-Encoding": "gzip"}
    enviado = {}

    class W:
        def write(self, b): enviado["corpo"] = b
    h.wfile, h._head_only, h._pending_cookies = W(), False, ()
    h.send_response = lambda *a, **k: None
    h.send_header = lambda k, v: enviado.setdefault("h", {}).__setitem__(k, v)
    h.end_headers = lambda: None
    h._send_json(grande)
    assert enviado["h"]["Content-Encoding"] == "gzip"
    assert json.loads(gzip.decompress(enviado["corpo"])) == grande


def test_token_de_midia_nao_vai_para_o_log(admin, capsys):
    admin.get("/api/subtitle?path=%2Fx.srt&t=SEGREDO123")
    assert "SEGREDO123" not in capsys.readouterr().err


def test_perfil_infantil_nao_burla_com_dot_dot(infantil):
    h = handler.MediaServerHandler.__new__(handler.MediaServerHandler)
    with mock.patch.object(handler, "cached_algum_infantil",
                           side_effect=lambda alvos: "/Local/hd/Marcado" in alvos):
        assert h._permitido_infantil("/Local/hd/Marcado/x.mkv") is True
        assert h._permitido_infantil("/Local/hd/Marcado/../Adulto/x.mkv") is False
        assert h._permitido_infantil("/Local/hd/Marcado\\..\\Adulto/x.mkv") is False


def test_app_config_js_exige_sessao_e_traz_a_configuracao(servidor, admin):
    from conftest import Cliente
    assert Cliente(*servidor).get("/app-config.js").status == 401
    r = admin.get("/app-config.js")
    assert r.status == 200 and r.headers["Content-Type"].startswith("application/javascript")
    corpo = r.raw.decode()
    assert "window.__HTTP_BASE__=" in corpo and "window.__LOGICAL_ROOT__=" in corpo and "window.__NET__=" in corpo


def test_pagina_principal_nao_tem_script_inline(admin):
    html = admin.get("/").raw.decode()
    assert '<script src="/app-config.js"></script>' in html
    assert "<script>" not in html


def test_csp_de_relatorio_esta_presente(servidor):
    from conftest import Cliente
    r = Cliente(*servidor).get("/login")
    assert "script-src 'self'" in r.headers["Content-Security-Policy-Report-Only"]


def test_tv_boot_e_carimbado_e_repassa_o_carimbo_aos_arquivos_da_tv(admin):
    """O loader do modo TV virou arquivo: sem repassar o ?v=, um tv.js novo ficaria 1 h
    atras do cache do navegador."""
    import re
    html = admin.get("/").raw.decode()
    m = re.search(r'<script src="/static/tv-boot\.js\?v=(\d+)"></script>', html)
    assert m, "tv-boot.js sem carimbo de versao"
    boot = admin.get("/static/tv-boot.js?v=%s" % m.group(1)).raw.decode()
    assert "_tvUrl(" in boot and "document.currentScript" in boot


def test_embedded_subs_responde_json_mesmo_sem_faixas(admin):
    # regressao: a rota ficou no do_HEAD e o GET devolvia 404
    r = admin.get("/api/embedded-subs?path=%2FLocal%2Fnao-existe%2Ffilme.mkv")
    assert r.status == 200
    assert json.loads(r.raw) == {"tracks": [], "path": None}


@pytest.mark.parametrize("do_rclone, esperado", [(401, 502), (403, 502), (404, 502), (416, 416), (200, 200)])
def test_erro_do_rclone_nao_vira_video_com_200(admin, do_rclone, esperado):
    class Rclone(BaseHTTPRequestHandler):
        def do_GET(self):
            self.send_response(do_rclone)
            self.send_header("Content-Length", "5")
            self.end_headers()
            self.wfile.write(b"corpo")

        def log_message(self, *a):
            pass

    falso = HTTPServer(("localhost", 0), Rclone)
    threading.Thread(target=falso.serve_forever, daemon=True).start()
    try:
        with mock.patch.object(handler, "RCLONE_SERVE_PORT", falso.server_port), \
                mock.patch.object(handler, "_rc_remote", return_value="nuvem:filme.mp4"):
            r = admin.get("/api/stream?path=%2Ffilme.mp4")
    finally:
        falso.shutdown()
        falso.server_close()
    assert r.status == esperado
    assert (r.raw == b"corpo") == (esperado == 200)
