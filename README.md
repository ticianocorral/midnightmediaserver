<div align="center">
  <h1>🎬 Midnight Media Server</h1>
  <p><strong>Seu catálogo de filmes e séries no estilo Netflix — da nuvem, de HD externo ou de pendrive. Auto-hospedado e leve.</strong></p>
  <p>
    <img src="https://img.shields.io/badge/python-3.9%2B-blue" alt="Python 3.9+">
    <img src="https://img.shields.io/badge/rclone-1.60%2B-green" alt="rclone 1.60+">
    <img src="https://img.shields.io/badge/version-1.29.6-red" alt="v1.29.6">
    <img src="https://img.shields.io/badge/license-MIT-yellow" alt="MIT License">
  </p>
</div>

---

## ✨ O que faz

- **Um login, vários perfis** — conta única da casa; cada pessoa escolhe o perfil (12 avatares, até 6 perfis, PIN opcional de 4 números). Cada perfil tem seu histórico e o seu *Continuar assistindo*.
- **Perfil infantil** — só vê os filmes liberados pelo administrador, no catálogo, na busca e no streaming.
- **Fontes** — qualquer remote do rclone (B2, Drive, S3, SFTP…) e fontes locais (HD, pendrive, pastas) no mesmo catálogo.
- **Organizador TMDB** — renomeia filmes locais, baixa `.nfo` e capa (você escolhe a capa), com histórico e desfazer. Dispensa o tinyMediaManager. A nuvem é somente leitura.
- **Player** — legendas, próximo episódio com contagem, Chromecast e AirPlay.
- **App de Android TV** — ExoPlayer nativo com legenda ajustável; veja [`tv/README.md`](tv/README.md).
- **PWA** — instala na tela inicial do celular. Fonte embutida: funciona sem internet.
- **Coleções, tags, busca e séries** com temporadas e episódios, filtro por gênero e filtro **Todas / Locais / Nuvem / Offline** no menu lateral.
- **Downloads offline** — baixe filmes e séries (temporada ou série inteira) para assistir sem internet; a fila roda no servidor.
- **Vários servidores na mesma rede** — cada um se anuncia por Bonjour com o próprio nome (`<nome-do-Mac>.local`).

---

## 🚀 Instalação

### Instaladores nativos (recomendado)

