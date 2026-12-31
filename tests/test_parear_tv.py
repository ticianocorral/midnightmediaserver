"""App da TV entra sem senha: pede um código, um administrador libera em /tv."""
from conftest import Cliente
from mediaserver import parear


def _pedir(servidor, nome="Sala"):
    tv = Cliente(*servidor)
    r = tv.post("/api/tv/parear", {"nome": nome})
    assert r.status == 200, r.raw
    return tv, r.json





def _form(cliente, corpo):
    import http.client, urllib.parse
    host = urllib.parse.urlparse(cliente.base).netloc
    conn = http.client.HTTPConnection(host, timeout=15)
    h = {"Origin": cliente.base, "Host": host, "Content-Type": "application/x-www-form-urlencoded",
         "Cookie": "; ".join("%s=%s" % kv for kv in cliente.cookies.items())}
    conn.request("POST", "/api/tv/aprovar", body=corpo.encode(), headers=h)
    r = conn.getresponse()
    corpo_resp = r.read().decode()
    conn.close()
    return r.status, corpo_resp


def test_tv_liberada_pelo_admin_recebe_a_sessao_da_conta_sem_perfil(admin, servidor):
    tv, pedido = _pedir(servidor)
    assert tv.post("/api/tv/parear/estado", {"id": pedido["id"]}).json["estado"] == "pendente"
    assert tv.get("/api/profiles").status == 401
    assert "Sala" in admin.get("/tv?c=" + pedido["codigo"].lower(), headers={"Accept": "text/html"}).raw.decode()
    status, html = _form(admin, "codigo=" + pedido["codigo"])
    assert status == 200 and "TV liberada" in html
    assert tv.post("/api/tv/parear/estado", {"id": pedido["id"]}).json["estado"] == "aprovado"
    assert tv.get("/api/profiles").status == 200                 # conta: escolhe o perfil
    assert tv.get("/api/all-movies").json["error"] == "profile_required"
    # a resposta "aprovado" sai uma vez so: o id nao vira chave reutilizavel
    outra = Cliente(*servidor)
    assert outra.post("/api/tv/parear/estado", {"id": pedido["id"]}).json["estado"] == "expirado"
    assert not outra.cookies


def test_so_administrador_libera(usuario, servidor):
    tv, pedido = _pedir(servidor, "Quarto")
    status, _ = _form(usuario, "codigo=" + pedido["codigo"])
    assert status == 403
    anonimo = Cliente(*servidor)
    assert _form(anonimo, "codigo=" + pedido["codigo"])[0] in (401, 403)
    assert tv.post("/api/tv/parear/estado", {"id": pedido["id"]}).json["estado"] == "pendente"


def test_codigo_errado_nao_libera_nada(admin, servidor):
    tv, pedido = _pedir(servidor)
    status, html = _form(admin, "codigo=AAAAAA")
    assert status == 200 and "não vale mais" in html
    assert tv.post("/api/tv/parear/estado", {"id": pedido["id"]}).json["estado"] == "pendente"


def test_pedido_sem_origin_e_recusado(servidor):
    assert Cliente(*servidor).post("/api/tv/parear", {"nome": "x"}, origin=False).status == 403


def test_pedidos_tem_teto_e_expiram(monkeypatch):
    monkeypatch.setattr(parear, "_pedidos", {})
    ped = [parear.pedir("tv") for _ in range(parear.MAX_PENDENTES)]
    assert all(ped) and parear.pedir("tv") is None
    assert len({p["codigo"] for p in ped}) == len(ped)
    agora = parear.time.time()
    monkeypatch.setattr(parear.time, "time", lambda: agora + parear.VALIDADE + 1)
    assert parear.estado(ped[0]["id"]) == "expirado" and parear.pedir("tv")


def test_nome_da_tv_e_escapado_na_pagina(admin, servidor):
    _, pedido = _pedir(servidor, "<script>x</script>")
    html = admin.get("/tv?c=" + pedido["codigo"], headers={"Accept": "text/html"}).raw.decode()
    assert "<script>x" not in html and "&lt;script&gt;" in html


def test_login_e_perfil_pelo_qr_voltam_para_a_pagina_da_tv(servidor):
    # Celular sem sessao abre o QR: ve o login, e depois dele volta a /tv com o codigo.
    anonimo = Cliente(*servidor)
    html = anonimo.get("/tv?c=ABCDEF", headers={"Accept": "text/html"}).raw.decode()
    assert "pathname === '/tv'" in html
    from mediaserver.templates import _profiles_page
    assert "pathname === '/tv'" in _profiles_page()
