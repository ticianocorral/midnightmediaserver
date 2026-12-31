"""Impede que o sistema suspenda enquanto ha video sendo transmitido.

No macOS usa uma assertion de energia do IOPowerManagement (via ctypes, sem
dependencias): enquanto o contador de referencias estiver acima de zero, o
sistema nao entra em suspensao por inatividade. A tela pode apagar — o que
importa e o servidor continuar servindo o filme. Fora do macOS (ou se a
assertion falhar) tudo vira no-op: o streaming nunca depende disso.

Carencia: os players nao puxam o filme numa conexao so. Safari, apps de TV
e o Chromecast pedem pedacos (Range) e ficam minutos sem pedir nada enquanto
tocam o que ja esta no buffer. Se a assertion caisse no fim de cada pedaco,
o Mac — ja ocioso para o sistema, porque ninguem mexe nele — dormia no meio
do filme. Por isso ela so e solta CARENCIA_S segundos depois da ultima
atividade de video; sem ninguem assistindo, o Mac volta a poder dormir.

Uso:
    with keepawake.while_streaming():
        ...loop de streaming...
    keepawake.touch()  # "ainda tem video tocando" (ex.: progresso do player)
"""

import ctypes
import sys
import threading
import time

# Quanto tempo segurar a suspensao depois da ultima atividade de video.
CARENCIA_S = 3 * 60

# kCFStringEncodingUTF8
_CF_UTF8 = 0x08000100
# kIOPMAssertionTypePreventUserIdleSystemSleep
_ASSERT_TYPE = b"PreventUserIdleSystemSleep"
# kIOPMAssertionLevelOn. O nivel 0 (Off) cria a assertion DESLIGADA: o macOS
# aceita, registra no log e nao impede nada — o Mac dormia com filme tocando.
_ASSERT_ON = 255

_lock = threading.Lock()
_refcount = 0
_assertion_id = 0
_expira = 0.0      # monotonic: ate quando segurar sem stream ativo
_timer = None


def _frameworks():
    """(iokit, corefoundation) ou None se nao for macOS / nao carregar."""
    if sys.platform != "darwin":
        return None
    try:
        iokit = ctypes.CDLL(
            "/System/Library/Frameworks/IOKit.framework/IOKit"
        )
        cf = ctypes.CDLL(
            "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation"
        )
        cf.CFStringCreateWithCString.restype = ctypes.c_void_p
        cf.CFStringCreateWithCString.argtypes = [
            ctypes.c_void_p, ctypes.c_char_p, ctypes.c_uint32,
        ]
        iokit.IOPMAssertionCreateWithName.restype = ctypes.c_int
        iokit.IOPMAssertionCreateWithName.argtypes = [
            ctypes.c_void_p, ctypes.c_uint32, ctypes.c_void_p,
            ctypes.POINTER(ctypes.c_uint32),
        ]
        iokit.IOPMAssertionRelease.restype = ctypes.c_int
        iokit.IOPMAssertionRelease.argtypes = [ctypes.c_uint32]
        return iokit, cf
    except Exception:
        return None


def _create_assertion():
    """Cria a assertion; devolve o id (0 = nao conseguiu, vira no-op)."""
    frameworks = _frameworks()
    if frameworks is None:
        return 0
    iokit, cf = frameworks
    try:
        cf_type = cf.CFStringCreateWithCString(
            None, _ASSERT_TYPE, _CF_UTF8
        )
        cf_reason = cf.CFStringCreateWithCString(
            None, b"Midnight Media Server esta transmitindo um video", _CF_UTF8
        )
        if not cf_type or not cf_reason:
            return 0
        cid = ctypes.c_uint32(0)
        status = iokit.IOPMAssertionCreateWithName(
            cf_type, _ASSERT_ON, cf_reason, ctypes.byref(cid)
        )
        if status != 0:
            return 0
        return cid.value
    except Exception:
        return 0


def _release_assertion(aid):
    frameworks = _frameworks()
    if frameworks is None or not aid:
        return
    try:
        frameworks[0].IOPMAssertionRelease(aid)
    except Exception:
        pass


def _segura():
    """Garante a assertion de pe (chamar com _lock)."""
    global _assertion_id
    if not _assertion_id:
        _assertion_id = _create_assertion()
        if _assertion_id:
            print(
                "[Midnight Media Server] Video em transmissao — suspensao do sistema pausada.",
                flush=True,
            )


def _agenda(atraso):
    """(Re)agenda a checagem de soltura (chamar com _lock)."""
    global _timer
    if _timer is not None:
        _timer.cancel()
    _timer = threading.Timer(max(0.0, atraso), _checa)
    _timer.daemon = True
    _timer.start()


def _checa():
    global _assertion_id, _timer
    with _lock:
        _timer = None
        if _refcount > 0:
            return  # o fim do stream ativo agenda de novo
        falta = _expira - time.monotonic()
        if falta > 0:
            _agenda(falta)
            return
        if _assertion_id:
            _release_assertion(_assertion_id)
            _assertion_id = 0
            print(
                "[Midnight Media Server] Nenhum video tocando — suspensao do sistema reativada.",
                flush=True,
            )


def touch():
    """Marca atividade de video: segura a suspensao por mais CARENCIA_S."""
    global _expira
    with _lock:
        _segura()
        _expira = max(_expira, time.monotonic() + CARENCIA_S)
        if _refcount == 0:
            _agenda(_expira - time.monotonic())


class _StreamGuard:
    def __init__(self, ativo=True):
        # ativo=False: mesmo caminho de codigo servindo uma imagem — nao
        # conta como video tocando.
        self._ativo = ativo

    def __enter__(self):
        global _refcount
        if not self._ativo:
            return self
        with _lock:
            _refcount += 1
            _segura()
        return self

    def __exit__(self, exc_type, exc, tb):
        global _refcount, _expira
        if not self._ativo:
            return False
        with _lock:
            _refcount = max(0, _refcount - 1)
            _expira = max(_expira, time.monotonic() + CARENCIA_S)
            if _refcount == 0:
                _agenda(_expira - time.monotonic())
        return False


while_streaming = _StreamGuard
