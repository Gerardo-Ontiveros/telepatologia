'use strict';
/**
 * Logica de salas, independiente de la red: cada cliente es un objeto "conn"
 *   { id, role, name, send(obj), sendBinary(buf, {droppable}) }
 * Asi se puede probar con conexiones falsas (ver test/room.test.js).
 */
const {
  PERMISSIONS, FRAME_LIVE, FRAME_SNAPSHOT, ProtocolError, encodeFrame, decodeFrame,
  validateAnnotation, cleanPts, isId, MAX_STROKE_PTS, MAX_ANNOTATIONS, ROLES,
} = require('./protocol');

// Un color por usuario; se reparte por orden de llegada y se conserva al reconectar.
const PALETTE = ['#FF5252', '#40C4FF', '#FFD740', '#69F0AE', '#E040FB', '#FF9100', '#B2FF59', '#18FFFF'];

class Room {
  constructor(code, now = Date.now()) {
    this.code = code;
    this.createdAt = now;
    this.emptySince = now;
    this.clients = new Map(); // id -> conn
    this.colors = new Map(); // id -> color (estable entre reconexiones)
    this.lastFrame = null; // Buffer completo (cabecera + JPEG) del ultimo frame en vivo
    this.snapshot = null; // Buffer del frame congelado (tipo 2)
    this.frozen = false;
    this.annotations = []; // [{id,tool,pts,text?,author,color,ts}]
  }

  colorFor(id) {
    if (!this.colors.has(id)) this.colors.set(id, PALETTE[this.colors.size % PALETTE.length]);
    return this.colors.get(id);
  }

  peers() {
    return [...this.clients.values()].map((c) => ({ id: c.id, role: c.role, name: c.name, color: this.colorFor(c.id) }));
  }

  /** Une un cliente. Lanza ProtocolError si el rol no es valido o ya hay microscopio. */
  join(conn) {
    if (!ROLES.includes(conn.role)) throw new ProtocolError('bad_role', 'rol invalido');
    const existing = this.clients.get(conn.id);
    if (existing) {
      // Reconexion con el mismo clientId: el socket viejo ya esta muerto aunque el servidor aun no lo sepa.
      this.clients.delete(conn.id);
      if (existing.close) existing.close();
    }
    if (conn.role === 'microscope') {
      for (const c of this.clients.values()) {
        if (c.role === 'microscope') throw new ProtocolError('microscope_taken', 'ya hay un microscopio en la sala');
      }
    }
    conn.color = this.colorFor(conn.id);
    this.clients.set(conn.id, conn);
    this.emptySince = null;

    conn.send({
      t: 'joined', room: this.code, id: conn.id, role: conn.role, color: conn.color,
      peers: this.peers(), frozen: this.frozen, annotations: this.annotations,
    });
    // Estado para quien llega tarde: ultimo frame y, si hay congelado, el snapshot.
    if (this.lastFrame) conn.sendBinary(this.lastFrame, { droppable: false });
    if (this.frozen && this.snapshot) conn.sendBinary(this.snapshot, { droppable: false });
    this.broadcast({ t: 'peer:join', peer: { id: conn.id, role: conn.role, name: conn.name, color: conn.color } }, conn.id);
  }

  leave(conn) {
    // Ignora si ya fue reemplazado por una reconexion con el mismo id.
    if (this.clients.get(conn.id) !== conn) return;
    this.clients.delete(conn.id);
    if (this.clients.size === 0) this.emptySince = Date.now();
    this.broadcast({ t: 'peer:leave', id: conn.id });
  }

  broadcast(obj, exceptId = null) {
    for (const c of this.clients.values()) if (c.id !== exceptId) c.send(obj);
  }

  broadcastBinary(buf, exceptId = null, opts = { droppable: true }) {
    for (const c of this.clients.values()) if (c.id !== exceptId) c.sendBinary(buf, opts);
  }

  /** Frame binario de video. Solo el microscopio puede enviarlo. */
  handleBinary(conn, data) {
    if (conn.role !== 'microscope') throw new ProtocolError('forbidden', 'solo microscope puede enviar video');
    const f = decodeFrame(data);
    if (!f || f.type !== FRAME_LIVE) throw new ProtocolError('bad_frame', 'frame binario invalido');
    // Siempre se confirma (ack) para que el microscopio no se quede esperando,
    // aunque el frame se descarte porque la sala esta congelada.
    conn.send({ t: 'frame:ack', id: f.id });
    if (this.frozen) return;
    this.lastFrame = data;
    // droppable: si el socket de un espectador esta saturado, se salta este frame
    // (nunca se encolan frames viejos => la latencia no se acumula).
    this.broadcastBinary(data, conn.id, { droppable: true });
  }

