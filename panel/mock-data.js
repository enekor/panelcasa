/* Datos de ejemplo para dev.html. Parámetros en la URL:
   ?mode=A|B   modo de presentación (A por defecto)
   &rt=0       sin tiempo real (horario teórico)
   &stale=1    sin conexión desde hace 10 min
   &alerts=1   con avisos
   &empty=1    sin datos todavía
   &n=8        trenes por bloque (más de los que caben: la lista se desplaza)
   &cols=…     orden de columnas (meteo,renfe,emt,timers por defecto)
   &col=1      primera columna visible (deslizar con el ratón no funciona: usar este parámetro)
   &timers=1   con temporizadores en marcha y uno sonando
   &noemt=1    sin paradas de autobús registradas */
(function () {
  'use strict';
  var q = {};
  location.search.replace(/^\?/, '').split('&').forEach(function (kv) {
    if (!kv) return;
    var p = kv.split('=');
    q[p[0]] = decodeURIComponent(p[1] || '');
  });

  var now = Date.now();
  var MIN = 60000;
  var rt = q.rt !== '0';

  function train(id, line, color, text, dest, inMin, delay, opts) {
    opts = opts || {};
    var scheduled = now + inMin * MIN;
    return {
      tripId: id, line: line, color: color, textColor: text, destination: dest,
      scheduled: scheduled, predicted: scheduled + (rt ? delay : 0) * MIN,
      delayMin: rt ? delay : 0, realtime: rt && !opts.noRt, canceled: !!opts.canceled,
    };
  }

  var boardA = {
    station: 'Coslada', mode: 'A', realtimeOk: rt, scheduleOk: true,
    alerts: q.alerts === '1' ? ['Línea C2: trenes con retrasos de hasta 15 minutos por una avería en Vicálvaro.', 'Ascensor del andén 2 fuera de servicio.'] : [],
    blocks: [
      { title: 'Hacia Madrid-Chamartín-Clara Campoamor', show: 2, trains: [
        train('a1', 'C7', 'DE001B', 'FFFFFF', 'Madrid-Príncipe Pío', 2, 0),
        train('a2', 'C2', '00A54F', 'FFFFFF', 'Madrid-Chamartín-Clara Campoamor', 9, 3),
        train('a3', 'C7', 'DE001B', 'FFFFFF', 'Madrid-Príncipe Pío', 17, 0),
      ] },
      { title: 'Hacia Alcalá de Henares', show: 2, trains: [
        train('b1', 'C2', '00A54F', 'FFFFFF', 'Guadalajara', 5, 7),
        train('b2', 'C7', 'DE001B', 'FFFFFF', 'Alcalá de Henares', 12, 0, { canceled: true }),
        train('b3', 'C2', '00A54F', 'FFFFFF', 'Alcalá de Henares', 75, 0, { noRt: true }),
      ] },
    ],
  };

  var boardB = {
    station: 'Madrid-Atocha Cercanías', mode: 'B', realtimeOk: rt, scheduleOk: true,
    alerts: boardA.alerts,
    blocks: [{ title: 'Próximos trenes', show: 4, trains: [
      train('c1', 'C4b', '2C2A86', 'FFFFFF', 'Parla', 0, 0),
      train('c2', 'C5', 'F2B700', 'FFFFFF', 'Humanes', 3, 1),
      train('c3', 'C5', 'F2B700', 'FFFFFF', 'Móstoles-El Soto', 4, 0),
      train('c4', 'C3', '9E3EA0', 'FFFFFF', 'Madrid-Chamartín-Clara Campoamor', 6, 12),
      train('c5', 'C10', 'BCCF00', 'FFFFFF', 'Villalba', 8, 0),
    ] }],
  };

  // Con &n=…, cada bloque pide n trenes y se rellena con trenes cada 7 minutos.
  var n = Number(q.n) || 0;
  if (n > 0) {
    [boardA, boardB].forEach(function (board) {
      board.blocks.forEach(function (block, b) {
        block.show = n;
        for (var i = block.trains.length; i < n + 3; i++) {
          block.trains.push(train('x' + b + i, 'C2', '00A54F', 'FFFFFF', 'Guadalajara', 20 + i * 7, i % 3 === 0 ? 2 : 0));
        }
      });
    });
  }

  function iso(offsetDays) {
    var d = new Date(now + offsetDays * 86400000);
    return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2);
  }
  var symbols = ['partlycloudy_day', 'fair_day', 'lightrainshowers_day', 'rain', 'cloudy', 'clearsky_night'];
  var hourStart = Math.ceil(now / 3600000) * 3600000;
  var meteo = {
    updatedAt: now - 30 * MIN,
    current: { temp: 13.4, symbol: 'partlycloudy_day' },
    hours: symbols.map(function (s, i) { return { time: hourStart + i * 3600000, temp: 13 - i * 0.8, symbol: s, precip: s.indexOf('rain') >= 0 ? 0.4 : 0 }; }),
    days: [
      { date: iso(0), min: 6.2, max: 14.1, symbol: 'partlycloudy_day', precip: 0 },
      { date: iso(1), min: 5.0, max: 12.3, symbol: 'rain', precip: 6.8 },
      { date: iso(2), min: 3.1, max: 10.9, symbol: 'lightsnowshowers_day', precip: 1.2 },
      { date: iso(3), min: 4.4, max: 15.0, symbol: 'clearsky_day', precip: 0 },
    ],
  };

  function bus(line, dest, inMin, dist, far) {
    return { line: line, destination: dest, arrivesAt: now + inMin * MIN, distance: dist, far: !!far };
  }
  var emt = q.noemt === '1' ? null : { stops: [
    { id: '6_72', number: '72', name: 'Cibeles-Casa de América', okAt: now, message: null, arrivals: [
      bus('27', 'Plaza Castilla', 0.5, 120), bus('N2', 'Moncloa', 4, 980), bus('150', 'Virgen del Cortijo', 7, 1730),
      bus('27', 'Plaza Castilla', 12, 3100), bus('150', 'Virgen del Cortijo', 20, 0, true) ] },
    { id: '8_07901', number: '07901', name: 'Al trabajo', okAt: now, message: null, arrivals: [bus('482', 'Madrid (Oporto)', 3, -1), bus('N803', 'Madrid (Atocha)', 9, -1)] },
  ] };
  var timers = q.timers === '1' ? [
    { id: 3, duration: 5 * MIN, endsAt: now - 2000, ringing: true },
    { id: 1, duration: 10 * MIN, endsAt: now + 7 * MIN + 12000, ringing: false },
    { id: 2, duration: 90 * MIN, endsAt: now + 63 * MIN, ringing: false },
  ] : [];

  var data = q.empty === '1' ? {
    renfe: null, renfeStatus: { okAt: 0, startedAt: now, message: 'Descargando el horario de Renfe…' },
    meteo: null, meteoStatus: { okAt: 0, message: null },
  } : {
    renfe: q.mode === 'B' ? boardB : boardA,
    renfeStatus: { okAt: q.stale === '1' ? now - 10 * MIN : now, startedAt: now - 60 * MIN, message: null },
    meteo: meteo,
    meteoStatus: { okAt: now, message: null },
  };
  data.columns = q.cols ? q.cols.split(',') : ['meteo', 'renfe', 'emt', 'timers'];
  data.columnStart = Number(q.col) || 0;
  data.emt = emt;
  data.emtStatus = { okAt: now, startedAt: now, message: emt ? null : 'Añade paradas en ajustes (rueda dentada → Autobuses).' };
  data.timers = timers;

  // Sustituto de la app nativa: los botones de los temporizadores funcionan también en el navegador.
  var seq = 10;
  function push() { window.panel.update(JSON.parse(JSON.stringify(data))); }
  window.PanelNative = {
    columnsShown: function (csv, start) { data.columnStart = start; },
    startTimer: function (sec) { data.timers.push({ id: ++seq, duration: sec * 1000, endsAt: Date.now() + sec * 1000, ringing: false }); push(); },
    addToTimer: function (id, sec) {
      data.timers.forEach(function (t) { if (t.id === id) { t.endsAt = (t.ringing ? Date.now() : t.endsAt) + sec * 1000; t.ringing = false; } });
      push();
    },
    cancelTimer: function (id) { data.timers = data.timers.filter(function (t) { return t.id !== id; }); push(); },
    stopRinging: function () { data.timers = data.timers.filter(function (t) { return !t.ringing; }); push(); },
  };

  push();
})();
