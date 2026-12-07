#!/usr/bin/env node
'use strict';
/**
 * Prueba de punta a punta: 2 TVs + 2 telefonos (microscopio y anotador).
 *   node scripts/simulate.js                      -> levanta un servidor local temporal
 *   node scripts/simulate.js ws://host:8080       -> prueba contra un servidor ya desplegado
 */
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const assert = require('node:assert/strict');
const { createServer } = require('../src/server');
const { TestClient, fakeJpeg } = require('./testclient');

const ok = (m) => console.log(`  \x1b[32m✔\x1b[0m ${m}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function main() {
  let app = null;
  let url = process.argv[2] || process.env.SERVER_URL;
  let casesDir = null;
  if (!url) {
    casesDir = fs.mkdtempSync(path.join(os.tmpdir(), 'sim-cases-'));
    app = createServer({ port: 0, host: '127.0.0.1', casesDir, quiet: true });
    url = `ws://127.0.0.1:${await app.start()}`;
    console.log(`Servidor local temporal en ${url}`);
  } else console.log(`Usando servidor ${url}`);

  const all = [];
  const mk = (label) => { const c = new TestClient(url, label); all.push(c); return c; };
  try {
    // ---- Sala A / Sala B -------------------------------------------------
    console.log('\n1) Salas');
    const tv1 = mk('TV1'); await tv1.opened;
    tv1.send({ t: 'create', clientId: 'sim-tv1', name: 'TV1 (Sala A)' });
    const { room } = await tv1.waitMsg('room:created');
    await tv1.waitMsg('joined');
    ok(`TV1 creo la sala ${room}`);

    const join = async (c, role, id, name) => {
      await c.opened;
      c.send({ t: 'join', room, role, clientId: id, name });
      return c.waitMsg('joined');
    };
    const ph1 = mk('Smartphone1'); await join(ph1, 'microscope', 'sim-ph1', 'Smartphone1 (microscopio)');
    const tv2 = mk('TV2'); await join(tv2, 'tv', 'sim-tv2', 'TV2 (Sala B)');
    const ph2 = mk('Smartphone2'); await join(ph2, 'annotator', 'sim-ph2', 'Smartphone2 (anotador)');
    await tv1.waitFor(() => tv1.count('peer:join') >= 3, 3000, '3 peer:join');
    ok('TV2, Smartphone1 (microscope) y Smartphone2 (annotator) se unieron');

    // ---- Video con control de flujo -----------------------------------------
    console.log('\n2) Streaming (10 fps, max 2 frames sin ack)');
    let inflight = 0, sent = 0, skipped = 0;
    const ackSeen = new Set();
    const origPush = ph1.msgs.push.bind(ph1.msgs);
    ph1.msgs.push = (m) => { if (m.t === 'frame:ack') { inflight = Math.max(0, inflight - 1); ackSeen.add(m.id); } return origPush(m); };
    const timer = setInterval(() => {
      if (inflight >= 2) { skipped++; return; } // sin ack => se descarta, no se encola
      sent++; inflight++;
      ph1.sendFrame(sent, fakeJpeg(4000 + (sent % 10), sent % 250));
    }, 100);
    await tv1.waitFrames(10, 5000); await tv2.waitFrames(10, 5000);
    clearInterval(timer);
    assert.ok(ph2.frames.length >= 5, 'el anotador tambien recibe video');
    ok(`TV1 recibio ${tv1.frames.length} frames, TV2 ${tv2.frames.length}, Smartphone2 ${ph2.frames.length}`);
    assert.ok(ackSeen.size >= 10);
    ok(`el microscopio recibio ${ackSeen.size} acks (enviados ${sent}, descartados ${skipped})`);
    const ids = tv1.frames.map((f) => f.id);
    assert.deepEqual(ids, [...ids].sort((a, b) => a - b));
    ok('los frames llegan en orden');

    ph2.ws.send(fakeJpeg()); // anotador intentando mandar video
    await ph2.waitMsg('error', (m) => m.code === 'forbidden');
    ok('un anotador no puede enviar video (forbidden)');

    // ---- Anotaciones --------------------------------------------------------
    console.log('\n3) Anotaciones desde Smartphone2');
    const t0 = Date.now();
    ph2.send({ t: 'ann:stroke', id: 'sim-s1', pts: [0.10, 0.10, 0.15, 0.12] });
    await Promise.all([tv1, tv2, ph1].map((c) => c.waitMsg('ann:stroke', (m) => m.id === 'sim-s1')));
    const latency = Date.now() - t0;
    assert.ok(latency < 300, `latencia ${latency} ms >= 300`);
    ok(`primer segmento visible en TV1, TV2 y Smartphone1 en ${latency} ms (< 300 ms)`);
    ph2.send({ t: 'ann:stroke', id: 'sim-s1', pts: [0.2, 0.2, 0.3, 0.25], end: true });
    ph2.send({ t: 'ann:add', ann: { id: 'sim-c1', tool: 'circle', pts: [0.5, 0.5, 0.6, 0.5] } });
    ph2.send({ t: 'ann:add', ann: { id: 'sim-a1', tool: 'arrow', pts: [0.7, 0.7, 0.9, 0.5] } });
    ph1.send({ t: 'ann:add', ann: { id: 'sim-m1', tool: 'marker', pts: [0.4, 0.3], text: 'Nucleo atipico' } });
    for (const tv of [tv1, tv2]) {
      await tv.waitMsg('ann:add', (m) => m.ann.id === 'sim-c1');
      await tv.waitMsg('ann:add', (m) => m.ann.id === 'sim-a1');
      await tv.waitMsg('ann:add', (m) => m.ann.id === 'sim-m1');
    }
    await ph2.waitMsg('ann:add', (m) => m.ann.id === 'sim-m1');
    const colorPh2 = ph2.msgs.find((m) => m.t === 'joined').color;
    const circle = tv1.msgs.find((m) => m.t === 'ann:add' && m.ann.id === 'sim-c1').ann;
    assert.equal(circle.color, colorPh2);
    assert.notEqual(circle.color, tv1.msgs.find((m) => m.t === 'ann:add' && m.ann.id === 'sim-m1').ann.color);
    ok('circulo, flecha, marcador y trazo llegaron a ambas TVs, cada autor con su color');

    ph2.send({ t: 'ann:undo' });
    await tv1.waitMsg('ann:remove', (m) => m.id === 'sim-a1');
    ok('deshacer elimino solo la ultima anotacion de Smartphone2 (flecha)');

    // ---- Congelar -------------------------------------------------------------
    console.log('\n4) Congelar, llegada tardia, exportar');
    ph2.send({ t: 'freeze' });
    await tv1.waitMsg('freeze:on'); await tv2.waitMsg('freeze:on');
    await tv1.waitFor(() => tv1.frames.some((f) => f.type === 2), 3000, 'snapshot TV1');
    ok('congelado: ambas TVs recibieron freeze:on y el snapshot');

    const tvLate = mk('TV3-tarde'); await join(tvLate, 'tv', 'sim-tv3', 'TV3 tarde');
    const j = tvLate.msgs.find((m) => m.t === 'joined');
    assert.equal(j.frozen, true);
    assert.deepEqual(j.annotations.map((a) => a.id).sort(), ['sim-c1', 'sim-m1', 'sim-s1']);
    await tvLate.waitFor(() => tvLate.frames.some((f) => f.type === 2), 3000, 'snapshot tarde');
    ok('una TV que entra tarde recibe snapshot + 3 anotaciones');

    ph1.send({ t: 'resume' });
    await tv1.waitMsg('freeze:off');
    ok('reanudar vivo');

    tv1.send({ t: 'case:export' });
    const ex = await ph2.waitMsg('case:exported');
    assert.equal(ex.annotations, 3);
    ok(`caso exportado: ${ex.dir} (snapshot=${ex.snapshot}, anotaciones=${ex.annotations})`);
    if (casesDir) {
      const d = path.join(casesDir, ex.dir);
      assert.ok(fs.existsSync(path.join(d, 'snapshot.jpg')) && fs.existsSync(path.join(d, 'annotations.json')));
      ok('archivos snapshot.jpg y annotations.json verificados en disco');
    }

    // ---- Aislamiento entre salas --------------------------------------------
    console.log('\n5) Aislamiento entre salas');
    const other = mk('TV-otra-sala'); await other.opened;
    other.send({ t: 'create', clientId: 'sim-other', name: 'otra' });
    await other.waitMsg('joined');
    const before = other.frames.length;
    await sleep(300);
    assert.equal(other.frames.length, before);
    assert.equal(other.count('ann:add'), 0);
    ok('otra sala no recibio video ni anotaciones');

    console.log('\n\x1b[32mSIMULACION OK\x1b[0m');
  } finally {
    all.forEach((c) => c.ws.terminate());
    if (app) await app.stop();
    if (casesDir) fs.rmSync(casesDir, { recursive: true, force: true });
  }
}

main().then(() => process.exit(0)).catch((e) => {
  console.error('\n\x1b[31mSIMULACION FALLO\x1b[0m', e.message);
  process.exit(1);
});