  /** Mensaje JSON ya parseado. */
  handleMessage(conn, msg) {
    const allowed = PERMISSIONS[msg.t];
    if (!allowed) throw new ProtocolError('unknown_type', `tipo desconocido: ${msg.t}`);
    if (!allowed.includes(conn.role)) throw new ProtocolError('forbidden', `${conn.role} no puede enviar ${msg.t}`);

    switch (msg.t) {
      case 'ann:add': return this.#annAdd(conn, msg);
      case 'ann:stroke': return this.#annStroke(conn, msg);
      case 'ann:undo': return this.#annUndo(conn);
      case 'ann:clear':
        this.annotations = [];
        return this.broadcast({ t: 'ann:cleared', by: conn.id });
      case 'freeze': return this.#freeze(conn);
      case 'resume':
        if (!this.frozen) return;
        this.frozen = false;
        return this.broadcast({ t: 'freeze:off', by: conn.id });
      case 'ping:app': return conn.send({ t: 'pong:app', ts: msg.ts });
      default: // 'case:export' lo atiende server.js (necesita disco)
    }
  }

  // ---- Anotaciones ---------------------------------------------------------
  // Sincronizacion: el servidor es la fuente de verdad. Asigna autor y color,
  // guarda la anotacion en la sala (para quien llegue tarde) y la reenvia al resto.
  // El emisor ya la dibujo localmente, por eso no recibe eco de add/stroke.
  #annAdd(conn, msg) {
    const a = validateAnnotation(msg.ann);
    if (this.annotations.length >= MAX_ANNOTATIONS) throw new ProtocolError('limit', 'demasiadas anotaciones');
    if (this.annotations.some((x) => x.id === a.id)) return; // duplicado (reintento): idempotente
    const full = { ...a, author: conn.id, color: conn.color, ts: Date.now() };
    this.annotations.push(full);
    this.broadcast({ t: 'ann:add', ann: full }, conn.id);
  }

  // Trazo libre por segmentos: cada mensaje agrega puntos al trazo `id`.
  // Los demas ven el trazo crecer mientras el usuario dibuja.
  #annStroke(conn, msg) {
    if (!isId(msg.id)) throw new ProtocolError('bad_annotation', 'id invalido');
    const pts = cleanPts(msg.pts);
    let a = this.annotations.find((x) => x.id === msg.id);
    if (!a) {
      if (this.annotations.length >= MAX_ANNOTATIONS) throw new ProtocolError('limit', 'demasiadas anotaciones');
      a = { id: msg.id, tool: 'stroke', pts: [], author: conn.id, color: conn.color, ts: Date.now() };
      this.annotations.push(a);
    } else if (a.author !== conn.id || a.tool !== 'stroke') {
      throw new ProtocolError('forbidden', 'el trazo pertenece a otro usuario');
    }
    if (a.pts.length + pts.length > MAX_STROKE_PTS) throw new ProtocolError('limit', 'trazo demasiado largo');
    a.pts.push(...pts);
    this.broadcast({ t: 'ann:stroke', id: a.id, pts, end: !!msg.end, color: a.color, author: a.author }, conn.id);
  }

  // Deshacer: solo la ultima anotacion propia.
  #annUndo(conn) {
    for (let i = this.annotations.length - 1; i >= 0; i--) {
      if (this.annotations[i].author === conn.id) {
        const [removed] = this.annotations.splice(i, 1);
        return this.broadcast({ t: 'ann:remove', id: removed.id, by: conn.id });
      }
    }
  }

  // ---- Congelar ------------------------------------------------------------
  #freeze(conn) {
    if (this.frozen) return;
    if (!this.lastFrame) throw new ProtocolError('no_frame', 'aun no hay imagen para congelar');
    const f = decodeFrame(this.lastFrame);
    this.snapshot = encodeFrame(FRAME_SNAPSHOT, f.id, f.ts, f.jpeg);
    this.frozen = true;
    this.broadcast({ t: 'freeze:on', by: conn.id, frameId: f.id });
    this.broadcastBinary(this.snapshot, null, { droppable: false });
  }

  /** Datos para exportar el caso: snapshot si esta congelado, si no el ultimo frame. */
  exportData() {
    const buf = this.frozen && this.snapshot ? this.snapshot : this.lastFrame;
    const f = buf ? decodeFrame(buf) : null;
    return { jpeg: f ? f.jpeg : null, annotations: this.annotations, peers: this.peers() };
  }
}

class RoomManager {
  constructor({ ttlMs = 10 * 60 * 1000, random = Math.random } = {}) {
    this.rooms = new Map();
    this.ttlMs = ttlMs;
    this.random = random;
  }

  /** Crea una sala con codigo de 4 digitos unico. */
  create() {
    if (this.rooms.size >= 9000) throw new ProtocolError('full', 'sin codigos libres');
    let code;
    do {
      code = String(1000 + Math.floor(this.random() * 9000));
    } while (this.rooms.has(code));
    const room = new Room(code);
    this.rooms.set(code, room);
    return room;
  }

  get(code) {
    return this.rooms.get(String(code));
  }

  /** Borra salas vacias que superaron el TTL. Devuelve los codigos borrados. */
  sweep(now = Date.now()) {
    const removed = [];
    for (const [code, room] of this.rooms) {
      if (room.clients.size === 0 && room.emptySince !== null && now - room.emptySince >= this.ttlMs) {
        this.rooms.delete(code);
        removed.push(code);
      }
    }
    return removed;
  }

  stats() {
    let clients = 0;
    for (const r of this.rooms.values()) clients += r.clients.size;
    return { rooms: this.rooms.size, clients };
  }
}

module.exports = { Room, RoomManager, PALETTE };
