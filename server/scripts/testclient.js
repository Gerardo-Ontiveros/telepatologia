'use strict';
// Cliente WebSocket minimo para tests y simulate.js
const { WebSocket } = require('ws');
const { decodeFrame, encodeFrame, FRAME_LIVE } = require('../src/protocol');

class TestClient {
  constructor(url, label = 'client') {
    this.label = label;
    this.msgs = []; // JSON recibido
    this.frames = []; // frames binarios decodificados
    this.waiters = [];
    this.ws = new WebSocket(url);
    this.ws.on('message', (data, isBinary) => {
      if (isBinary) this.frames.push(decodeFrame(data));
      else this.msgs.push(JSON.parse(data.toString()));
      this.#wake();
    });
    this.opened = new Promise((res, rej) => { this.ws.once('open', res); this.ws.once('error', rej); });
    this.closed = new Promise((res) => this.ws.once('close', (code) => res(code)));
  }
  #wake() { this.waiters.slice().forEach((w) => w()); }
  send(obj) { this.ws.send(JSON.stringify(obj)); }
  sendFrame(id, jpeg, ts = Date.now()) { this.ws.send(encodeFrame(FRAME_LIVE, id, ts, jpeg)); }
  /** Espera a que `fn()` devuelva algo truthy (se reevalua en cada mensaje). */
  waitFor(fn, timeoutMs = 3000, what = 'condicion') {
    return new Promise((resolve, reject) => {
      const check = () => { const v = fn(); if (v) { cleanup(); resolve(v); } };
      const timer = setTimeout(() => { cleanup(); reject(new Error(`[${this.label}] timeout esperando ${what}`)); }, timeoutMs);
      const cleanup = () => { clearTimeout(timer); this.waiters = this.waiters.filter((w) => w !== check); };
      this.waiters.push(check);
      check();
    });
  }
  waitMsg(t, pred = () => true, timeoutMs) {
    return this.waitFor(() => this.msgs.find((m) => m.t === t && pred(m)), timeoutMs, `mensaje ${t}`);
  }
  waitFrames(n, timeoutMs) { return this.waitFor(() => this.frames.length >= n && this.frames, timeoutMs, `${n} frames`); }
  count(t) { return this.msgs.filter((m) => m.t === t).length; }
  close() { this.ws.close(); return this.closed; }
}

/** JPEG "de prueba": cabecera/fin validos + relleno. No hace falta que sea decodificable en el servidor. */
function fakeJpeg(size = 2000, fill = 0) {
  const b = Buffer.alloc(size, fill);
  b[0] = 0xff; b[1] = 0xd8; b[size - 2] = 0xff; b[size - 1] = 0xd9;
  return b;
}

module.exports = { TestClient, fakeJpeg };
