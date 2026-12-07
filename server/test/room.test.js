'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { Room, RoomManager } = require('../src/room');
const { ProtocolError, encodeFrame, FRAME_LIVE, FRAME_SNAPSHOT, decodeFrame } = require('../src/protocol');
const { fakeJpeg } = require('../scripts/testclient');

function fakeConn(id, role) {
  const c = { id, role, name: id, sent: [], bin: [], closed: false };
  c.send = (o) => c.sent.push(o);
  c.sendBinary = (b, opts) => c.bin.push({ b, opts });
  c.close = () => { c.closed = true; };
  c.types = () => c.sent.map((m) => m.t);
  return c;
}
const frame = (id, fill = 0) => encodeFrame(FRAME_LIVE, id, Date.now(), fakeJpeg(500, fill));
const throwsCode = (fn, code) => assert.throws(fn, (e) => e instanceof ProtocolError && e.code === code);

test('RoomManager.create genera codigos de 4 digitos unicos', () => {
  const m = new RoomManager();
  const codes = new Set();
  for (let i = 0; i < 200; i++) codes.add(m.create().code);
  assert.equal(codes.size, 200);
  for (const c of codes) assert.match(c, /^[1-9]\d{3}$/);
});

test('RoomManager.create evita colisiones de codigo', () => {
  let n = 0;
  const seq = [0, 0, 0.5]; // 1000, 1000 (colision), 5500
  const m = new RoomManager({ random: () => seq[n++] });
  assert.equal(m.create().code, '1000');
  assert.equal(m.create().code, '5500');
});

test('sweep elimina solo salas vacias vencidas', () => {
  const m = new RoomManager({ ttlMs: 1000 });
  const a = m.create(); const b = m.create();
  b.join(fakeConn('b1', 'tv'));
  a.emptySince = 0;
  assert.deepEqual(m.sweep(500), []);
  assert.deepEqual(m.sweep(2000), [a.code]);
  assert.ok(m.get(b.code));
});

test('join envia joined con peers, color y estado', () => {
  const r = new Room('1234');
  const tv = fakeConn('tv1', 'tv'); r.join(tv);
  const ph = fakeConn('ph1', 'annotator'); r.join(ph);
  assert.equal(tv.sent[0].t, 'joined');
  assert.equal(ph.sent[0].peers.length, 2);
  assert.notEqual(tv.color, ph.color);
  assert.equal(tv.sent.at(-1).t, 'peer:join'); // la TV se entera del nuevo
});

test('solo puede haber un microscopio; la reconexion con el mismo id lo reemplaza', () => {
  const r = new Room('1234');
  const m1 = fakeConn('mic', 'microscope'); r.join(m1);
  throwsCode(() => r.join(fakeConn('otro', 'microscope')), 'microscope_taken');
  const m1b = fakeConn('mic', 'microscope'); r.join(m1b);
  assert.ok(m1.closed);
  assert.equal(r.clients.size, 1);
  r.leave(m1); // el cierre tardio del socket viejo no debe sacar al nuevo
  assert.equal(r.clients.size, 1);
});

test('rol invalido se rechaza', () => {
  throwsCode(() => new Room('1').join(fakeConn('x', 'admin')), 'bad_role');
});

test('el color se conserva al reconectar', () => {
  const r = new Room('1');
  const a = fakeConn('a', 'annotator'); r.join(a);
  const first = a.color;
  r.leave(a);
  r.join(fakeConn('b', 'annotator'));
  const a2 = fakeConn('a', 'annotator'); r.join(a2);
  assert.equal(a2.color, first);
});

test('video: solo microscope; se reenvia a los demas y se confirma con ack', () => {
  const r = new Room('1');
  const mic = fakeConn('mic', 'microscope'), tv = fakeConn('tv', 'tv'), an = fakeConn('an', 'annotator');
  [mic, tv, an].forEach((c) => r.join(c));
  throwsCode(() => r.handleBinary(an, frame(1)), 'forbidden');
  throwsCode(() => r.handleBinary(tv, frame(1)), 'forbidden');
  throwsCode(() => r.handleBinary(mic, Buffer.from('basura-no-jpeg-xxxxxxxxxxx')), 'bad_frame');
  r.handleBinary(mic, frame(7));
  assert.equal(tv.bin.length, 1);
  assert.equal(an.bin.length, 1);
  assert.equal(mic.bin.length, 0);
  assert.equal(tv.bin[0].opts.droppable, true);
  assert.deepEqual(mic.sent.at(-1), { t: 'frame:ack', id: 7 });
});