Python e rclone vêm embutidos; não é preciso instalar nada antes. Baixe em [Releases](https://github.com/ticianocorral/midnightmediaserver/releases):

| Sistema | Arquivo | Como instalar |
|---|---|---|
| Windows 10/11 | `Instalador-Midnight-Media-Server-<versão>-Windows.exe` | Duplo clique (sem administrador) |
| macOS (Apple Silicon) | `Midnight-Media-Server-<versão>-macOS-arm64.dmg` | Arraste para Aplicativos; 1ª vez: botão direito › Abrir |
| Linux (Debian/Ubuntu, 64 bits) | `midnight-media-server_<versão>_amd64.deb` | `sudo apt install ./midnight-media-server_*.deb` |

O servidor sobe em segundo plano e abre `http://localhost:9187`. Os instaladores não são assinados: o macOS e o SmartScreen avisam "desenvolvedor não verificado". `mkcert` e `ffmpeg` são opcionais (Chromecast e conversão para a TV).

### Linha de comando (macOS Intel, Linux, Windows)

```bash
git clone https://github.com/ticianocorral/midnightmediaserver.git
cd midnightmediaserver
bash install.sh            # Windows: install-windows.bat
```

Instala o rclone sozinho, cria o serviço (systemd no Linux, LaunchAgent no macOS, tarefa agendada no Windows), sobe o servidor e mostra o código de instalação. Também há instaladores visuais na raiz (`Instalador-Media-Server-*`).

Logs: `~/.cache/media-server/media-server.log`.

### Primeiro acesso

1. Abra **http://localhost:9187** e informe o **código de instalação** de 6 dígitos (impresso no log; já vem preenchido quando você abre no próprio computador).
2. Crie usuário e senha: essa conta é o administrador.
3. Crie os perfis em **Gerenciar perfis** (nome, avatar, infantil, admin, PIN).
4. Adicione fontes em **⚙️ Ajustes › 💽 Fontes** (locais) ou **☁️ Nuvem** (rclone) e clique em 🔄 **Atualizar**.

---

## 📂 Organização do acervo

```
Acervo/
├── movies/
│   └── Filme (2024)/
│       ├── Filme (2024).mkv
│       ├── poster.jpg
│       └── Filme (2024).nfo
├── shows/
│   └── Show (2024)/
│       └── Show (2024).mkv
└── tv shows/
    └── Série/
        ├── S01/S01E01.mkv
        └── S02/S02E01.mkv
```

Para o perfil infantil, crie uma pasta `kids/` na raiz do acervo, com o mesmo formato por dentro (`kids/movies/`, `kids/shows/` e `kids/tv shows/`). Tudo que estiver nela aparece **só** no perfil infantil e some dos demais — sem marcar nada. Rode 🔄 **Atualizar** depois de mover.

Pastas intermediárias e arquivos soltos também funcionam. Não tem a estrutura? Use **⚙️ Ajustes › Organizar e metadados** (precisa de uma chave gratuita do TMDB, guardada só neste computador): nada muda até você confirmar e tudo fica no histórico para desfazer. Nunca sobrescreve nem apaga arquivos.

Tags e coleções são criadas na interface; o perfil infantil também pode marcar filmes pela interface, além da pasta `kids/`.

---

## ⚙️ Configuração

| Variável | Padrão | Para quê |
|---|---|---|
| `MEDIA_SERVER_BIND` | `0.0.0.0` | Interface de escuta (`127.0.0.1` fecha na máquina) |
| `MEDIA_SERVER_PORT` | `9187` | Porta HTTP |
| `MEDIA_SERVER_RCLONE_GUI` | desligado | `1` habilita o configurador do rclone em `127.0.0.1:5572` |

O servidor também sobe em **HTTPS na 9443** (prefira; a senha trafega em claro na 9187). Em celulares, instale a CA em `http://<servidor>:9187/ca.crt`.

**Segurança:** sessão por cookie assinado, PIN e senha com hash, SQL parametrizado, sem `shell=True`, arquivos confinados à raiz de cada fonte.

---

## 🧹 Manutenção

- **Atualizar:** `git pull` e reinicie o serviço (`systemctl --user restart media-server` ou `launchctl kickstart -k gui/$(id -u)/com.mediaserver`). Nos instaladores, instale a nova versão por cima.
- **Limpar cache de vídeo:** **⚙️ Ajustes › 📦 Downloads offline › Limpar tudo**.
- **Esqueci a senha:** outro administrador redefine em **👥 Contas**. Sem nenhum, apague `~/.cache/media-server/auth.json` e reinicie (apaga todas as contas; o catálogo fica).
- **Esqueci o PIN:** um administrador remove em Gerenciar perfis.

---

## 🧑‍💻 Desenvolvimento

- Backend em Python puro (`mediaserver/`), SQLite, interface em JS puro (`static/`, `index.html`); app de TV em `tv/`; empacotamento em `packaging/`.
- **Versão (SemVer):** `./bump-version.sh <major|minor|patch|none> "Título" "item1|item2"` atualiza badge, changelog do app, README e `__version__`.
- **PR obrigatório:** a `main` só recebe mudanças por Pull Request (hook local em `git-hooks/pre-push`; instale com `cp git-hooks/pre-push .git/hooks/`). Teste manualmente antes do merge.

## 📝 Licença

MIT — veja [LICENSE](LICENSE). Histórico completo no changelog do próprio app.

---

## 📋 Changelog

### v1.30 — Filmes soltos (kids, movies e shows) e ficha para eles

- Vídeo solto em movies/, shows/ ou kids/ vira filme avulso, em vez de a pasta virar um filme só

- Filmes soltos aparecem nos últimos adicionados e abrem a tela de info

- Ao salvar capa e sinopse, o solto ganha a pasta Título (Ano) com legenda junto (fonte local)

- Filmes soltos locais entram na revisão de pendentes


### v1.29.6 — Editor de capa e sinopse em uma tela só

- O melhor resultado já vem escolhido: clique na capa, escolha a sinopse e salve

- Sinopse em Português ou English, editável; a pasta e os arquivos são renomeados pelo título nesse idioma (também no Organizar)

- Salvar sempre sobrescreve banco, .nfo e capa, sem guardar o anterior

- Botão Capa e sinopse na ficha e a mesma tela em Sem metadado; capas de série também

- Séries: o mesmo editor, com UMA capa para a série toda; pasta Título (Ano)/Season N/S01E01 - Título, com tvshow.nfo e .nfo por episódio

- Tela da série nova: abas por temporada, botão Continuar e grade compacta de episódios

- Downloads offline: fila no servidor com andamento (continua com a janela fechada), filtros Offline/Online, baixar vários filmes e tamanho de cada um

- Séries também baixam para offline: episódio avulso, temporada inteira ou a série toda (na janela e na tela da série)
- Nova categoria **Shows**: pasta `shows/` (e `kids/shows/`) no acervo, item no menu lateral e contador na home; comporta-se como Filmes e sai da lista de Filmes; as pastas são criadas no cadastro do HD/nuvem
- Filtro **Todas / Locais / Nuvem** no menu lateral e filtro **Offline** separado do Local
- Botão **Baixar** na ficha do filme da nuvem
- Gêneros mostram os 4 com mais filmes e expandem de 8 em 8
- Estados vazios avisam quando o filtro Local/Nuvem/Offline esvazia a tela
- `.nfo` da nuvem com acento decomposto (B2) volta a ser lido
- "Cache offline" renomeado para **Downloads offline** em Ajustes e na home

### v1.29.5 — Baixar metadado e capa na ficha, metadado some ao apagar o .nfo e legenda nova na TV

- Botão Baixar metadado e capa na ficha do filme: sobrepõe banco, .nfo e poster (o antigo vira .anterior)

- Filme local sem .nfo não mostra mais metadado antigo do banco

- TV: decodificador de hardware, legenda Média/Branca no estilo Apple TV com fonte Inter

- TV: legenda e escala ajustadas


### v1.29.4 — TV: página pausada enquanto o vídeo toca

- A tela do app fica pausada por baixo do player da TV, liberando CPU e GPU para o vídeo


### v1.29.3 — TV: escala 1,15x, navegação mais rápida e correção do menu de legenda

- Escala da interface na TV em 1,15x

- Navegação com o controle mais rápida: sem varredura da página inteira e sem animações pesadas

- Menu de legenda do player da TV não fecha o app ao mudar tamanho ou cor

- Trocar de perfil mantém o modo TV


### v1.29.2 — Certificado automático no celular, gêneros recolhidos e prévia do metadado

- QR de 2 passos para instalar no celular, com a CA gerada pelo próprio app

- Gêneros recolhidos e com busca abaixo das tags

- Prévia do metadado antes de salvar

- Correção do certificado SSL ao buscar no TMDB

- Indicador de cache removido da barra lateral


### v1.29.1 — Correção do certificado SSL ao buscar no TMDB

- Busca de metadados e capas funciona nos instaladores (macOS) sem erro de certificado


### v1.29 — Primeiro uso guiado, filtro por gênero e vários servidores na rede

- Home vazia com o próximo passo e checklist de primeiros passos

- Pasta sem a subpasta Media Server pode ser usada como acervo, com seletor de pastas

- Guia passo a passo da chave do TMDB, QR code para o celular e dicas de primeira vez

- Filtro por gênero do NFO (1º e 2º gênero de cada filme), separado das tags

- Dois servidores na mesma rede: backup com o nome da máquina, Bonjour com nome e TV que não troca de servidor sozinha


### v1.28.2 — Correções de segurança (HTTPS, força bruta e senha)

- O HTTPS não trava mais com uma conexão parada na rede (afetava também o Chromecast)

- Conexões HTTP ociosas passam a ter prazo (slowloris) e o TLS mínimo é 1.2

- Limite global de tentativas para o código de instalação e a senha, além do limite por IP

- Senhas novas no Python do macOS usam PBKDF2 com 600 mil iterações; as antigas são reprocessadas no login

- Content-Length inválido responde 400


### v1.28.1 — Correções de segurança

- O perfil infantil não vira mais admin sem a senha da conta

- Corrigido XSS no gerenciador de cache e na nota/votos da ficha

- Leitura de arquivos de fora do acervo (NFO por symlink) e do ffmpeg com playlists disfarçadas bloqueadas

- rclone local passa a exigir senha aleatória por execução

- Sair invalida a sessão no servidor e o limite de tentativas de login sobrevive a reinício

- Ícone 12:00 AM em todas as versões; instaladores de shell instalam a última release


### v1.28 — Segurança, performance e refatoração

- Corrige leitura de arquivos da máquina via rclone quando não há nuvem configurada (crítico), XSS do catálogo e fuga da pasta de cache no Windows

- Rotas do rclone e do cache só para admin; perfil infantil não burla mais com '..'; limite de PIN por perfil; cabeçalhos anti-iframe; Origin estrito em POST

- Scanner linear (scan incremental 5x mais rápido), consultas por índice, gzip (catálogo de 348 KB para 26 KB), cache HTTP longo e rclone com menos memória

- Miniaturas de pôster também no Linux e Windows (via ffmpeg) e gerenciador de cache bem mais rápido

- Landing page nova (GitHub Pages) e frontend dividido em módulos sem JS inline

- Erros antes engolidos em silêncio agora aparecem no log; 108 testes automatizados com CI


### v1.27.4 — séries reconhecem episódios soltos e agrupam temporadas

- séries reconhecem episódios soltos e agrupam temporadas


### v1.27.3 — Séries reconhecem episódios soltos e agrupam temporadas pelo nome

- Episódios soltos na pasta da série ou em subpastas agora aparecem, agrupados por S01E02 no nome
- Buscador de metadados (Ajustes > Metadados) agora busca séries no TMDB
- Ao aplicar uma série, título, sinopse e miniatura de todos os episódios são gravados
- Séries sem metadado de episódio aparecem em “Sem metadado”

### v1.27.2 — v1.27.1 — servidor volta a subir com conta existente; remove Aparência

- v1.27.1 — servidor volta a subir com conta existente; remove Aparência


### v1.27.1 — Hotfix: servidor volta a subir com conta existente

- Corrige falha na inicialização do app instalado quando já havia conta

- Remove a opção Aparência dos Ajustes

- Perfil fica abaixo de Ajustes no menu lateral


### v1.27 — Instaladores nativos, organizador com capas e próximo episódio

- Instaladores nativos (Windows .exe, macOS .dmg, Linux .deb) com Python e rclone embutidos

- Fonte Jost embutida: interface igual sem internet

- Organizador local e metadados via TMDB: renomeia filmes, escolhe a capa, desfaz; nuvem somente leitura

- Próximo episódio com contagem no navegador, no AirPlay e na TV


### v1.26 — Player da TV com legenda, capa e nome

- Botão Legenda no player da TV: liga/desliga, tamanho e cor

- Capa e nome do filme ou série no topo do player

- App da TV na versão 1.1


### v1.25 — Login único com perfis, avatares e PIN

- Um login da casa e tela Quem está assistindo?

- Perfis com avatar, perfil infantil e PIN de 4 números

- Progresso de exibição separado por perfil


### v1.24 — Renomeia para 12:00 Media Server e visual retrô discreto

- Novo nome: 12:00 Media Server

- Fonte Jost, cantos menores e calço nos cards

- Sem breadcrumb; Sair abaixo do videocassete

- Remove compatibilidade com instalações do nome antigo


