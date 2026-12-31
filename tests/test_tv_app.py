"""App de Android TV: nao ha como compilar o Kotlin na CI, entao estes testes so travam, no texto,
as protecoes que a auditoria exigiu (se alguem remover, o teste avisa)."""
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent / "tv" / "app" / "src" / "main"


def test_webview_so_navega_dentro_do_servidor_escolhido():
    kt = (RAIZ / "java" / "com" / "mediaserver" / "tv" / "MainActivity.kt").read_text(encoding="utf-8")
    assert "override fun shouldOverrideUrlLoading" in kt and "mesmaOrigemDoServidor" in kt
    # a ponte so existe na MainActivity; sem a restricao, qualquer pagina carregada a enxerga
    assert 'addJavascriptInterface(Ponte(), "MediaServerTV")' in kt


def test_backup_do_android_desligado_para_nao_vazar_a_sessao():
    assert 'android:allowBackup="false"' in (RAIZ / "AndroidManifest.xml").read_text(encoding="utf-8")


def test_atividade_do_player_nao_e_exportada():
    # O manifesto comum (player, busca do servidor) nao exporta nada; cada versao do
    # app (web e nativo) exporta so a propria tela inicial (MAIN/LEANBACK).
    xml = (RAIZ / "AndroidManifest.xml").read_text(encoding="utf-8")
    assert 'android:exported="true"' not in xml
    for versao in ("web", "nativo"):
        v = (RAIZ.parent / versao / "AndroidManifest.xml").read_text(encoding="utf-8")
        assert v.count('android:exported="true"') == 1, versao


def test_app_nativo_instala_ao_lado_do_antigo():
    gradle = (RAIZ.parent.parent / "build.gradle.kts").read_text(encoding="utf-8")
    assert 'applicationIdSuffix = ".nativo"' in gradle


def test_app_nativo_nao_busca_imagens_fora_da_rede():
    # Imagens so do servidor da casa (Rede.imagem): nada de foto do TMDB/da internet,
    # que numa TV fraca pesava o Wi-Fi. Nenhum fonte do app nativo monta URL http.
    pasta = RAIZ.parent / "nativo" / "java" / "com" / "mediaserver" / "tv" / "nativo"
    for kt in pasta.glob("*.kt"):
        assert '"https://' not in kt.read_text(encoding="utf-8"), kt.name
