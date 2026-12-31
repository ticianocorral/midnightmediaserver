# Midnight Media Server na Android TV

App para abrir o Midnight Media Server na TV com o controle remoto.

## Como funciona

As telas são nativas, em Kotlin, feitas para as setas do controle. O acervo do perfil
vem de uma vez só (`/api/tv/catalogo`), para pesar pouco no Wi-Fi da TV. Quem toca o
filme é o **ExoPlayer**, que decodifica por hardware MKV e faixas AC3/DTS.

```
nativo/NativoActivity   as telas: perfis, início, ficha, série, fim, standby
SetupActivity           acha o servidor na rede (Bonjour, depois varredura) ou aceita o IP digitado
PlayerActivity          ExoPlayer com a URL assinada; grava o progresso no servidor
```

### O player

- **Capa e nome:** no topo, junto com os controles, aparecem a capa (a do filme
  ou a da série, baixada com o mesmo token assinado) e o título. Em episódio, a
  segunda linha traz o nome da série; em filme, o ano.
- **Próximo episódio:** em série, nos últimos 20 segundos aparece o cartão "Próximo
  episódio" com a contagem e os botões **Assistir agora** e **Cancelar**. Ao acabar, o
  seguinte começa sozinho (a tecla de próxima faixa do controle também pula). O app
  recebe até 6 episódios seguintes já assinados, então emenda sem voltar para a lista,
  e o progresso de cada episódio é gravado enquanto toca e ao sair.
- **Legenda:** o botão **Legenda** (ou `MENU` / `CC` no controle) abre um menu com
  liga/desliga, **tamanho** (Pequena, Média, Grande, Extra grande) e **cor**
  (Amarelo, Branco). O filme pausa enquanto o menu está aberto e mostra uma
  legenda de exemplo.

## Compilar

Precisa do Android Studio (traz o SDK e o JDK). Não há wrapper do Gradle no
repositório porque ele inclui um `.jar` binário — o Android Studio gera na
primeira abertura.

1. Abra a pasta `tv/` no Android Studio.
2. Aceite quando ele oferecer sincronizar o Gradle e baixar o SDK 34.
3. `Run` com a TV conectada, ou `Build > Build APK`.

## Instalar na TV

Ligue o modo desenvolvedor na TV (Ajustes › Sobre › toque 7 vezes em "Versão do
build") e a depuração por rede. Então, no computador:

```bash
adb connect <ip-da-tv>:5555
gradle :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O app antigo, que abria o site numa WebView (`com.mediaserver.tv`), saiu do projeto.
Se ele ainda estiver na TV, pode ser desinstalado por lá.

## Primeiro uso

O app procura os Midnight Media Server da rede; escolha o seu. Depois ele mostra um
código de 6 letras e um QR. Um administrador abre `http://<ip-do-servidor>:9187/tv` no
celular ou no computador, já logado, e libera a TV com esse código. Ninguém digita
senha no controle: a TV recebe a sessão da conta e cada pessoa escolhe o próprio perfil
(com o PIN, se tiver).
