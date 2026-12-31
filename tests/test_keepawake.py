"""keepawake: a suspensao so volta depois da carencia sem video tocando."""

import itertools
import sys
import time

import pytest

from mediaserver import keepawake as k


@pytest.fixture
def ka(monkeypatch):
    ids = itertools.count(1)
    soltas = []
    monkeypatch.setattr(k, "_create_assertion", lambda: next(ids))
    monkeypatch.setattr(k, "_release_assertion", soltas.append)
    monkeypatch.setattr(k, "CARENCIA_S", 0.3)
    monkeypatch.setattr(k, "_refcount", 0)
    monkeypatch.setattr(k, "_assertion_id", 0)
    monkeypatch.setattr(k, "_expira", 0.0)
    yield soltas
    if k._timer is not None:
        k._timer.cancel()
    k._timer = None


def test_imagem_nao_segura(ka):
    with k.while_streaming(ativo=False):
        assert k._assertion_id == 0


def test_pausa_entre_pedacos_nao_solta(ka):
    # Player pedindo Range em pedacos, com pausa entre eles.
    with k.while_streaming():
        assert k._assertion_id == 1
    time.sleep(0.15)
    assert k._assertion_id == 1 and not ka
    with k.while_streaming():
        pass
    time.sleep(0.2)
    assert k._assertion_id == 1 and not ka
    time.sleep(0.3)
    assert k._assertion_id == 0 and ka == [1]


def test_stream_longo_nao_solta_durante(ka):
    with k.while_streaming():
        time.sleep(0.45)
        assert k._assertion_id == 1 and not ka


def test_touch_segura_e_depois_solta(ka):
    k.touch()
    assert k._assertion_id == 1
    time.sleep(0.15)
    k.touch()
    time.sleep(0.2)
    assert k._assertion_id == 1
    time.sleep(0.3)
    assert k._assertion_id == 0 and ka == [1]


# ── /api/assistindo: o player avisa "filme aberto" (tocando ou pausado) ──

def _rota(cliente, monkeypatch, caminho):
    chamadas = []
    monkeypatch.setattr(k, "touch", lambda: chamadas.append(1))
    return cliente.get(caminho), chamadas


def test_assistindo_com_sessao_segura_a_suspensao(admin, monkeypatch):
    r, chamadas = _rota(admin, monkeypatch, "/api/assistindo")
    assert r.status == 200 and chamadas == [1]


def test_assistindo_com_token_do_filme_segura(servidor, monkeypatch):
    # O app da TV nao tem cookie: usa o mesmo token assinado do filme.
    import urllib.parse
    from conftest import Cliente
    from mediaserver import auth
    filme = "/Local/hd/Filme/filme.mkv"
    t = auth._issue_media_token(filme)
    q = urllib.parse.urlencode({"path": filme, "t": t})
    r, chamadas = _rota(Cliente(*servidor), monkeypatch, "/api/assistindo?" + q)
    assert r.status == 200 and chamadas == [1]


def test_assistindo_sem_sessao_nem_token_e_recusado(servidor, monkeypatch):
    from conftest import Cliente
    r, chamadas = _rota(Cliente(*servidor), monkeypatch,
                        "/api/assistindo?path=%2Fx.mkv&t=1.falso")
    assert r.status == 401 and chamadas == []


@pytest.mark.skipif(sys.platform != "darwin", reason="so no macOS")
def test_assertion_de_verdade_aparece_ligada_no_macos():
    # Nivel 0 cria a assertion desligada: o pmset nem a lista e o Mac dorme.
    import os
    import subprocess
    aid = k._create_assertion()
    try:
        assert aid
        out = subprocess.run(["pmset", "-g", "assertions"],
                             capture_output=True, text=True).stdout
        assert any("pid %d(" % os.getpid() in l and "PreventUserIdleSystemSleep" in l
                   for l in out.splitlines()), out
    finally:
        k._release_assertion(aid)