test('anotar: tv no puede; el resto recibe, el emisor no recibe eco', () => {
  const r = new Room('1');
  const tv = fakeConn('tv', 'tv'), an = fakeConn('an', 'annotator'), mic = fakeConn('mic', 'microscope');
  [tv, an, mic].forEach((c) => r.join(c));
  const ann = { id: 'a1', tool: 'arrow', pts: [0.1, 0.1, 0.5, 0.5] };
  throwsCode(() => r.handleMessage(tv, { t: 'ann:add', ann }), 'forbidden');
  r.handleMessage(an, { t: 'ann:add', ann });
  const got = tv.sent.find((m) => m.t === 'ann:add');
  assert.equal(got.ann.author, 'an');
  assert.equal(got.ann.color, an.color); // color lo asigna el servidor
  assert.ok(mic.sent.find((m) => m.t === 'ann:add'));
  assert.ok(!an.sent.find((m) => m.t === 'ann:add'));
  // idempotente
  r.handleMessage(an, { t: 'ann:add', ann });
  assert.equal(r.annotations.length, 1);
});

test('validacion de anotaciones', () => {
  const r = new Room('1'); const an = fakeConn('an', 'annotator'); r.join(an);
  const bad = (ann) => throwsCode(() => r.handleMessage(an, { t: 'ann:add', ann }), 'bad_annotation');
  bad(null);
  bad({ id: 'x', tool: 'laser', pts: [0, 0] });
  bad({ id: 'x', tool: 'arrow', pts: [0, 0] });
  bad({ id: 'x', tool: 'marker', pts: [0, 0, 1] });
  bad({ id: 'x', tool: 'circle', pts: [0, 0, 'a', 1] });
  bad({ id: 'mal id!', tool: 'marker', pts: [0, 0] });
  // las coordenadas fuera de 0..1 se recortan
  r.handleMessage(an, { t: 'ann:add', ann: { id: 'ok', tool: 'marker', pts: [5, -2], text: 'x'.repeat(500) } });
  assert.deepEqual(r.annotations[0].pts, [1, 0]);
  assert.equal(r.annotations[0].text.length, 200);
});

test('trazo por segmentos: se acumula y se reenvia; no se puede escribir en trazo ajeno', () => {
  const r = new Room('1');
  const a = fakeConn('a', 'annotator'), b = fakeConn('b', 'microscope'), tv = fakeConn('tv', 'tv');
  [a, b, tv].forEach((c) => r.join(c));
  r.handleMessage(a, { t: 'ann:stroke', id: 's1', pts: [0.1, 0.1, 0.2, 0.2] });
  r.handleMessage(a, { t: 'ann:stroke', id: 's1', pts: [0.3, 0.3], end: false });
  r.handleMessage(a, { t: 'ann:stroke', id: 's1', pts: [0.4, 0.4], end: true });
  assert.deepEqual(r.annotations[0].pts, [0.1, 0.1, 0.2, 0.2, 0.3, 0.3, 0.4, 0.4]);
  assert.equal(tv.sent.filter((m) => m.t === 'ann:stroke').length, 3);
  assert.equal(tv.sent.filter((m) => m.t === 'ann:stroke').at(-1).end, true);
  throwsCode(() => r.handleMessage(b, { t: 'ann:stroke', id: 's1', pts: [0, 0] }), 'forbidden');
});

