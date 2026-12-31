"""App de Android TV: nao ha como compilar o Kotlin na CI, entao estes testes so travam, no texto,
as protecoes que a auditoria exigiu (se alguem remover, o teste avisa)."""
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent / "tv" / "app" / "src" / "main"


def test_backup_do_android_desligado_para_nao_vazar_a_sessao():
    assert 'android:allowBackup="false"' in (RAIZ / "AndroidManifest.xml").read_text(encoding="utf-8")


def test_so_a_tela_inicial_e_exportada():
    # Player e busca do servidor ficam fechados para os outros apps da TV.
    xml = (RAIZ / "AndroidManifest.xml").read_text(encoding="utf-8")
    assert xml.count('android:exported="true"') == 1
    inicial = xml.split('android:name=".nativo.NativoActivity"', 1)[1].split("</activity>", 1)[0]
    assert 'android:exported="true"' in inicial


def test_identificador_do_app_nao_muda():
    # Outro id viraria outro app na TV, em vez de atualizar o instalado.
    gradle = (RAIZ.parent.parent / "build.gradle.kts").read_text(encoding="utf-8")
    assert 'applicationId = "com.mediaserver.tv.nativo"' in gradle


def test_app_nativo_nao_busca_imagens_fora_da_rede():
    # Imagens so do servidor da casa (Rede.imagem): nada de foto do TMDB/da internet,
    # que numa TV fraca pesava o Wi-Fi. Nenhum fonte do app nativo monta URL http.
    pasta = RAIZ / "java" / "com" / "mediaserver" / "tv" / "nativo"
    fontes = list(pasta.glob("*.kt"))
    assert fontes
    for kt in fontes:
        assert '"https://' not in kt.read_text(encoding="utf-8"), kt.name
