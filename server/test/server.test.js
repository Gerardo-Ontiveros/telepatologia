'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createServer, MAX_PAYLOAD } = require('../src/server');
const { TestClient, fakeJpeg } = require('../scripts/testclient');

async function setup(t) {
  const casesDir = fs.mkdtempSync(path.join(os.tmpdir(), 'cases-'));
  const app = createServer({ port: 0, host: '127.0.0.1', casesDir, quiet: true, heartbeatMs: 60000 });
  const port = await app.start();
  const url = `ws://127.0.0.1:${port}`;
  const clients = [];
  const mk = (label) => { const c = new TestClient(url, label); clients.push(c); return c; };
  t.after(async () => {
    clients.forEach((c) => c.ws.terminate());
    await app.stop();
    fs.rmSync(casesDir, { recursive: true, force: true });
  });
  return { app, url, port, casesDir, mk };
}

async function createRoom(mk) {
  const tv = mk('tv1'); await tv.opened;
  tv.send({ t: 'create', clientId: 'tv-1', name: 'TV1' });
  const { room } = await tv.waitMsg('room:created');
  await tv.waitMsg('joined');
  return { tv, room };
}
async function joinAs(mk, room, role, id) {
  const c = mk(id); await c.opened;
  c.send({ t: 'join', room, role, clientId: id, name: id });
  await c.waitMsg('joined');
  return c;
}

test('GET /health responde ok', async (t) => {
  const { port } = await setup(t);
  const r = await fetch(`http://127.0.0.1:${port}/health`);
  assert.equal(r.status, 200);
  const j = await r.json();
  assert.equal(j.status, 'ok');
  assert.equal(j.rooms, 0);
  assert.equal((await fetch(`http://127.0.0.1:${port}/nada`)).status, 404);
});

test('crear sala devuelve codigo de 4 digitos y union por codigo', async (t) => {
  const { mk } = await setup(t);
  const { tv, room } = await createRoom(mk);
  assert.match(room, /^\d{4}$/);
  const ph = await joinAs(mk, room, 'annotator', 'ph-2');
  const joined = ph.msgs.find((m) => m.t === 'joined');
  assert.equal(joined.peers.length, 2);
  await tv.waitMsg('peer:join', (m) => m.peer.id === 'ph-2');
});

test('errores: sala inexistente, rol invalido, JSON malo, sin unirse', async (t) => {
  const { mk } = await setup(t);
  const c = mk('c'); await c.opened;
  c.send({ t: 'join', room: '0000', role: 'tv', clientId: 'c-1234' });
  assert.equal((await c.waitMsg('error', (m) => m.code === 'room_not_found')).code, 'room_not_found');
  c.ws.send('esto no es json');
  await c.waitMsg('error', (m) => m.code === 'bad_json');
  c.send({ t: 'ann:clear' });
  await c.waitMsg('error', (m) => m.code === 'not_joined');
  c.ws.send(fakeJpeg());
  await c.waitFor(() => c.count('error') >= 4);
  const { room } = await createRoom(mk);
  const d = mk('d'); await d.opened;
  d.send({ t: 'join', room, role: 'admin', clientId: 'd-1234' });
  await d.waitMsg('error', (m) => m.code === 'bad_role');
  d.send({ t: 'create', role: 'annotator', clientId: 'd-1234' });
  await d.waitMsg('error', (m) => m.code === 'forbidden');
});

test('broadcast solo dentro de la sala', async (t) => {
  const { mk } = await setup(t);
  const A = await createRoom(mk);
  const mkB = async () => {
    const tv = mk('tvB'); await tv.opened;
    tv.send({ t: 'create', clientId: 'tv-B', name: 'TVB' });
    return { tv, room: (await tv.waitMsg('room:created')).room };
  };
  const B = await mkB();
  assert.notEqual(A.room, B.room);
  const micA = await joinAs(mk, A.room, 'microscope', 'micA');
  const anA = await joinAs(mk, A.room, 'annotator', 'anA');
  await B.tv.waitMsg('joined');

  micA.sendFrame(1, fakeJpeg(3000));
  await A.tv.waitFrames(1);
  await anA.waitFrames(1);
  anA.send({ t: 'ann:add', ann: { id: 'x1', tool: 'marker', pts: [0.2, 0.2], text: 'hola' } });
  await A.tv.waitMsg('ann:add');
  await micA.waitMsg('ann:add');
  await new Promise((r) => setTimeout(r, 150));
  assert.equal(B.tv.frames.length, 0);
  assert.equal(B.tv.count('ann:add'), 0);
});

