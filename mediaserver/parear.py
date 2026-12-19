"""Parear uma TV: o app nativo entra no servidor sem ninguém digitar senha no controle.

A TV pede um código (POST /api/tv/parear) e mostra na tela, com um QR para
/tv?c=CODIGO. Um administrador, já logado no celular ou no computador, abre a
página e libera aquela TV. Enquanto isso a TV pergunta (POST
/api/tv/parear/estado) usando o id secreto que só ela recebeu; liberada, ganha
a sessão da conta, sem perfil: o perfil se escolhe no controle, com o PIN se houver.

Quem está na rede consegue pedir um código, mas não consegue liberar: liberar
exige um perfil administrador. Os pedidos vivem só na memória, valem 10
minutos e há um teto, para ninguém encher o servidor de pedidos.
"""

import secrets
import threading
import time

VALIDADE = 10 * 60
MAX_PENDENTES = 8
# Sem letras e números que se confundem na tela da TV (0/O, 1/I/L, 2/Z, 5/S, 8/B).
ALFABETO = "ACDEFHJKMNPRTUVWXY3479"
TAMANHO = 6

_lock = threading.Lock()
_pedidos = {}           # id secreto -> {"codigo", "nome", "criado", "aprovado"}


def _limpar(agora):
    for pid in [p for p, v in _pedidos.items() if agora - v["criado"] > VALIDADE]:
        del _pedidos[pid]


def normalizar(codigo):
    return "".join(c for c in str(codigo or "").upper() if c in ALFABETO)[:TAMANHO]


def pedir(nome):
    """Novo pedido de pareamento. {"id", "codigo", "validade"} ou None se há pedidos demais."""
    nome = " ".join(str(nome or "").split())[:40] or "TV"
    agora = time.time()
    with _lock:
        _limpar(agora)
        if len(_pedidos) >= MAX_PENDENTES:
            return None
        em_uso = {v["codigo"] for v in _pedidos.values()}
        codigo = "".join(secrets.choice(ALFABETO) for _ in range(TAMANHO))
        while codigo in em_uso:
            codigo = "".join(secrets.choice(ALFABETO) for _ in range(TAMANHO))
        pid = secrets.token_urlsafe(24)
        _pedidos[pid] = {"codigo": codigo, "nome": nome, "criado": agora, "aprovado": False}
    return {"id": pid, "codigo": codigo, "validade": VALIDADE}


def nome_do_pedido(codigo):
    """Nome da TV que pediu este código, ou None se não há pedido válido com ele."""
    codigo = normalizar(codigo)
    with _lock:
        _limpar(time.time())
        for v in _pedidos.values():
            if v["codigo"] == codigo and not v["aprovado"]:
                return v["nome"]
    return None


def aprovar(codigo):
    """Libera a TV deste código. Devolve o nome dela, ou None se o código não vale."""
    codigo = normalizar(codigo)
    with _lock:
        _limpar(time.time())
        for v in _pedidos.values():
            if v["codigo"] == codigo and not v["aprovado"]:
                v["aprovado"] = True
                return v["nome"]
    return None


def estado(pid):
    """"pendente", "aprovado" ou "expirado". Aprovado só é respondido uma vez."""
    with _lock:
        _limpar(time.time())
        v = _pedidos.get(str(pid or ""))
        if v is None:
            return "expirado"
        if v["aprovado"]:
            del _pedidos[pid]
            return "aprovado"
        return "pendente"
