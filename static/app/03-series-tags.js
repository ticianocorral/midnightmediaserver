  // ==================== SÉRIES ====================
  function renderSerieView(seriePath) {
    const container = document.getElementById('content');
    const hero = document.getElementById('hero');
    hero.style.display = 'block';
    document.getElementById('breadcrumb').innerHTML =
      '<a data-act="loadPath" data-args="[&quot;&quot;]"><svg class="icon-svg"><use href="#i-home"></use></svg> Início</a>'
      + ' <span class="sep">›</span> <span id="serieBcNome">...</span>';

    cachedFetch('/api/serie?path=' + encodeURIComponent(seriePath)).then(serie => {
      if (!serie) {
        container.innerHTML = '<div class="empty-state"><div class="empty-icon">'
          + '<svg class="icon-svg"><use href="#i-error"></use></svg></div>'
          + '<h3>Série não encontrada</h3></div>';
        return;
      }
      _heroCapa(serie.poster, serie.fanart);
      // Guarda a ficha da série: capa, sinopse e episódios em ordem. A
      // transmissão usa isso para mostrar a capa da série (o episódio não
      // tem pôster próprio) e para emendar o próximo episódio no fim.
      (function() {
        var epsSerie = [];
        serie.temporadas.forEach(function(t) {
          (t.episodios || []).forEach(function(e) { epsSerie.push(e); });
        });
        _serieAtual = {
          path: seriePath,
          name: serie.name || '',
          poster: serie.poster || null,
          fanart: serie.fanart || null,
          overview: serie.overview || null,
          year: serie.year || null,
          episodios: epsSerie,
        };
      })();
      document.getElementById('serieBcNome').textContent = serie.name;
      document.getElementById('heroTitle').textContent = serie.name;
      const isAdmin = _me && _me.role === 'admin';
      const totalEps = serie.temporadas.reduce((n, t) => n + t.episodios.length, 0);
      document.getElementById('heroDesc').innerHTML =
        ((isAdmin || podeEditarTitulos()) ? '<span class="colecao-acoes">'
          + (isAdmin ? switchInfantilHtml(seriePath, serie.infantil, 'Perfil infantil',
                               'vale para a série inteira: todas as temporadas e episódios') : '')
          + pillCapaHtml(seriePath, serie.name)
          + '</span>' : '')
        + '<svg class="icon-svg"><use href="#i-tv"></use></svg> '
        + serie.temporadas.length + (serie.temporadas.length === 1 ? ' temporada · ' : ' temporadas · ')
        + totalEps + (totalEps === 1 ? ' episódio' : ' episódios')
        + (serie.overview ? '<div class="colecao-sinopse">' + escHtml(serie.overview) + '</div>' : '');

      if (!serie.temporadas.length) {
        container.innerHTML = '<div class="empty-state"><div class="empty-icon">'
          + '<svg class="icon-svg"><use href="#i-tv"></use></svg></div>'
          + '<h3>Nenhum episódio ainda</h3>'
          + '<p>Dentro da pasta da série, crie as pastas das temporadas '
          + '(S01, S02...) e ponha os episódios dentro delas.</p></div>';
        return;
      }
      _serieSel = _serieSel && _serieSel.path === seriePath ? _serieSel : { path: seriePath, t: null, pg: null };
      _serieDesenhar(serie, container);
    });
  }

  // ----- Tela da série: temporadas em abas, episódios da temporada em grade -----
  // Série longa não vira rolagem infinita: uma temporada por vez, em grade
  // compacta, e temporada grande é fatiada em faixas de 30 episódios.
  let _serieSel = null;
  const _SERIE_FAIXA = 30;

  const _nomeTemporada = nome => (/^season\s*(\d+)$/i.exec(nome || '') || [])[1]
    ? 'Temporada ' + /^season\s*(\d+)$/i.exec(nome)[1] : nome;
  const _numEp = (ep, i) => {
    const m = /[Ee](\d{1,3})(?!\d)/.exec(ep.name || '') || /^E(\d+)/.exec(ep.title || '');
    return m ? parseInt(m[1], 10) : i + 1;
  };
  const _tituloEp = ep => String(ep.title || ep.name || '')
    .replace(/^E\d+ · /, '').replace(/^S\d+\s*E\d+\s*[-.–]?\s*/i, '');

  // Próximo episódio: o que ficou pela metade; senão o seguinte ao último assistido.
  function _serieProximo(serie) {
    let ultimo = null, andamento = null;
    serie.temporadas.forEach((t, ti) => t.episodios.forEach((ep, ei) => {
      const meio = (ep.position || 0) > 5 && (!ep.duration || ep.position / ep.duration <= 0.95);
      if (meio && !andamento) andamento = { ti: ti, ei: ei, meio: true };
      if (ep.watched) ultimo = { ti: ti, ei: ei };
    }));
    if (andamento) return andamento;
    const plano = [];
    serie.temporadas.forEach((t, ti) => t.episodios.forEach((_, ei) => plano.push({ ti: ti, ei: ei })));
    if (!plano.length) return null;
    if (!ultimo) return plano[0];
    const i = plano.findIndex(x => x.ti === ultimo.ti && x.ei === ultimo.ei);
    return plano[Math.min(i + 1, plano.length - 1)];
  }

  function _serieDesenhar(serie, container) {
    const prox = _serieProximo(serie);
    if (_serieSel.t === null || !serie.temporadas[_serieSel.t]) {
      _serieSel.t = prox ? prox.ti : 0;
      _serieSel.pg = null;
    }
    const temp = serie.temporadas[_serieSel.t];
    const n = temp.episodios.length;
    if (_serieSel.pg === null || _serieSel.pg * _SERIE_FAIXA >= n) {
      _serieSel.pg = prox && prox.ti === _serieSel.t ? Math.floor(prox.ei / _SERIE_FAIXA) : 0;
    }
    let html = '';
    if (prox) {
      const ep = serie.temporadas[prox.ti].episodios[prox.ei];
      const meio = prox.meio;
      html += '<button class="serie-continuar"'
        + attrAcao('playMovie', [ep.path, ep.title, ep.subtitle ? ep.subtitle : null,
            meio ? Math.floor(ep.position) : null, ep.path]) + '>'
        + '<span class="serie-continuar-icone"><svg class="icon-svg"><use href="#i-play"></use></svg></span>'
        + '<span class="serie-continuar-txt"><b>' + (meio ? 'Continuar' : 'Assistir') + '</b>'
        + '<span>' + escHtml(_nomeTemporada(serie.temporadas[prox.ti].nome)) + ' · Ep. '
        + _numEp(ep, prox.ei) + ' — ' + escHtml(_tituloEp(ep)) + '</span></span></button>';
    }
    if (serie.temporadas.length > 1) {
      html += '<div class="serie-temps">' + serie.temporadas.map((t, i) =>
        '<button class="serie-temp' + (i === _serieSel.t ? ' on' : '') + '"'
        + attrAcao('_serieEscolherTemporada', [i]) + '>' + escHtml(_nomeTemporada(t.nome))
        + '<small>' + t.episodios.length + '</small></button>').join('') + '</div>';
    } else {
      html += '<div class="genre-title" style="margin:6px 0 10px">' + escHtml(_nomeTemporada(temp.nome))
        + ' <span class="genre-count">(' + n + ')</span></div>';
    }
    if (!isLocalPath(serie.path)) {
      html += '<div style="margin:0 0 10px"><button class="colecao-acao-btn"'
        + attrAcao('_serieBaixarTemporada', [serie.path, temp.nome]) + ' title="Baixa esta temporada para assistir offline">'
        + '<svg class="icon-svg"><use href="#i-download"></use></svg> Baixar temporada para offline</button></div>';
    }
    const paginas = Math.ceil(n / _SERIE_FAIXA);
    if (paginas > 1) {
      html += '<div class="serie-temps serie-faixas">';
      for (let pg = 0; pg < paginas; pg++) {
        const ini = pg * _SERIE_FAIXA, fim = Math.min(n, ini + _SERIE_FAIXA) - 1;
        html += '<button class="serie-temp' + (pg === _serieSel.pg ? ' on' : '') + '"'
          + attrAcao('_serieEscolherFaixa', [pg]) + '>' + _numEp(temp.episodios[ini], ini) + '–'
          + _numEp(temp.episodios[fim], fim) + '</button>';
      }
      html += '</div>';
    }
    html += '<div class="episodio-grade">';
    const ini = _serieSel.pg * _SERIE_FAIXA;
    temp.episodios.slice(ini, ini + _SERIE_FAIXA).forEach((ep, k) => {
      html += _episodioCard(ep, _numEp(ep, ini + k));
    });
    container.innerHTML = html + '</div>';
  }

  function _episodioCard(ep, num) {
    // Episódio pela metade: retoma de onde parou e oferece "Já assisti".
    const temProgresso = (ep.position || 0) > 5 &&
      (!ep.duration || (ep.position / ep.duration) <= 0.95);
    const posStr = Math.floor((ep.position || 0) / 60) + ':' +
      String(Math.floor((ep.position || 0) % 60)).padStart(2, '0');
    const pct = (ep.duration > 0) ? Math.round((ep.position / ep.duration) * 100) : 0;
    const titulo = _tituloEp(ep);
    return '<button class="episodio-linha' + (temProgresso ? ' em-progresso' : '') + '"'
      + attrAcao('playMovie', [ep.path, ep.title, ep.subtitle ? ep.subtitle : null,
          temProgresso ? Math.floor(ep.position) : null, ep.path])
      + ' title="' + escHtml(titulo + (ep.plot ? ' — ' + ep.plot : '')) + '">'
      + '<span class="episodio-num">' + num + '</span>'
      + '<span class="episodio-corpo">'
      + '<span class="episodio-titulo">' + escHtml(titulo) + '</span>'
      + (ep.plot ? '<span class="episodio-sin">' + escHtml(ep.plot) + '</span>' : '')
      + '<span class="episodio-meta">'
      + '<span>' + formatSize(ep.size) + '</span>'
      + (ep.subtitle ? '<span class="episodio-cc" title="Com legenda">CC</span>' : '')
      + (temProgresso ? '<span class="episodio-pos">' + posStr + '</span>'
          + '<span class="episodio-progresso" title="' + pct + '% assistido"><span style="width:' + pct + '%"></span></span>'
          + '<span class="episodio-assistido"'
          + attrAcao('limparProgressoEpisodio', [ep.path, {$: 'this'}], true) + ' '
          + 'title="Remove o progresso deste episódio">Já assisti</span>'
        : (ep.watched
            ? '<span class="episodio-assistido episodio-visto"'
              + attrAcao('_desmarcarEpisodio', [ep.path, {$: 'this'}], true) + ' '
              + 'title="Assistido — clique para retirar a marcação">✓ Assistido</span>'
            : ''))
      + '</span></span></button>';
  }

  // Troca de aba relê a série (o cache foi invalidado ao marcar/desmarcar
  // assistido), para a grade nunca mostrar um estado velho.
  function _serieTrocar(mudar) {
    const c = document.getElementById('content');
    if (!_serieSel) return;
    cachedFetch('/api/serie?path=' + encodeURIComponent(_serieSel.path)).then(serie => {
      if (!serie) return;
      mudar();
      _serieDesenhar(serie, c);
    });
  }
  function _serieEscolherTemporada(i) { _serieTrocar(() => { _serieSel.t = i; _serieSel.pg = null; }); }
  function _serieEscolherFaixa(pg) { _serieTrocar(() => { _serieSel.pg = pg; }); }

  // Retira a marcação "assistido" do episódio: apaga a linha de progresso
  // (o /api/watched com on:false — a mesma tecla que o switch da ficha).
  function _desmarcarEpisodio(epPath, el) {
    fetch('/api/watched', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: epPath, on: false }),
    }).then(r => r.json()).then(data => {
      if (data && data.status === 'error') throw new Error(data.error || 'erro');
      if (el) el.remove();
      if (_serieAtual && _serieAtual.path) {
        _invalidateCache('/api/serie?path=' + encodeURIComponent(_serieAtual.path));
      }
      showToast('✖ Fora de assistidos', 'success');
    }).catch(() => showToast('Erro ao retirar a marcação', 'error'));
  }

  function limparProgressoEpisodio(epPath, el) {
    fetch('/api/progress', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: epPath, position: 0, duration: 0 }),
      keepalive: true,
    }).then(() => {
      const linha = el.closest('.episodio-linha');
      if (!linha) return;
      linha.classList.remove('em-progresso');
      linha.querySelectorAll('.episodio-progresso, .episodio-assistido, .episodio-pos')
        .forEach(x => x.remove());
      const play = linha.querySelector('.episodio-play use');
      if (play) play.setAttribute('href', '#i-play');
      // Vira o selo "✓ Assistido" (com a mesma saída de marcação).
      (linha.querySelector('.episodio-meta') || linha).insertAdjacentHTML('beforeend',
        '<span class="episodio-assistido episodio-visto"'
        + attrAcao('_desmarcarEpisodio', [epPath, {$: 'this'}], true) + ' '
        + 'title="Assistido — clique para retirar a marcação">✓ Assistido</span>');
      if (_serieAtual && _serieAtual.path) {
        _invalidateCache('/api/serie?path=' + encodeURIComponent(_serieAtual.path));
      }
      showToast('✔ Episódio marcado como assistido', 'success');
    }).catch(() => showToast('Erro ao limpar progresso', 'error'));
  }

  // ==================== TAGS DO APP ====================
  // Criadas na interface, independentes de pastas. Uma tag reúne filmes de
  // qualquer fonte; filmes soltos entram pelo path do próprio arquivo.

  function _gradeDeFilmes(filmes) {
    let html = '<div class="genre-section"><div class="movie-grid">';
    filmes.forEach(m => {
      const titulo = escHtml((m.title || m.name).replace(/[._]/g, ' '));
      const poster = m.poster ? posterUrl(m.path, m.poster) : null;
      const clique = m.is_file
        ? attrAcao('playMovie', [m.path, m.title || m.name])
        : attrAcao('showMovieInfo', [m.path, {$: 'event'}]);
      html += '<div class="movie-card"' + clique + ' title="' + titulo + '">'
        + (poster
            ? '<img class="movie-card-poster" src="' + poster + '" alt="' + titulo
              + '" loading="lazy"' + attrAcao('imgTrocarPorIrmao', null, false, 'data-act-error') + '>'
              + '<div class="movie-card-poster-placeholder" style="display:none">'
              + '<svg class="icon-svg"><use href="#i-film"></use></svg></div>'
            : '<div class="movie-card-poster-placeholder" style="display:flex">'
              + '<svg class="icon-svg"><use href="#i-film"></use></svg></div>')
        + _badgeAssistido(m)
        + '<div class="movie-card-overlay"><div class="movie-card-title">' + titulo + '</div>'
        + '<div class="movie-card-subtitle">'
        + (m.is_file ? 'arquivo solto' : (m.year ? escHtml(m.year) : 'Filme'))
        + '</div></div></div>';
    });
    return html + '</div></div>';
  }

  // Filtro por gênero do NFO: cada filme entra pelo 1º e 2º gênero do NFO.
  // É independente das tags (criadas e atribuídas na interface).
  function renderGeneroNfoView(nome) {
    const container = document.getElementById('content');
    const hero = document.getElementById('hero');
    hero.style.display = 'block';
    _heroCapa(null, null);
    document.getElementById('heroBg').style.backgroundImage = 'none';
    hero.style.background = 'linear-gradient(135deg, var(--bg2) 0%, var(--surface) 100%)';
    document.getElementById('breadcrumb').innerHTML =
      '<a data-act="loadPath" data-args="[&quot;&quot;]"><svg class="icon-svg"><use href="#i-home"></use></svg> Início</a>'
      + ' <span class="sep">›</span> <span id="generoBcNome">' + escHtml(nome) + '</span>';
    cachedFetch('/api/genero-nfo?nome=' + encodeURIComponent(nome)).then(gen => {
      if (!gen) {
        container.innerHTML = '<div class="empty-state"><div class="empty-icon">'
          + '<svg class="icon-svg"><use href="#i-error"></use></svg></div>'
          + '<h3>Gênero não encontrado</h3></div>';
        return;
      }
      document.getElementById('heroTitle').innerHTML =
        '<svg class="icon-svg"><use href="#i-film"></use></svg> ' + escHtml(gen.name);
      document.getElementById('heroDesc').innerHTML =
        '<svg class="icon-svg"><use href="#i-film"></use></svg> ' + gen.movies.length
        + (gen.movies.length === 1 ? ' filme' : ' filmes');
      container.innerHTML = gen.movies.length ? _gradeDeFilmes(gen.movies)
        : (vazioFiltro('Nenhum filme') || vazioHtml('film', 'Nenhum filme neste gênero',
            'O gênero vem do .nfo de cada filme. Troque o metadado pela ficha para mudar.'));
    });
  }

  function renderGeneroView(generoId) {
    const container = document.getElementById('content');
    const hero = document.getElementById('hero');
    hero.style.display = 'block';
    _heroCapa(null, null);
    document.getElementById('heroBg').style.backgroundImage = 'none';
    hero.style.background = 'linear-gradient(135deg, var(--bg2) 0%, var(--surface) 100%)';
    document.getElementById('breadcrumb').innerHTML =
      '<a data-act="loadPath" data-args="[&quot;&quot;]"><svg class="icon-svg"><use href="#i-home"></use></svg> Início</a>'
      + ' <span class="sep">›</span> <span id="generoBcNome">...</span>';

    cachedFetch('/api/genero?id=' + generoId).then(gen => {
      if (!gen) {
        container.innerHTML = '<div class="empty-state"><div class="empty-icon">'
          + '<svg class="icon-svg"><use href="#i-error"></use></svg></div>'
          + '<h3>Tag não encontrada</h3></div>';
        return;
      }
      document.getElementById('generoBcNome').textContent = gen.name;
      document.getElementById('heroTitle').innerHTML =
        '<svg class="icon-svg"><use href="#i-layers"></use></svg> ' + escHtml(gen.name);
      const isAdmin = podeEditarTitulos();
      document.getElementById('heroDesc').innerHTML =
        (isAdmin ? '<span class="colecao-acoes">'
          + '<button class="colecao-acao-btn"' + attrAcao('openGeneroRenomear', [gen.id, gen.name]) + '>'
          + '<svg class="icon-svg"><use href="#i-gear"></use></svg> Renomear</button>'
          + '<button class="colecao-acao-btn perigo"' + attrAcao('excluirGenero', [gen.id, gen.name]) + '>'
          + '<svg class="icon-svg"><use href="#i-trash"></use></svg> Excluir</button>'
          + '</span>' : '')
        + '<svg class="icon-svg"><use href="#i-film"></use></svg> ' + gen.movies.length
        + (gen.movies.length === 1 ? ' filme' : ' filmes');

      if (!gen.movies.length) {
        container.innerHTML = vazioFiltro('Nenhum filme') || vazioHtml('layers', 'Nenhum filme nesta tag',
          'Abra a ficha de um filme e toque em <b>Tags</b> para colocá-lo aqui.');
        return;
      }
      container.innerHTML = _gradeDeFilmes(gen.movies);
    });
  }

  // ── Modal: atribuir tags a um filme ──
  let _generoAlvo = null;

  function openGeneroFilmeModal(alvo, titulo) {
    _generoAlvo = { alvo: alvo, titulo: titulo };
    document.getElementById('generoFilmeTitulo').textContent = titulo;
    const corpo = document.getElementById('generoFilmeCorpo');
    corpo.innerHTML = '<div class="loading" style="min-height:90px"><div class="spinner"></div><span>Carregando...</span></div>';
    document.getElementById('generoFilmeMsg').innerHTML = '';
    document.getElementById('generoFilmeModal').classList.add('active');
    document.body.style.overflow = 'hidden';
    _invalidateCache('/api/generos');
    _invalidateCache('/api/generos/de?alvo=' + encodeURIComponent(alvo));
    Promise.all([
      cachedFetch('/api/generos'),
      cachedFetch('/api/generos/de?alvo=' + encodeURIComponent(alvo)),
    ]).then(([todos, meus]) => {
      _generoRenderChips(todos, (meus && meus.ids) || []);
    }).catch(() => {
      corpo.innerHTML = '<div class="user-msg err">Falha ao carregar tags.</div>';
    });
  }

  function _generoRenderChips(todos, meusIds) {
    const corpo = document.getElementById('generoFilmeCorpo');
    let chips = '';
    todos.forEach(g => {
      const on = meusIds.includes(g.id);
      chips += '<button class="genero-chip' + (on ? ' on' : '') + '"'
        + attrAcao('_generoToggleChip', [{$: 'this'}, g.id]) + '>' + escHtml(g.nome) + '</button>';
    });
    corpo.innerHTML = (todos.length
        ? '<div class="genero-chips">' + chips + '</div>'
        : '<p class="colecao-dica">Nenhuma tag criada ainda — crie a primeira abaixo.</p>')
      + '<div class="genero-nova-linha">'
      + '<input id="generoNovoNome" type="text" maxlength="40" placeholder="Nova tag...">'
      + '<button class="rclone-action-btn" data-act="_generoCriarEDar">Criar</button>'
      + '</div>'
      + '<div class="colecao-passos"><span></span>'
      + '<button class="rclone-action-btn primary" data-act="closeGeneroFilmeModal">Pronto</button>'
      + '</div>';
    corpo.dataset.meus = JSON.stringify(meusIds);
  }

  function _generoToggleChip(chip, id) {
    const corpo = document.getElementById('generoFilmeCorpo');
    const meus = JSON.parse(corpo.dataset.meus || '[]');
    const i = meus.indexOf(id);
    if (i >= 0) { meus.splice(i, 1); chip.classList.remove('on'); }
    else { meus.push(id); chip.classList.add('on'); }
    corpo.dataset.meus = JSON.stringify(meus);
  }

  function _generoCriarEDar() {
    const input = document.getElementById('generoNovoNome');
    const nome = (input.value || '').trim();
    if (!nome) return;
    fetch('/api/generos/create', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ nome: nome }),
    }).then(r => r.json()).then(data => {
      if (data.status !== 'ok') {
        document.getElementById('generoFilmeMsg').innerHTML =
          '<div class="user-msg err">' + escHtml(data.error || 'Erro.') + '</div>';
        return;
      }
      const corpo = document.getElementById('generoFilmeCorpo');
      const meus = JSON.parse(corpo.dataset.meus || '[]');
      if (!meus.includes(data.id)) meus.push(data.id);
      input.value = '';
      // Recarrega a lista para incluir a tag nova já marcada.
      _invalidateCache('/api/generos');
      cachedFetch('/api/generos').then(todos => _generoRenderChips(todos, meus));
      _sidebarGenerosRefresh();
    }).catch(() => {
      document.getElementById('generoFilmeMsg').innerHTML =
        '<div class="user-msg err">Falha de conexão.</div>';
    });
  }

  function closeGeneroFilmeModal() {
    const corpo = document.getElementById('generoFilmeCorpo');
    const meus = JSON.parse(corpo.dataset.meus || '[]');
    if (_generoAlvo) {
      fetch('/api/generos/atribuir', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ alvo: _generoAlvo.alvo, generos: meus }),
      }).then(r => r.json()).then(data => {
        if (data.status === 'ok') {
          showToast('✅ ' + data.message, 'success');
          (JSON.parse(document.getElementById('generoFilmeCorpo').dataset.meus || '[]'))
            .forEach(gid => _invalidateCache('/api/genero?id=' + gid));
          _invalidateCache('/api/genres');
          _invalidateCache('/api/all-movies');
        _invalidateCache('/api/all-shows');
        } else showToast('Erro: ' + (data.error || 'falha'), 'error');
      }).catch(() => showToast('Erro ao salvar tags', 'error'));
    }
    document.getElementById('generoFilmeModal').classList.remove('active');
    document.body.style.overflow = '';
    _generoAlvo = null;
    loadSidebarGenres(true);
    // Se estamos numa tag ou no A-Z, recarrega para refletir mudanças.
    if (currentPath && currentPath.indexOf(GENERO_PREFIXO) === 0) loadPath(currentPath, true);
  }
  document.getElementById('generoFilmeModal').addEventListener('click', function(e) {
    if (e.target === this) closeGeneroFilmeModal();
  });

  // ── Modal: criar tag (barra lateral) ──
  function openGeneroNovoModal() {
    document.getElementById('generoNovoInput').value = '';
    document.getElementById('generoNovoMsg').innerHTML = '';
    document.getElementById('generoNovoModal').classList.add('active');
    document.body.style.overflow = 'hidden';
    setTimeout(() => document.getElementById('generoNovoInput').focus(), 80);
  }
  function closeGeneroNovoModal() {
    document.getElementById('generoNovoModal').classList.remove('active');
    document.body.style.overflow = '';
  }
  document.getElementById('generoNovoModal').addEventListener('click', function(e) {
    if (e.target === this) closeGeneroNovoModal();
  });
  function criarGeneroDoModal() {
    const input = document.getElementById('generoNovoInput');
    const nome = (input.value || '').trim();
    if (!nome) return;
    fetch('/api/generos/create', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ nome: nome }),
    }).then(r => r.json()).then(data => {
      if (data.status !== 'ok') {
        document.getElementById('generoNovoMsg').innerHTML =
          '<div class="user-msg err">' + escHtml(data.error || 'Erro.') + '</div>';
        return;
      }
      closeGeneroNovoModal();
      showToast('✅ ' + data.message, 'success');
      _invalidateCache('/api/generos');
      loadSidebarGenres(true);
    }).catch(() => {
      document.getElementById('generoNovoMsg').innerHTML =
        '<div class="user-msg err">Falha de conexão.</div>';
    });
  }

  function _sidebarGenerosRefresh() { loadSidebarGenres(true); }

  function openGeneroRenomear(id, nomeAtual) {
    _confirmarGenericoComInput('Renomear tag', nomeAtual, function(novoNome) {
      if (!novoNome || novoNome === nomeAtual) return;
      fetch('/api/generos/renomear', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ id: id, nome: novoNome }),
      }).then(r => r.json()).then(data => {
        if (data.status === 'ok') {
          showToast('✅ ' + data.message, 'success');
          _invalidateCache('/api/genero?id=' + id);
          _invalidateCache('/api/generos');
          _invalidateCache('/api/genres');
          loadPath(GENERO_PREFIXO + id, true); loadSidebarGenres(true);
        }
        else showToast('Erro: ' + (data.error || 'falha'), 'error');
      }).catch(() => showToast('Erro ao renomear', 'error'));
    });
  }

  function excluirGenero(id, nome) {
    _confirmarGenerico('Excluir tag?',
      'A tag "' + nome + '" vai embora. Os filmes não são tocados.',
      function() {
        fetch('/api/generos/delete', {
          method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ id: id }),
        }).then(r => r.json()).then(data => {
          if (data.status === 'ok') {
          showToast('✅ ' + data.message, 'success');
          _invalidateCache('/api/genero?id=' + id);
          _invalidateCache('/api/generos');
          _invalidateCache('/api/genres');
          loadPath(''); loadSidebarGenres(true);
        }
          else showToast('Erro: ' + (data.error || 'falha'), 'error');
        }).catch(() => showToast('Erro ao excluir tag', 'error'));
      });
  }

  // ==================== PERFIL INFANTIL ====================
  // Interruptor com rótulo claro: "Perfil infantil" + ON/OFF. O mesmo
  // componente serve para a ficha do filme e para a página da série
  // (na série, marcar vale para a série inteira — todas as temporadas).
  function switchInfantilHtml(alvo, ativo, rotulo, nota) {
    return '<span class="switch-infantil" data-act="toggleInfantil" data-args="[{&quot;$&quot;:&quot;this&quot;}]">'
      + '<span class="switch-texto">'
      + '<span class="switch-rotulo">' + escHtml(rotulo || 'Perfil infantil') + '</span>'
      + (nota ? '<span class="switch-nota">' + escHtml(nota) + '</span>' : '')
      + '</span>'
      + '<span class="switch-track' + (ativo ? ' on' : '') + '" data-alvo="' + escHtml(alvo) + '" '
      + 'role="switch" aria-checked="' + (ativo ? 'true' : 'false') + '">'
      + '<span class="switch-knob"></span></span>'
      + '<span class="switch-estado">' + (ativo ? 'Sim' : 'Não') + '</span>'
      + '</span>';
  }

  function toggleInfantil(switchEl) {
    const raiz = switchEl.closest('.switch-infantil') || switchEl;
    const track = raiz.querySelector('.switch-track');
    const alvo = track.dataset.alvo;
    if (!alvo) return;
    const on = !track.classList.contains('on');
    raiz.style.pointerEvents = 'none';
    fetch('/api/infantil/marcar', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ alvo: alvo, on: on }),
    }).then(r => r.json()).then(data => {
      if (data.status === 'ok') {
        track.classList.toggle('on', data.on);
        track.setAttribute('aria-checked', data.on ? 'true' : 'false');
        const estado = raiz.querySelector('.switch-estado');
        if (estado) estado.textContent = data.on ? 'Sim' : 'Não';
        showToast((data.on ? '👶 No perfil infantil' : 'Fora do perfil infantil'), 'success');
        _invalidateCache('/api/all-movies');
        _invalidateCache('/api/all-shows');
        _invalidateCache('/api/recent-movies');
        _invalidateCache('/api/genres');
        _invalidateCache('/api/series');
      } else {
        showToast('Erro: ' + (data.error || 'falha'), 'error');
      }
    }).catch(() => showToast('Erro ao marcar', 'error'))
      .finally(() => { raiz.style.pointerEvents = ''; });
  }

  // ── Controles em pílula da ficha do filme ──────────────────
  // Mesma casca do interruptor do perfil infantil. "Já assisti" é interruptor
  // de verdade (marca/desmarca); "Tags" é um botão com a contagem que abre o
  // modal. Assim os dois deixam de parecer botõezinhos soltos na linha.

  function switchAssistidoHtml(folderPath, assistido) {
    return '<span class="pill-acao" data-act="toggleAssistido" data-args="[{&quot;$&quot;:&quot;this&quot;}]">'
      + '<span class="switch-texto">'
      + '<span class="switch-rotulo">Já assisti</span>'
      + '<span class="switch-nota">' + (assistido ? 'Fora do continuar' : 'Marcar como visto') + '</span>'
      + '</span>'
      + '<span class="switch-track' + (assistido ? ' on' : '') + '" data-alvo="' + escHtml(folderPath) + '" '
      + 'role="switch" aria-checked="' + (assistido ? 'true' : 'false') + '">'
      + '<span class="switch-knob"></span></span>'
      + '<span class="switch-estado">' + (assistido ? 'Sim' : 'Não') + '</span>'
      + '</span>';
  }

  // Repinta o interruptor a partir de um estado conhecido — o /api/progress
  // que a ficha já buscava corrige um cache velho do movie-detail.
  function _pintarAssistido(raiz, on) {
    if (!raiz) return;
    const track = raiz.querySelector('.switch-track');
    if (track) {
      track.classList.toggle('on', on);
      track.setAttribute('aria-checked', on ? 'true' : 'false');
    }
    const estado = raiz.querySelector('.switch-estado');
    if (estado) estado.textContent = on ? 'Sim' : 'Não';
    const nota = raiz.querySelector('.switch-nota');
    if (nota) nota.textContent = on ? 'Fora do continuar' : 'Marcar como visto';
  }

  // Selo "assistido" dos cards: verde no canto do poster. O estado vem do
  // servidor (watch_progress encerrado) em todas as listagens — A-Z, home,
  // coleções, TAGs e arquivos da ficha.
  function _badgeAssistido(m) {
    return (m && m.watched)
      ? '<div class="movie-card-assistido" title="Já assistido">'
        + '<svg class="icon-svg"><use href="#i-check"></use></svg></div>'
      : '';
  }

  // Tira o filme da fileira "Continuar Assistindo" sem esperar a home recarregar.
  function _removerDoContinueAssistindo(folderPath) {
    const cwSection = document.getElementById('continueWatchingSection');
    if (!cwSection || cwSection.style.display === 'none') return;
    const cards = cwSection.querySelectorAll('.movie-card');
    for (let i = 0; i < cards.length; i++) {
      // o card guarda o caminho em data-args (JSON); a serie usa o caminho codificado
      const alvo = String((function () {
        try { return JSON.parse(cards[i].getAttribute('data-args') || '[]')[0] || ''; } catch (e) { return ''; }
      })());
      if (alvo.indexOf(folderPath) !== -1
          || alvo.indexOf(encodeURIComponent(folderPath)) !== -1) {
        cards[i].remove();
        break;
      }
    }
    if (cwSection.querySelectorAll('.movie-card').length === 0) {
      cwSection.style.display = 'none';
    }
  }

  function toggleAssistido(pillEl) {
    const raiz = pillEl.closest('.pill-acao') || pillEl;
    const track = raiz.querySelector('.switch-track');
    const alvo = track && track.dataset.alvo;
    if (!alvo) return;
    const on = !track.classList.contains('on');
    raiz.style.pointerEvents = 'none';
    fetch('/api/watched', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: alvo, on: on }),
    }).then(r => r.json()).then(data => {
      if (data.status === 'ok') {
        _pintarAssistido(raiz, data.watched);
        if (data.watched) {
          const actionsEl = document.querySelector('.movie-info-actions');
          const resumeBtn = actionsEl && actionsEl.querySelector('.btn-resume');
          if (resumeBtn) resumeBtn.remove();
        }
        showToast(data.watched ? '✔ Marcado como assistido' : 'Fora de assistidos', 'success');
        // O selo de assistido aparece em TODAS as listagens (A-Z, home,
        // coleções, TAGs, series) — invalida o cache inteiro na vez seguinte.
        try {
          for (var k in _frontCache) { delete _frontCache[k]; }
        } catch (e) { /* _frontCache indisponivel */ }
        if (data.watched) _removerDoContinueAssistindo(alvo);
      } else {
        showToast('Erro: ' + (data.error || 'falha'), 'error');
      }
    }).catch(() => showToast('Erro ao marcar', 'error'))
      .finally(() => { raiz.style.pointerEvents = ''; });
  }

  function pillCapaHtml(alvo, titulo) {
    return '<button class="pill-acao pill-acao-btn"'
      + attrAcao('openCapaModal', [alvo, titulo]) + ' title="Escolher capa e sinopse no TMDB">'
      + '<span class="pill-acao-icone"><svg class="icon-svg"><use href="#i-film"></use></svg></span>'
      + '<span class="switch-texto"><span class="switch-rotulo">Capa e sinopse</span>'
      + '<span class="switch-nota">Editar</span></span>'
      + '</button>';
  }

  function pillTagsHtml(alvo, titulo, tags) {
    const n = (tags || []).length;
    const nota = n === 0 ? 'Sem tags' : (n + (n === 1 ? ' tag' : ' tags'));
    return '<button class="pill-acao pill-acao-btn"'
      + attrAcao('openGeneroFilmeModal', [alvo, titulo]) + ' title="Tags do filme">'
      + '<span class="pill-acao-icone"><svg class="icon-svg"><use href="#i-layers"></use></svg></span>'
      + '<span class="switch-texto"><span class="switch-rotulo">Tags</span>'
      + '<span class="switch-nota">' + escHtml(nota) + '</span></span>'
      + '</button>';
  }

  function genreIcon(name) {
    const icons = {
      'terror': '<svg class="icon-svg"><use href="#i-ghost"></use></svg>', 'horror': '<svg class="icon-svg"><use href="#i-ghost"></use></svg>',
      'comedia': '<svg class="icon-svg"><use href="#i-smile"></use></svg>', 'comédia': '<svg class="icon-svg"><use href="#i-smile"></use></svg>',
      'acao': '<svg class="icon-svg"><use href="#i-zap"></use></svg>', 'acção': '<svg class="icon-svg"><use href="#i-zap"></use></svg>', 'ação': '<svg class="icon-svg"><use href="#i-zap"></use></svg>',
      'drama': '<svg class="icon-svg"><use href="#i-frown"></use></svg>',
      'ficcao': '<svg class="icon-svg"><use href="#i-rocket"></use></svg>', 'ficção': '<svg class="icon-svg"><use href="#i-rocket"></use></svg>', 'sci-fi': '<svg class="icon-svg"><use href="#i-rocket"></use></svg>',
      'shows': '<svg class="icon-svg"><use href="#i-music"></use></svg>', 'series': '<svg class="icon-svg"><use href="#i-music"></use></svg>', 'séries': '<svg class="icon-svg"><use href="#i-music"></use></svg>',
      'documentario': '<svg class="icon-svg"><use href="#i-video"></use></svg>', 'documentário': '<svg class="icon-svg"><use href="#i-video"></use></svg>',
      'romance': '<svg class="icon-svg"><use href="#i-heart"></use></svg>',
      'aventura': '<svg class="icon-svg"><use href="#i-map"></use></svg>',
      'animacao': '<svg class="icon-svg"><use href="#i-palette"></use></svg>', 'animação': '<svg class="icon-svg"><use href="#i-palette"></use></svg>',
      'suspense': '<svg class="icon-svg"><use href="#i-eye"></use></svg>',
      'trash': '<svg class="icon-svg"><use href="#i-skull"></use></svg>',
      'acervo': '<svg class="icon-svg"><use href="#i-book"></use></svg>',
    };
    const key = name.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '');
    return icons[key] || '<svg class="icon-svg"><use href="#i-film"></use></svg>';
  }