test('roles: solo microscope envia video; tv no anota', async (t) => {
  const { mk } = await setup(t);
  const { tv, room } = await createRoom(mk);
  const an = await joinAs(mk, room, 'annotator', 'an-1234');
  an.sendFrame(1, fakeJpeg());
  await an.waitMsg('error', (m) => m.code === 'forbidden');
  tv.send({ t: 'ann:add', ann: { id: 'x', tool: 'marker', pts: [0, 0], text: '' } });
  await tv.waitMsg('error', (m) => m.code === 'forbidden');
  const mic2 = await joinAs(mk, room, 'microscope', 'mic-1111');
  const mic3 = mk('mic3'); await mic3.opened;
  mic3.send({ t: 'join', room, role: 'microscope', clientId: 'mic-2222' });
  await mic3.waitMsg('error', (m) => m.code === 'microscope_taken');
  assert.ok(mic2);
});

test('flujo completo: frame ack, trazo, congelar, llega tarde, exportar', async (t) => {
  const { mk, casesDir } = await setup(t);
  const { tv, room } = await createRoom(mk);
  const mic = await joinAs(mk, room, 'microscope', 'mic-1234');
  const an = await joinAs(mk, room, 'annotator', 'an-1234');

  mic.sendFrame(42, fakeJpeg(5000, 7));
  await mic.waitMsg('frame:ack', (m) => m.id === 42);
  const [f] = await tv.waitFrames(1);
  assert.equal(f.id, 42);
  assert.equal(f.type, 1);
  assert.equal(f.jpeg.length, 5000);

  an.send({ t: 'ann:stroke', id: 's1', pts: [0.1, 0.1, 0.2, 0.2] });
  an.send({ t: 'ann:stroke', id: 's1', pts: [0.3, 0.3], end: true });
  await tv.waitFor(() => tv.count('ann:stroke') === 2, 3000, '2 segmentos');

  an.send({ t: 'freeze' });
  await tv.waitMsg('freeze:on');
  await tv.waitFor(() => tv.frames.some((x) => x.type === 2), 3000, 'snapshot');

  // llega tarde una segunda TV
  const tv2 = await joinAs(mk, room, 'tv', 'tv-2');
  const j = tv2.msgs.find((m) => m.t === 'joined');
  assert.equal(j.frozen, true);
  assert.equal(j.annotations.length, 1);
  assert.equal(j.annotations[0].pts.length, 6);
  await tv2.waitFor(() => tv2.frames.some((x) => x.type === 2), 3000, 'snapshot tarde');

  tv2.send({ t: 'case:export' });
  const ex = await an.waitMsg('case:exported');
  assert.equal(ex.snapshot, true);
  assert.equal(ex.annotations, 1);
  assert.match(ex.dir, new RegExp(`^${room}-\\d{8}-\\d{6}$`));
  const dir = path.join(casesDir, ex.dir);
  assert.equal(fs.readFileSync(path.join(dir, 'snapshot.jpg')).length, 5000);
  const doc = JSON.parse(fs.readFileSync(path.join(dir, 'annotations.json'), 'utf8'));
  assert.equal(doc.annotations[0].id, 's1');
  assert.equal(doc.room, room);
});

test('maxPayload: un mensaje de mas de 2 MB cierra la conexion', async (t) => {
  const { mk } = await setup(t);
  const { room } = await createRoom(mk);
  const mic = await joinAs(mk, room, 'microscope', 'mic-1234');
  mic.ws.send(Buffer.alloc(MAX_PAYLOAD + 1024, 1));
  assert.equal(await mic.closed, 1009); // 1009 = message too big
});

test('reconexion con el mismo clientId conserva rol y color', async (t) => {
  const { mk } = await setup(t);
  const { tv, room } = await createRoom(mk);
  const mic = await joinAs(mk, room, 'microscope', 'mic-1234');
  const color = mic.msgs.find((m) => m.t === 'joined').color;
  mic.ws.terminate();
  await tv.waitMsg('peer:leave', (m) => m.id === 'mic-1234');
  const mic2 = await joinAs(mk, room, 'microscope', 'mic-1234');
  assert.equal(mic2.msgs.find((m) => m.t === 'joined').color, color);
});

test('heartbeat: un cliente que no responde ping es terminado', async (t) => {
  const casesDir = fs.mkdtempSync(path.join(os.tmpdir(), 'cases-'));
  const app = createServer({ port: 0, host: '127.0.0.1', casesDir, quiet: true, heartbeatMs: 100 });
  const port = await app.start();
  t.after(async () => { await app.stop(); fs.rmSync(casesDir, { recursive: true, force: true }); });
  const { WebSocket } = require('ws');
  // Cliente "congelado": el socket TCP esta abierto pero no procesa pings (pausado)
  const ws = new WebSocket(`ws://127.0.0.1:${port}`, { autoPong: false });
  const closed = new Promise((r) => ws.once('close', r));
  await new Promise((r) => ws.once('open', r));
  await Promise.race([closed, new Promise((_, rej) => setTimeout(() => rej(new Error('no fue terminado')), 2000))]);
});
