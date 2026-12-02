// Sessao expirada: qualquer chamada que volte 401 leva de volta ao login.
  (function () {
    var _fetch = window.fetch;
    window.fetch = function () {
      return _fetch.apply(this, arguments).then(function (res) {
        if (res.status === 401 && window.location.pathname !== '/login') {
          window.location.replace('/login');
        }
        return res;
      });
    };
  })();

  // Atributos de uma acao de clique: no lugar de onclick="fn('...')" (JS inline, que
  // exige tratar aspas dentro de aspas e impede uma CSP), o elemento leva o NOME da
  // acao e os argumentos em JSON. Valores crus: nao ha enc()/decodeURIComponent.
  // {$:'this'} / {$:'event'} passam o elemento / o evento; parar=true faz
  // event.stopPropagation() antes de chamar. Quem executa e o despachante em 12-acoes.js.
  // Nao usa escHtml (definida em 07-ajustes.js): codigo que roda na CARGA de uma parte
  // anterior (ex.: 06-cast.js) ja chama attrAcao, e funcoes de partes posteriores ainda
  // nao existem. Num arquivo unico elas eram "icadas"; em partes separadas, nao.
  function attrAcao(nome, args, parar, evento) {
    return ' ' + (evento || 'data-act') + '="' + nome + '"'
      + (args && args.length
        ? ' data-args="' + JSON.stringify(args).replace(/&/g, '&amp;').replace(/"/g, '&quot;')
            .replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/'/g, '&#39;') + '"'
        : '')
      + (parar ? ' data-stop="1"' : '');
  }

  // ==================== STATE ====================
  let currentPath = "";

  // History navigation support
  window.addEventListener('popstate', function(e) {
    const path = (e.state && e.state.path) || '';
    // Close movie info overlay if open
    const overlay = document.getElementById('movieInfoOverlay');
    if (overlay && overlay.classList.contains('active')) {
      closeMovieInfo();
    }
    // Always load, even if same path (handles initial pop)
    loadPathInternal(path);
  });

  // ==================== API ====================
  async function apiFetch(endpoint) {
    try {
      const res = await fetch(endpoint);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return await res.json();
    } catch (e) {
      console.error("API error:", e);
      return null;
    }
  }

  function streamUrl(filePath) {
    return '/api/stream?path=' + encodeURIComponent(filePath);
  }

  // Capa já com caminho completo (mesmo "&i=2" de posterUrl).
  function capaUrl(filePath) {
    return streamUrl(filePath) + '&i=2';
  }

  function posterUrl(folderPath, imageName) {
    if (!imageName) return null;
    // Algumas APIs (séries, coleções) já entregam o caminho completo da
    // imagem; colar de novo virava ".../Série//Local/.../poster.jpg" (404).
    // Nome de arquivo nunca tem "/" — a barra é o sinal de caminho pronto.
    const fullPath = imageName.indexOf('/') === -1
      ? folderPath + '/' + imageName
      : imageName;
    // "&i=2": endereço novo para as capas. As antigas ficaram no cache do
    // navegador por 1 dia; agora o servidor manda revalidar (ETag) a cada uso.
    return '/api/stream?path=' + encodeURIComponent(fullPath) + '&i=2';
  }

  // ==================== FORMAT ====================
  function formatSize(bytes) {
    if (!bytes) return '';
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let i = 0;
    let size = bytes;
    while (size >= 1024 && i < units.length - 1) { size /= 1024; i++; }
    return size.toFixed(1) + ' ' + units[i];
  }

  function formatDate(t) {
    if (!t) return '';
    const d = new Date(t);
    return d.toLocaleDateString('pt-BR');
  }

  function fileIcon(name) {
    return '<svg class="icon-svg"><use href="#i-film"></use></svg>';
  }

  // ==================== SIMPLE FRONTEND CACHE ====================
  let _frontCache = {};
  const _CACHE_TTL = 120000; // 2 min
  const _CACHE_ERROR_TTL = 5000; // 5s for error responses

  function _invalidateCache(url) {
    delete _frontCache[url];
  }

  // ==================== FILTRO DE FONTE (todas / locais / nuvem) ====================
  // Vale para as listas de filmes e séries (Filmes, Séries, busca, home,
  // coleções, tags e gêneros). O filtro age na resposta, depois do cache: o
  // cache guarda sempre a resposta inteira, então alternar não refaz requisição.
  let _fonteFiltro = 'todas';
  try {
    const salvo = localStorage.getItem('fonteFiltro');
    if (salvo === 'local' || salvo === 'nuvem' || salvo === 'offline') _fonteFiltro = salvo;
  } catch (e) { /* sem storage */ }
  const _ROTAS_FILTRAVEIS = ['/api/search', '/api/all-movies', '/api/all-shows', '/api/recent-movies',
    '/api/continue-watching', '/api/series', '/api/collection?', '/api/genero?', '/api/genero-nfo?'];

  function _filtrarFonte(url, data) {
    if (_fonteFiltro === 'todas' || !data || !_ROTAS_FILTRAVEIS.some(r => url.indexOf(r) === 0)) return data;
    // Local = pasta do computador/HD; Nuvem = tudo da nuvem; Offline = o que
    // foi baixado da nuvem (filme local nunca entra em Offline).
    const baixado = p => _isCached(p) || _isCached(p.replace(/\/[^/]*$/, ''));
    const casa = p => _fonteFiltro === 'local' ? isLocalPath(p)
      : _fonteFiltro === 'nuvem' ? !isLocalPath(p)
      : !isLocalPath(p) && baixado(p);
    let escondidos = 0;
    const manter = it => {
      if (!it || typeof it !== 'object') return true;
      const p = it.path != null ? it.path : (it.Path != null ? it.Path : it.folder_path);
      const fica = typeof p !== 'string' || casa(p);
      if (!fica) escondidos++;
      return fica;
    };
    const andar = v => Array.isArray(v) ? v.filter(manter).map(andar)
      : (v && typeof v === 'object')
        ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, andar(x)]))
        : v;
    const saida = andar(data);
    _escondidosPeloFiltro = escondidos;
    return saida;
  }
  // Quantos itens a última resposta filtrada escondeu (para o estado vazio).
  let _escondidosPeloFiltro = 0;

  function _pintarFonteFiltro() {
    document.querySelectorAll('#fonteFiltro button').forEach(b => {
      const ativo = b.dataset.fonte === _fonteFiltro;
      b.classList.toggle('ativo', ativo);
      b.setAttribute('aria-pressed', ativo ? 'true' : 'false');
    });
  }

  function setFonteFiltro(fonte) {
    if (fonte === _fonteFiltro) return;
    _fonteFiltro = fonte;
    try { localStorage.setItem('fonteFiltro', fonte); } catch (e) { /* sem storage */ }
    _pintarFonteFiltro();
    // Refaz a tela atual (ou a busca em andamento) com o filtro novo.
    if (document.getElementById('searchInput').value.trim()) search();
    else loadPathInternal(currentPath);
  }

  // ----- Estados vazios -----
  function vazioHtml(icone, titulo, texto, acoes) {
    return '<div class="empty-state"><div class="empty-icon"><svg class="icon-svg"><use href="#i-' + icone + '"></use></svg></div>'
      + '<h3>' + titulo + '</h3>' + (texto ? '<p>' + texto + '</p>' : '')
      + (acoes ? '<div class="empty-acoes">' + acoes + '</div>' : '') + '</div>';
  }

  // Tela vazia SÓ por causa do filtro Local/Nuvem/Offline: diz isso e oferece
  // voltar para "Todas". Devolve '' com o filtro em "Todas".
  // `nenhum` é o começo do título: "Nenhum filme", "Nenhuma série"...
  function vazioFiltro(nenhum) {
    if (_fonteFiltro === 'todas') return '';
    const v = {
      local: ['hard-drive', nenhum + ' local aqui',
        'Com o filtro <b>Local</b> aparecem só os itens das pastas do computador e de HDs.'],
      nuvem: ['cloud', nenhum + ' na nuvem aqui',
        'Com o filtro <b>Nuvem</b> aparecem só os itens que estão na nuvem.'],
      offline: ['download', nenhum + ' baixado aqui',
        'O filtro <b>Offline</b> mostra só o que você baixou da nuvem. Abra um filme da nuvem e toque em <b>Baixar</b> para assistir sem internet.'],
    }[_fonteFiltro];
    const n = _escondidosPeloFiltro;
    const aviso = n > 0 ? ' <b>' + n + (n === 1 ? ' item desta tela está escondido' : ' itens desta tela estão escondidos') + '</b> pelo filtro.' : '';
    return vazioHtml(v[0], v[1], v[2] + aviso,
      '<button class="rclone-action-btn primary"' + attrAcao('setFonteFiltro', ['todas']) + '>Mostrar todas as fontes</button>');
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', _pintarFonteFiltro);
  else _pintarFonteFiltro();

  function cachedFetch(url) {
    return _cachedFetchBruto(url).then(data => _filtrarFonte(url, data));
  }

  function _cachedFetchBruto(url) {
    const now = Date.now();
    const entry = _frontCache[url];
    if (entry && (now - entry.time) < _CACHE_TTL) {
      return Promise.resolve(entry.data);
    }
    return apiFetch(url).then(data => {
      // Don't cache null/error responses for the full TTL — use shorter error TTL
      if (data === null) {
        _frontCache[url] = { data, time: Date.now() - (_CACHE_TTL - _CACHE_ERROR_TTL) };
      } else {
        _frontCache[url] = { data, time: Date.now() };
      }
      return data;
    });
  }

  // Override apiFetch calls to use cache where possible
  // ==================== SEARCH ====================
  let _searchTimer = null;
  let _lastSearchQuery = null;

  function _updateSearchClear() {
    const clear = document.getElementById('searchClear');
    if (clear) clear.classList.toggle('show', document.getElementById('searchInput').value.length > 0);
  }

  // Busca ao vivo: debounce enquanto digita; Enter dispara na hora
  function onSearchInput() {
    clearTimeout(_searchTimer);
    _updateSearchClear();
    const q = document.getElementById('searchInput').value.trim();
    if (!q) { loadPath(''); return; }
    _searchTimer = setTimeout(search, 250);
  }

  function clearSearch() {
    clearTimeout(_searchTimer);
    const input = document.getElementById('searchInput');
    input.value = '';
    _updateSearchClear();
    _lastSearchQuery = null;
    loadPath('');
    input.focus();
  }

  function search() {
    const q = document.getElementById('searchInput').value.trim();
    if (!q) { loadPath(''); return; }
    _updateSearchClear();
    // Só mostra o loading quando o termo mudou (evita flicker ao refinar a busca)
    if (_lastSearchQuery !== q) {
      _lastSearchQuery = q;
      document.getElementById('content').innerHTML = '<div class="loading"><div class="spinner"></div><span>Pesquisando...</span></div>';
    }

    cachedFetch('/api/search?q=' + encodeURIComponent(q)).then(data => {
      if (!data || !data.results) {
        document.getElementById('content').innerHTML = '<div class="empty-state"><div class="empty-icon"><svg class="icon-svg"><use href="#i-frown"></use></svg></div><h3>Erro na pesquisa</h3></div>';
        return;
      }
      renderResults(data.results, q);
    });
  }

  function renderResults(results, query) {
    const container = document.getElementById('content');
    if (results.length === 0) {
      container.innerHTML = (vazioFiltro('Nenhum resultado') || vazioHtml('search', 'Nada encontrado para “' + escHtml(query || '') + '”',
          'Confira a grafia ou busque por parte do título, do ano ou de um ator.')) + `
        <div class="genre-section">
          <div class="genre-header" data-act="loadPath" data-args="[&quot;&quot;]">
            <div class="genre-title"><span class="arrow"><svg class="icon-svg"><use href="#i-arrow-left"></use></svg></span> Voltar ao início</div>
          </div>
        </div>`;
      return;
    }

    let html = `<div class="genre-section">
      <div class="genre-header" style="cursor:default;border:none">
        <div class="genre-title"><svg class="icon-svg"><use href="#i-search"></use></svg> Resultados para "${escHtml(query)}" <span class="genre-count">(${results.length})</span></div>
      </div>
      <div class="movie-grid">`;

    results.forEach(item => {
      const name = item.Name || '';
      const filePath = item.Path ? '/' + item.Path : '';
      const posterSrc = item.poster ? posterUrl(filePath.replace(/\/[^/]*$/, ''), item.poster) : null;
      html += renderMovieCardHtml(name, filePath, item.Size, posterSrc, item.watched);
    });

    html += `</div></div>
      <div class="genre-section">
        <div class="genre-header" data-act="loadPath" data-args="[&quot;&quot;]">
          <div class="genre-title"><span class="arrow"><svg class="icon-svg"><use href="#i-arrow-left"></use></svg></span> Voltar ao início</div>
        </div>
      </div>`;

    container.innerHTML = html;
    document.getElementById('hero').style.display = 'none';
  }

  // ==================== GAVETA (celular) ====================
  // No celular a barra lateral sai do fluxo e vira gaveta; a barra superior
  // cuida do acesso. No desktop nada disso e usado — a barra fica fixa como
  // sempre esteve e estas funcoes nunca sao chamadas.
  function abrirGaveta(aberta) {
    const sb = document.getElementById('sidebar');
    const bd = document.getElementById('sidebarBackdrop');
    if (!sb) return;
    sb.classList.toggle('aberta', aberta);
    if (bd) bd.classList.toggle('ativo', aberta);
    // Trava a rolagem do fundo enquanto a gaveta cobre a tela.
    document.body.style.overflow = aberta ? 'hidden' : '';
  }

  function toggleSidebar() {
    const sb = document.getElementById('sidebar');
    abrirGaveta(!(sb && sb.classList.contains('aberta')));
  }

  function closeSidebar() { abrirGaveta(false); }

  function gavetaAberta() {
    const sb = document.getElementById('sidebar');
    return !!(sb && sb.classList.contains('aberta'));
  }

  // A lupa da barra superior: o campo de busca mora dentro da gaveta, entao
  // abrir uma coisa sem a outra deixaria o usuario sem caminho.
  function abrirBusca() {
    abrirGaveta(true);
    const campo = document.getElementById('searchInput');
    if (campo) setTimeout(function() { campo.focus(); }, 240);
  }

  // ==================== SIDEBAR ====================
  let _sidebarGenresLoaded = false;

  function sourceIcon(kind) {
    return kind === 'cloud'
      ? '<svg class="icon-svg"><use href="#i-cloud"></use></svg>'
      : '<svg class="icon-svg"><use href="#i-hard-drive"></use></svg>';
  }

  // Agrupa os generos pela fonte dona deles. O servidor manda o Path completo
  // de cada genero, entao nao ha prefixo remontado no cliente.
  // Marca no menu o item da tela atual. O HTML nasce com "Início" ativo, mas
  // quem manda é esta função: toda navegação passa por loadPathInternal ou
  // loadAZ, e eles redesenham a seleção — inclusive para tag, série e
  // coleção, que não são pastas.
  function _updateSidebarActive() {
    const atual = currentPath || '';
    document.querySelectorAll('#sidebarNav .sidebar-item[data-nav]').forEach(function (btn) {
      const alvo = btn.getAttribute('data-nav');
      let ativo = (alvo === atual);
      if (!ativo && alvo === 'home') ativo = isHomePage(atual);
      if (!ativo && alvo === 'series') ativo = atual.indexOf(SERIE_PREFIXO) === 0;
      if (!ativo && alvo === 'colecoes') ativo = atual.indexOf(COLECAO_PREFIXO) === 0;
      btn.classList.toggle('active', ativo);
    });
  }

  // Gêneros: os 5 com mais filmes; "Mostrar mais" abre de 8 em 8 e a lista
  // ganha rolagem quando passa da altura. A busca ignora o limite.
  const _GENEROS_INICIO = 5, _GENEROS_PASSO = 8;
  let _generosVisiveis = _GENEROS_INICIO;

  function _aplicarGeneros() {
    const lista = document.querySelector('.sidebar-generos-lista');
    if (!lista) return;
    const busca = lista.querySelector('.sidebar-generos-busca');
    const q = ((busca && busca.value) || '').trim().toLowerCase();
    const itens = [...lista.querySelectorAll('.sidebar-item')];
    itens.forEach((b, i) => {
      b.hidden = q ? b.getAttribute('data-nome').indexOf(q) === -1 : i >= _generosVisiveis;
    });
    if (busca) busca.hidden = _generosVisiveis <= _GENEROS_INICIO && !q;
    const mais = document.querySelector('.sidebar-generos-mais');
    if (mais) {
      const resta = itens.length - _generosVisiveis;
      mais.hidden = !!q || itens.length <= _GENEROS_INICIO;
      mais.textContent = resta > 0 ? 'Mostrar mais (' + resta + ')' : 'Mostrar menos';
    }
  }

  function toggleGeneros() {
    const total = document.querySelectorAll('.sidebar-generos-lista .sidebar-item').length;
    _generosVisiveis = _generosVisiveis >= total ? _GENEROS_INICIO : _generosVisiveis + _GENEROS_PASSO;
    if (_generosVisiveis === _GENEROS_INICIO) {
      const l = document.querySelector('.sidebar-generos-lista');
      if (l) l.scrollTop = 0;
    }
    _aplicarGeneros();
  }

  function filtrarGeneros() { _aplicarGeneros(); }
  document.addEventListener('input', function (e) {
    if (e.target.classList && e.target.classList.contains('sidebar-generos-busca')) filtrarGeneros(e.target.value);
  });

  function loadSidebarGenres(force) {
    const container = document.getElementById('sidebarGenres');
    if (_sidebarGenresLoaded && !force) return;
    _sidebarGenresLoaded = true;
    // A barra lateral lista só as tags criadas na interface — gênero por
    // pasta deixou de existir. O "+" (admin) cria uma tag nova na hora.
    Promise.all([
      cachedFetch('/api/generos'),
      cachedFetch('/api/generos-nfo').catch(() => [])
    ]).then(([generos, generosNfo]) => {
      const isAdmin = podeEditarTitulos();
      let html = '';
      html += '<div class="sidebar-source-label"><svg class="icon-svg">'
        + '<use href="#i-layers"></use></svg> Tags'
        + (isAdmin
            ? ' <button class="sidebar-genre-add" data-act="openGeneroNovoModal" title="Criar tag">+</button>'
            : '')
        + '</div>';
      (generos || []).forEach(g => {
        html += '<button class="sidebar-item" data-nav="' + GENERO_PREFIXO + g.id + '"' + attrAcao('loadPath', [GENERO_PREFIXO + g.id]) + '>'
          + '<span class="icon"><svg class="icon-svg"><use href="#i-layers"></use></svg></span> '
          + escHtml(g.nome) + '</button>';
      });
      if (!generos || !generos.length) {
        html += '<div class="sidebar-sem-genero">Use o <b>+</b> para criar tags '
          + 'e reunir filmes nelas.</div>';
      }
      // Gêneros do NFO: filtro automático, mas as tags é que importam — por
      // isso ficam DEPOIS delas, recolhidos, em lista rolável com busca.
      if (generosNfo && generosNfo.length) {
        const ordenados = generosNfo.slice().sort((x, y) => (y.total - x.total) || x.nome.localeCompare(y.nome));
        // gênero aberto agora fica sempre visível, mesmo fora dos primeiros
        const ativo = (currentPath || '').indexOf(GENERO_NFO_PREFIXO) === 0
          ? ordenados.findIndex(g => GENERO_NFO_PREFIXO + encodeURIComponent(g.nome) === currentPath) : -1;
        if (ativo >= _generosVisiveis) _generosVisiveis = ativo + 1;
        html += '<div class="sidebar-source-label"><svg class="icon-svg"><use href="#i-film"></use></svg> Gêneros'
          + ' <span class="sidebar-conta">' + ordenados.length + '</span></div>'
          + '<div class="sidebar-generos-lista">';
        if (ordenados.length > 12) {
          html += '<input type="search" class="sidebar-generos-busca" placeholder="Filtrar gêneros…">';
        }
        ordenados.forEach(g => {
          html += '<button class="sidebar-item" data-nome="' + escHtml(g.nome.toLowerCase()) + '" data-nav="'
            + escHtml(GENERO_NFO_PREFIXO + encodeURIComponent(g.nome)) + '"'
            + attrAcao('loadPath', [GENERO_NFO_PREFIXO + encodeURIComponent(g.nome)]) + '>'
            + '<span class="icon"><svg class="icon-svg"><use href="#i-film"></use></svg></span> '
            + escHtml(g.nome) + ' <span class="sidebar-conta">' + g.total + '</span></button>';
        });
        html += '</div><button class="sidebar-generos-mais"' + attrAcao('toggleGeneros', []) + '></button>';
      }
      container.innerHTML = html;
      _aplicarGeneros();
      _updateSidebarActive();
    }).catch(() => {
      container.innerHTML = '';
    });
  }

