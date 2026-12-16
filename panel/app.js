/* Panel de casa: tiempo, Renfe, autobuses EMT y temporizadores, en columnas que se ven de dos en dos
   y se avanzan deslizando. Sin peticiones de red: la app nativa llama a window.panel.update(datos),
   y el panel le habla por window.PanelNative (columnas visibles y temporizadores).
   Compatible con Chrome 80 o superior; sin dependencias ni paso de compilación. */
(function () {
  'use strict';

  var STALE_MS = 3 * 60 * 1000;
  /** Tras desplazar la lista de trenes, vuelve arriba sola pasado este tiempo sin tocarla. */
  var SCROLL_RESET_MS = 30 * 1000;
  /** Deslizamiento mínimo, en px CSS, para cambiar de columnas. */
  var SWIPE_PX = 80;
  /** Ancho relativo de cada columna cuando se ve con otra. */
  var COL_WEIGHT = { meteo: 44, renfe: 56, emt: 56, timers: 50 };
  var TIMER_PRESETS_MIN = [1, 2, 3, 5, 10, 15, 20, 30, 45, 60];
  var MAX_TIMERS = 6;
  var LEAVING_GRACE_MS = 60 * 1000;
  var DAYS = ['domingo', 'lunes', 'martes', 'miércoles', 'jueves', 'viernes', 'sábado'];
  var MONTHS = ['enero', 'febrero', 'marzo', 'abril', 'mayo', 'junio', 'julio', 'agosto', 'septiembre', 'octubre', 'noviembre', 'diciembre'];

  var state = { data: null, receivedAt: 0 };
  var $ = function (id) { return document.getElementById(id); };

  // ---------- utilidades DOM: solo se toca lo que cambia ----------

  function setText(el, text) {
    if (el.textContent !== text) el.textContent = text;
  }
  function setHtmlOnce(el, key, html) {
    if (el.getAttribute('data-key') !== key) {
      el.innerHTML = html;
      el.setAttribute('data-key', key);
    }
  }
  function setClass(el, cls) {
    if (el.className !== cls) el.className = cls;
  }
  function setHidden(el, hidden) {
    if (el.hidden !== hidden) el.hidden = hidden;
  }
  function setStyle(el, prop, value) {
    if (el.style[prop] !== value) el.style[prop] = value;
  }
  function make(tag, cls, parent) {
    var el = document.createElement(tag);
    if (cls) el.className = cls;
    if (parent) parent.appendChild(el);
    return el;
  }
  function capitalize(s) { return s.charAt(0).toUpperCase() + s.slice(1); }
  function pad(n) { return n < 10 ? '0' + n : String(n); }
  function hhmm(ms) { var d = new Date(ms); return pad(d.getHours()) + ':' + pad(d.getMinutes()); }
  function deg(t) { return Math.round(t) + '°'; }
  function mm(v) { return v > 0 ? String(Math.round(v * 10) / 10).replace('.', ',') + ' mm' : ''; }

  // ---------- reloj ----------

  function renderClock() {
    var d = new Date();
    setText($('clock-time'), pad(d.getHours()) + ':' + pad(d.getMinutes()));
    setText($('clock-date'), capitalize(DAYS[d.getDay()]) + ', ' + d.getDate() + ' de ' + MONTHS[d.getMonth()]);
  }

  function scheduleClock() {
    renderClock();
    var now = new Date();
    var wait = 60000 - (now.getSeconds() * 1000 + now.getMilliseconds()) + 50;
    setTimeout(scheduleClock, wait);
  }

  // ---------- meteo ----------

  var hourNodes = [];
  var dayNodes = [];

  function buildMeteo() {
    var hours = $('hours');
    for (var i = 0; i < 6; i++) {
      var h = make('div', 'hour', hours);
      hourNodes.push({ time: make('div', 'h-time', h), icon: make('div', 'h-icon', h), temp: make('div', 'h-temp', h), rain: make('div', 'h-rain', h), root: h });
    }
    var days = $('days');
    for (var j = 0; j < 4; j++) {
      var d = make('div', 'day', days);
      dayNodes.push({ name: make('div', 'd-name', d), icon: make('div', 'd-icon', d), max: make('div', 'd-max', d), min: make('div', 'd-min', d), rain: make('div', 'd-rain', d), root: d });
    }
  }

  function dayName(iso, index) {
    if (index === 0) return 'hoy';
    if (index === 1) return 'mañana';
    var p = iso.split('-');
    var d = new Date(Number(p[0]), Number(p[1]) - 1, Number(p[2]));
    return DAYS[d.getDay()];
  }

  function renderMeteo(meteo, status) {
    var msg = $('meteo-msg');
    var none = !meteo;
    setHidden($('hours'), none);
    setHidden($('days'), none);
    setHidden($('now-temp'), none);
    if (none) {
      setText(msg, (status && status.message) || 'Cargando el tiempo…');
      setHidden(msg, false);
      return;
    }
    setText(msg, (status && status.message) || '');
    setHidden(msg, !(status && status.message));
    var cur = meteo.current;
    setText($('now-temp'), cur ? deg(cur.temp) : '--°');
    setHtmlOnce($('now-icon'), cur ? cur.symbol : '', cur ? window.weatherIcon(cur.symbol) : '');

    for (var i = 0; i < hourNodes.length; i++) {
      var n = hourNodes[i];
      var h = meteo.hours[i];
      setHidden(n.root, !h);
      if (!h) continue;
      setText(n.time, hhmm(h.time).slice(0, 2) + 'h');
      setHtmlOnce(n.icon, h.symbol, window.weatherIcon(h.symbol));
      setText(n.temp, deg(h.temp));
      setText(n.rain, mm(h.precip));
    }
    for (var j = 0; j < dayNodes.length; j++) {
      var dn = dayNodes[j];
      var d = meteo.days[j];
      setHidden(dn.root, !d);
      if (!d) continue;
      setText(dn.name, dayName(d.date, j));
      setHtmlOnce(dn.icon, d.symbol, window.weatherIcon(d.symbol));
      setText(dn.max, deg(d.max));
      setText(dn.min, deg(d.min));
      setText(dn.rain, mm(d.precip));
    }
  }

  // ---------- Renfe ----------

  var blockNodes = [];
  var blockShape = '';

  function buildBlocks(board) {
    var shape = board.mode + '|' + board.blocks.map(function (b) { return b.title + ':' + b.show; }).join('|');
    if (shape === blockShape) return;
    blockShape = shape;
    var root = $('blocks');
    root.innerHTML = '';
    blockNodes = board.blocks.map(function (b) {
      var el = make('div', 'block', root);
      var title = make('div', 'b-title', el);
      title.textContent = b.title;
      setHidden(title, board.mode === 'B');
      var rows = make('div', 'b-rows', el);
      var more = make('div', 'b-more', el);
      more.hidden = true;
      var rowNodes = [];
      for (var i = 0; i < b.show; i++) {
        var r = make('div', 'train', rows);
        var min = make('div', 't-min', r);
        var line = make('div', 't-line', r);
        var info = make('div', 't-info', r);
        rowNodes.push({ root: r, min: min, line: line, dest: make('div', 't-dest', info), stateEl: make('div', 't-state', info) });
      }
      return { rows: rowNodes, list: rows, more: more };
    });
  }

  // ---------- desplazamiento de la lista de trenes ----------

  var scrollTimer = 0;
  var hintTimer = 0;

  /** Listas desplazables: bloques de Renfe y paradas de la EMT. */
  function scrollBlocks() { return blockNodes.concat(emtNodes); }

  /** «▾ 3 más» si quedan trenes por debajo de lo visible. Lee el layout: solo al pintar o al dejar de desplazar. */
  function renderMoreHints() {
    var all = scrollBlocks();
    for (var b = 0; b < all.length; b++) {
      var node = all[b];
      // Columna oculta: no hay layout que medir.
      if (node.list.clientHeight === 0) continue;
      var bottom = node.list.scrollTop + node.list.clientHeight;
      var hidden = 0;
      for (var i = 0; i < node.rows.length; i++) {
        var r = node.rows[i].root;
        if (r.className.indexOf('empty') < 0 && r.offsetTop + r.offsetHeight > bottom + 2) hidden++;
      }
      setText(node.more, '▾ ' + hidden + ' más');
      setHidden(node.more, hidden === 0);
    }
  }

  function scrollAllToTop() {
    var all = scrollBlocks();
    for (var b = 0; b < all.length; b++) {
      if (all[b].list.scrollTop !== 0) all[b].list.scrollTop = 0;
    }
    renderMoreHints();
  }

  // El evento scroll no burbujea: se escucha en fase de captura para todas las listas.
  document.addEventListener('scroll', function () {
    clearTimeout(scrollTimer);
    scrollTimer = setTimeout(scrollAllToTop, SCROLL_RESET_MS);
    clearTimeout(hintTimer);
    hintTimer = setTimeout(renderMoreHints, 200);
  }, { capture: true, passive: true });

  function minutesHtml(train, now) {
    var diff = train.predicted - now;
    if (diff <= 30000) return { key: 'now', html: '<span class="now-word">ahora</span>' };
    var m = Math.floor(diff / 60000);
    if (m < 1) return { key: 'now', html: '<span class="now-word">ahora</span>' };
    if (m >= 60) return { key: 'h' + hhmm(train.predicted), html: hhmm(train.predicted) };
    return { key: 'm' + m, html: m + '<small>min</small>' };
  }

  function trainState(train, realtimeOk) {
    if (train.canceled) return { text: 'Suprimido', cls: '' };
    if (!realtimeOk || !train.realtime) return { text: 'Horario teórico · ' + hhmm(train.scheduled), cls: 'theory' };
    if (train.delayMin <= 0) return { text: 'Puntual · ' + hhmm(train.scheduled), cls: 'ok' };
    var cls = train.delayMin >= 5 ? 'verylate' : 'late';
    return { text: '+' + train.delayMin + ' min · prevista ' + hhmm(train.scheduled), cls: cls };
  }

  function renderRenfe(board, status, now) {
    var msg = $('renfe-msg');
    setHidden($('blocks'), !board);
    if (!board) {
      setText($('station'), 'Cercanías');
      $('blocks').innerHTML = '';
      blockShape = '';
      setText(msg, (status && status.message) || 'Cargando trenes…');
      setHidden(msg, false);
      setHidden($('alerts'), true);
      return;
    }
    setText($('station'), board.station);
    buildBlocks(board);

    for (var b = 0; b < board.blocks.length; b++) {
      var block = board.blocks[b];
      var visible = block.trains.filter(function (t) { return t.predicted >= now - LEAVING_GRACE_MS; });
      var rows = blockNodes[b].rows;
      for (var i = 0; i < rows.length; i++) {
        var n = rows[i];
        var t = visible[i];
        if (!t) {
          setClass(n.root, 'train empty');
          setHtmlOnce(n.min, 'none', '');
          setText(n.line, '');
          setStyle(n.line, 'background', 'transparent');
          setText(n.dest, i === 0 ? 'Sin trenes próximos' : '');
          setText(n.stateEl, '');
          continue;
        }
        setClass(n.root, t.canceled ? 'train canceled' : 'train');
        var m = minutesHtml(t, now);
        setHtmlOnce(n.min, m.key, m.html);
        setText(n.line, t.line);
        setStyle(n.line, 'background', '#' + t.color);
        setStyle(n.line, 'color', '#' + t.textColor);
        setText(n.dest, t.destination);
        var st = trainState(t, board.realtimeOk);
        setText(n.stateEl, st.text);
        setClass(n.stateEl, 't-state ' + st.cls);
      }
    }

    var message = '';
    if (!board.scheduleOk) message = 'El horario descargado no tiene trenes para hoy. Se reintentará la descarga.';
    else if (status && status.message) message = status.message;
    setText(msg, message);
    setHidden(msg, !message);

    var alerts = $('alerts');
    var text = (board.alerts || []).join('  ·  ');
    setText(alerts, text);
    setHidden(alerts, !text);
    renderMoreHints();
  }

  // ---------- caducidad ----------

  /** Aviso si no llega nada en 3 minutos, o si la app deja de mandar datos al panel. */
  function renderStale(el, st, now) {
    if (!state.data || state.receivedAt === 0 || !st) {
      setHidden(el, true);
      return;
    }
    var okAt = st.okAt || 0;
    // Antes del primer dato se cuenta desde el arranque, para no avisar nada más encender.
    var since = Math.max(okAt, st.startedAt || 0);
    var stale = now - state.receivedAt > STALE_MS || (since > 0 && now - since > STALE_MS);
    if (stale) {
      setText(el, okAt > 0 ? 'Sin conexión desde ' + hhmm(okAt) : 'Sin conexión');
      setHidden(el, false);
    } else {
      setHidden(el, true);
    }
  }

  // ---------- autobuses (EMT e interurbanos) ----------

  var emtNodes = [];
  var emtShape = '';
  var BUS_GONE_MS = 30 * 1000;

  function buildEmt(emt) {
    var shape = emt.stops.map(function (s) { return s.id + ':' + s.arrivals.length; }).join('|');
    if (shape === emtShape) return;
    emtShape = shape;
    var root = $('emt-blocks');
    root.innerHTML = '';
    emtNodes = emt.stops.map(function (s) {
      var el = make('div', 'block', root);
      var title = make('div', 'b-title', el);
      var rows = make('div', 'b-rows', el);
      var more = make('div', 'b-more', el);
      more.hidden = true;
      var rowNodes = [];
      for (var i = 0; i < Math.max(1, s.arrivals.length); i++) {
        var r = make('div', 'train', rows);
        var min = make('div', 't-min', r);
        var line = make('div', 't-line bus', r);
        var info = make('div', 't-info', r);
        rowNodes.push({ root: r, min: min, line: line, dest: make('div', 't-dest', info), stateEl: make('div', 't-state', info) });
      }
      return { title: title, rows: rowNodes, list: rows, more: more };
    });
  }

  function busMinutes(a, now) {
    if (a.far) return { key: 'far', html: '+20<small>min</small>' };
    var m = Math.floor((a.arrivesAt - now) / 60000);
    if (m < 1) return { key: 'now', html: '<span class="now-word">llega</span>' };
    if (m >= 60) return { key: 'h' + hhmm(a.arrivesAt), html: hhmm(a.arrivesAt) };
    return { key: 'm' + m, html: m + '<small>min</small>' };
  }

  function distanceText(d) {
    if (d < 0) return '';
    if (d >= 1000) return 'a ' + String(Math.round(d / 100) / 10).replace('.', ',') + ' km';
    return 'a ' + d + ' m';
  }

  function renderEmt(emt, status, now) {
    var msg = $('emt-msg');
    var message = (status && status.message) || '';
    setHidden($('emt-blocks'), !emt);
    if (!emt) {
      $('emt-blocks').innerHTML = '';
      emtShape = '';
      emtNodes = [];
      setText(msg, message || 'Cargando autobuses…');
      setHidden(msg, false);
      return;
    }
    buildEmt(emt);
    for (var b = 0; b < emt.stops.length; b++) {
      var stop = emt.stops[b];
      var node = emtNodes[b];
      setText(node.title, stop.name + ' (' + stop.number + ')' + (stop.message ? ' · ' + stop.message : ''));
      var visible = stop.arrivals.filter(function (a) { return a.far || a.arrivesAt >= now - BUS_GONE_MS; });
      for (var i = 0; i < node.rows.length; i++) {
        var n = node.rows[i];
        var a = visible[i];
        if (!a) {
          setClass(n.root, 'train empty');
          setHtmlOnce(n.min, 'none', '');
          setText(n.line, '');
          setClass(n.line, 't-line bus none');
          setText(n.dest, i === 0 ? (stop.okAt > 0 ? 'Sin autobuses próximos' : 'Consultando…') : '');
          setText(n.stateEl, '');
          continue;
        }
        setClass(n.root, 'train');
        var m = busMinutes(a, now);
        setHtmlOnce(n.min, m.key, m.html);
        setText(n.line, a.line);
        setClass(n.line, a.line.charAt(0) === 'N' ? 't-line bus night' : 't-line bus');
        setText(n.dest, a.destination);
        setText(n.stateEl, a.far ? 'Sin estimación todavía' : distanceText(a.distance));
        setClass(n.stateEl, 't-state theory');
      }
    }
    setText(msg, message);
    setHidden(msg, !message);
    renderMoreHints();
  }

  // ---------- temporizadores ----------

  var timerShape = '';
  var timerNodes = [];
  var presetButtons = [];
  var tickTimer = 0;

  function native() { return window.PanelNative || null; }

  function button(cls, text, parent, onClick) {
    var b = make('button', cls, parent);
    b.type = 'button';
    b.textContent = text;
    b.addEventListener('click', onClick);
    return b;
  }

  function buildPresets() {
    var root = $('timer-presets');
    presetButtons = TIMER_PRESETS_MIN.map(function (m) {
      return button('preset', m < 60 ? m + ' min' : '1 h', root, function () {
        if (native()) native().startTimer(m * 60);
      });
    });
  }

  function durationText(ms) {
    var s = Math.round(ms / 1000);
    var h = Math.floor(s / 3600);
    var m = Math.floor((s % 3600) / 60);
    if (h > 0) return h + ' h' + (m > 0 ? ' ' + m + ' min' : '');
    if (m > 0) return m + ' min' + (s % 60 ? ' ' + (s % 60) + ' s' : '');
    return s + ' s';
  }

  function clockText(ms) {
    var s = Math.max(0, Math.ceil(ms / 1000));
    var h = Math.floor(s / 3600);
    var m = Math.floor((s % 3600) / 60);
    return (h > 0 ? h + ':' + pad(m) : String(m)) + ':' + pad(s % 60);
  }

  function buildTimers(timers) {
    var shape = timers.map(function (t) { return t.id + (t.ringing ? 'r' : ''); }).join('|');
    if (shape === timerShape) return;
    timerShape = shape;
    var root = $('timer-list');
    root.innerHTML = '';
    timerNodes = timers.map(function (t) {
      var row = make('div', t.ringing ? 'timer ringing' : 'timer', root);
      var left = make('div', 'tm-left', row);
      var time = make('div', 'tm-time', left);
      var label = make('div', 'tm-label', left);
      if (t.ringing) {
        button('tm-btn stop', 'Parar', row, function () { if (native()) native().stopRinging(); });
        button('tm-btn', '+1 min', row, function () { if (native()) native().addToTimer(t.id, 60); });
      } else {
        button('tm-btn', '+1 min', row, function () { if (native()) native().addToTimer(t.id, 60); });
        button('tm-btn', '✕', row, function () { if (native()) native().cancelTimer(t.id); });
      }
      return { time: time, label: label };
    });
  }

  function renderTimers(timers, now) {
    buildTimers(timers);
    for (var i = 0; i < timers.length; i++) {
      var t = timers[i];
      setText(timerNodes[i].time, t.ringing ? '0:00' : clockText(t.endsAt - now));
      setText(timerNodes[i].label, (t.ringing ? '¡Terminado! · ' : 'Termina a las ' + hhmm(t.endsAt) + ' · ') + 'de ' + durationText(t.duration));
    }
    setHidden($('timer-empty'), timers.length > 0);
    var full = timers.length >= MAX_TIMERS;
    for (var j = 0; j < presetButtons.length; j++) {
      if (presetButtons[j].disabled !== full) presetButtons[j].disabled = full;
    }
    ensureTick(timers);
  }

  /** Cuenta atrás por segundos solo con la columna a la vista y algún temporizador en marcha. */
  function ensureTick(timers) {
    var running = timers.some(function (t) { return !t.ringing; });
    var need = running && visibleCols.indexOf('timers') >= 0;
    if (need && !tickTimer) {
      tickTimer = setInterval(function () { renderTimers((state.data && state.data.timers) || [], Date.now()); }, 1000);
    } else if (!need && tickTimer) {
      clearInterval(tickTimer);
      tickTimer = 0;
    }
  }

  // ---------- columnas y deslizamiento ----------

  var colOrder = ['meteo', 'renfe'];
  var colStart = 0;
  var colKey = '';
  var visibleCols = ['meteo', 'renfe'];

  function clampStart(start, count) { return Math.max(0, Math.min(start, Math.max(0, count - 2))); }

  function applyColumns() {
    colStart = clampStart(colStart, colOrder.length);
    visibleCols = colOrder.slice(colStart, colStart + 2);
    var sections = document.querySelectorAll('[data-col]');
    for (var i = 0; i < sections.length; i++) {
      var sec = sections[i];
      var idx = visibleCols.indexOf(sec.getAttribute('data-col'));
      setHidden(sec, idx < 0);
      if (idx >= 0) {
        setStyle(sec, 'order', String(idx));
        var cls = sec.getAttribute('data-class');
        setClass(sec, cls + (idx === 0 && visibleCols.length > 1 ? ' left' : ''));
      }
    }
    var template = visibleCols.length > 1 ? visibleCols.map(function (c) { return (COL_WEIGHT[c] || 50) + 'fr'; }).join(' ') : '1fr';
    setStyle($('panel'), 'gridTemplateColumns', template);
    renderDots();
  }

  function renderDots() {
    var dots = $('dots');
    var pages = Math.max(1, colOrder.length - 1);
    setHidden(dots, colOrder.length <= 2);
    if (dots.childNodes.length !== pages) {
      dots.innerHTML = '';
      for (var i = 0; i < pages; i++) make('span', 'dot', dots);
    }
    for (var j = 0; j < pages; j++) setClass(dots.childNodes[j], j === colStart ? 'dot on' : 'dot');
  }

  function notifyColumns() {
    if (native()) native().columnsShown(visibleCols.join(','), colStart);
  }

  function moveColumns(delta) {
    var next = clampStart(colStart + delta, colOrder.length);
    if (next === colStart) return;
    colStart = next;
    applyColumns();
    notifyColumns();
    renderAll();
  }

  var touch = null;
  document.addEventListener('touchstart', function (e) {
    touch = e.touches.length === 1 ? { x: e.touches[0].clientX, y: e.touches[0].clientY, t: Date.now() } : null;
  }, { passive: true });
  document.addEventListener('touchend', function (e) {
    if (!touch || e.changedTouches.length !== 1) return;
    var dx = e.changedTouches[0].clientX - touch.x;
    var dy = e.changedTouches[0].clientY - touch.y;
    var quick = Date.now() - touch.t < 1000;
    touch = null;
    // Solo gestos claramente horizontales: desplazar una lista de trenes en vertical no cambia de columnas.
    if (quick && Math.abs(dx) > SWIPE_PX && Math.abs(dx) > 1.5 * Math.abs(dy)) moveColumns(dx < 0 ? 1 : -1);
  }, { passive: true });

  // ---------- ciclo ----------

  function renderAll() {
    var now = Date.now();
    var d = state.data || {};
    renderMeteo(d.meteo || null, d.meteoStatus);
    renderRenfe(d.renfe || null, d.renfeStatus, now);
    renderEmt(d.emt || null, d.emtStatus, now);
    renderTimers(d.timers || [], now);
    renderStale($('stale'), d.renfeStatus, now);
    renderStale($('emt-stale'), d.emt && !(d.emtStatus && d.emtStatus.message) ? d.emtStatus : null, now);
  }

  window.panel = {
    /** Recibe el estado completo desde la app. Acepta objeto o cadena JSON. */
    update: function (data) {
      state.data = typeof data === 'string' ? JSON.parse(data) : data;
      state.receivedAt = Date.now();
      var order = state.data.columns || ['meteo', 'renfe'];
      // Columnas cambiadas en ajustes (o primer dato): se toma la posición guardada por la app.
      if (order.join(',') !== colKey) {
        colKey = order.join(',');
        colOrder = order;
        colStart = state.data.columnStart || 0;
        applyColumns();
        notifyColumns();
      }
      renderAll();
    },
  };

  buildMeteo();
  buildPresets();
  applyColumns();
  scheduleClock();
  renderAll();
  // La cuenta atrás se recalcula en local cada 30 s, sin tráfico de red.
  setInterval(renderAll, 30000);
})();