test('undo solo quita lo propio; clear limpia todo', () => {
  const r = new Room('1');
  const a = fakeConn('a', 'annotator'), b = fakeConn('b', 'microscope'), tv = fakeConn('tv', 'tv');
  [a, b, tv].forEach((c) => r.join(c));
  const mk = (id) => ({ id, tool: 'marker', pts: [0.5, 0.5], text: id });
  r.handleMessage(a, { t: 'ann:add', ann: mk('a1') });
  r.handleMessage(b, { t: 'ann:add', ann: mk('b1') });
  r.handleMessage(a, { t: 'ann:add', ann: mk('a2') });
  r.handleMessage(a, { t: 'ann:undo' });
  assert.deepEqual(r.annotations.map((x) => x.id), ['a1', 'b1']);
  assert.deepEqual(tv.sent.find((m) => m.t === 'ann:remove'), { t: 'ann:remove', id: 'a2', by: 'a' });
  r.handleMessage(a, { t: 'ann:undo' });
  r.handleMessage(a, { t: 'ann:undo' }); // ya no tiene nada: no hace nada
  assert.deepEqual(r.annotations.map((x) => x.id), ['b1']);
  throwsCode(() => r.handleMessage(tv, { t: 'ann:clear' }), 'forbidden');
  r.handleMessage(b, { t: 'ann:clear' });
  assert.equal(r.annotations.length, 0);
  assert.ok(a.sent.find((m) => m.t === 'ann:cleared')); // incluido el emisor
});

test('congelar: snapshot a todos, se descartan frames en vivo, reanudar', () => {
  const r = new Room('1');
  const mic = fakeConn('mic', 'microscope'), tv = fakeConn('tv', 'tv'), an = fakeConn('an', 'annotator');
  [mic, tv, an].forEach((c) => r.join(c));
  throwsCode(() => r.handleMessage(an, { t: 'freeze' }), 'no_frame');
  r.handleBinary(mic, frame(1));
  throwsCode(() => r.handleMessage(tv, { t: 'freeze' }), 'forbidden');
  r.handleMessage(an, { t: 'freeze' });
  assert.equal(r.frozen, true);
  assert.ok(tv.sent.find((m) => m.t === 'freeze:on'));
  const snap = decodeFrame(tv.bin.at(-1).b);
  assert.equal(snap.type, FRAME_SNAPSHOT);
  assert.equal(snap.id, 1);
  const before = tv.bin.length;
  r.handleBinary(mic, frame(2));
  assert.equal(tv.bin.length, before); // descartado
  assert.deepEqual(mic.sent.at(-1), { t: 'frame:ack', id: 2 }); // pero con ack
  r.handleMessage(mic, { t: 'resume' });
  assert.equal(r.frozen, false);
  assert.ok(tv.sent.find((m) => m.t === 'freeze:off'));
  r.handleBinary(mic, frame(3));
  assert.equal(tv.bin.length, before + 1);
});

test('quien llega tarde recibe frame, anotaciones y estado de congelado', () => {
  const r = new Room('1');
  const mic = fakeConn('mic', 'microscope'), an = fakeConn('an', 'annotator');
  [mic, an].forEach((c) => r.join(c));
  r.handleBinary(mic, frame(9));
  r.handleMessage(an, { t: 'ann:add', ann: { id: 'n1', tool: 'circle', pts: [0.5, 0.5, 0.6, 0.5] } });
  r.handleMessage(an, { t: 'ann:stroke', id: 's1', pts: [0.1, 0.1, 0.2, 0.2] });

  const late = fakeConn('late', 'tv'); r.join(late);
  assert.equal(late.sent[0].t, 'joined');
  assert.equal(late.sent[0].frozen, false);
  assert.deepEqual(late.sent[0].annotations.map((x) => x.id), ['n1', 's1']);
  assert.equal(late.bin.length, 1);
  assert.equal(decodeFrame(late.bin[0].b).id, 9);
  assert.equal(late.bin[0].opts.droppable, false); // el estado inicial nunca se descarta

  r.handleMessage(an, { t: 'freeze' });
  const late2 = fakeConn('late2', 'annotator'); r.join(late2);
  assert.equal(late2.sent[0].frozen, true);
  assert.equal(late2.bin.length, 2); // ultimo frame + snapshot
  assert.equal(decodeFrame(late2.bin[1].b).type, FRAME_SNAPSHOT);
});

test('tipos desconocidos se rechazan', () => {
  const r = new Room('1'); const an = fakeConn('an', 'annotator'); r.join(an);
  throwsCode(() => r.handleMessage(an, { t: 'hackear' }), 'unknown_type');
});
