'use strict';
const http = require('node:http');
const path = require('node:path');
const { WebSocketServer, WebSocket } = require('ws');
const { RoomManager } = require('./room');
const { ProtocolError, isId, ROLES } = require('./protocol');
const { exportCase } = require('./cases');

const MAX_PAYLOAD = 2 * 1024 * 1024; // 2 MB: un JPEG 640x480 pesa ~30-60 KB
const SLOW_CLIENT_BYTES = 512 * 1024; // si un espectador acumula esto sin enviar, se le saltan frames

function log(...a) {
  console.log(new Date().toISOString(), ...a);
}

/**
 * Crea (sin escuchar) el servidor HTTP+WS. Devuelve { server, wss, rooms, start(), stop() }.
 */
function createServer({
  port = 8080,
  host = '0.0.0.0',
  casesDir = path.join(__dirname, '..', 'cases'),
  heartbeatMs = 30000,
  roomTtlMs = 10 * 60 * 1000,
  quiet = false,
} = {}) {
  const say = quiet ? () => {} : log;
  const rooms = new RoomManager({ ttlMs: roomTtlMs });
  const startedAt = Date.now();

  const server = http.createServer((req, res) => {
    if (req.method === 'GET' && req.url === '/health') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ status: 'ok', uptime: Math.round((Date.now() - startedAt) / 1000), ...rooms.stats() }));
      return;
    }
    res.writeHead(404, { 'Content-Type': 'text/plain' });
    res.end('Not found');
  });

  const wss = new WebSocketServer({ server, maxPayload: MAX_PAYLOAD });

  wss.on('connection', (ws, req) => {
    const remote = req.socket.remoteAddress;
    const state = { conn: null, room: null };
    say(`[ws] conexion desde ${remote}`);

    // Heartbeat: en cada ciclo se marca __alive=false y se envia ping; el pong lo reactiva.
    ws.__alive = true;
    ws.on('pong', () => { ws.__alive = true; });

    const sendJson = (obj) => {
      if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
    };
    const sendError = (code, message) => sendJson({ t: 'error', code, message });

    const makeConn = (id, role, name) => ({
      id, role, name, color: null,
      send: sendJson,
      sendBinary(buf, { droppable }) {
        if (ws.readyState !== WebSocket.OPEN) return;
        // Control de flujo en el servidor: a un espectador lento se le descartan
        // frames en vez de encolarlos, asi la latencia nunca se acumula.
        if (droppable && ws.bufferedAmount > SLOW_CLIENT_BYTES) return;
        ws.send(buf, { binary: true });
      },
      close() { try { ws.terminate(); } catch { /* ya cerrado */ } },
    });

    ws.on('message', async (data, isBinary) => {
      try {
        if (isBinary) {
          if (!state.room) throw new ProtocolError('not_joined', 'primero crea o unete a una sala');
          state.room.handleBinary(state.conn, Buffer.isBuffer(data) ? data : Buffer.concat(data));
          return;
        }
        let msg;
        try { msg = JSON.parse(data.toString('utf8')); } catch { throw new ProtocolError('bad_json', 'JSON invalido'); }
        if (!msg || typeof msg.t !== 'string') throw new ProtocolError('bad_json', 'falta el campo t');

        if (msg.t === 'create' || msg.t === 'join') {
          if (state.room) throw new ProtocolError('already_joined', 'ya estas en una sala');
          if (!isId(msg.clientId)) throw new ProtocolError('bad_client_id', 'clientId invalido');
          const name = typeof msg.name === 'string' ? msg.name.slice(0, 40) : '';
          let room;
          if (msg.t === 'create') {
            // Solo una TV crea salas (es la que muestra el codigo grande).
            if (msg.role !== undefined && msg.role !== 'tv') throw new ProtocolError('forbidden', 'solo tv puede crear salas');
            room = rooms.create();
            sendJson({ t: 'room:created', room: room.code });
            say(`[sala ${room.code}] creada`);
          } else {
            room = rooms.get(msg.room);
            if (!room) throw new ProtocolError('room_not_found', 'la sala no existe');
            if (!ROLES.includes(msg.role)) throw new ProtocolError('bad_role', 'rol invalido');
          }
          const role = msg.t === 'create' ? 'tv' : msg.role;
          const conn = makeConn(msg.clientId, role, name);
          room.join(conn);
          state.conn = conn;
          state.room = room;
          say(`[sala ${room.code}] +${role} "${name}" (${conn.id}) -> ${room.clients.size} clientes`);
          return;
        }

        if (!state.room) throw new ProtocolError('not_joined', 'primero crea o unete a una sala');
        if (msg.t === 'case:export') {
          // la validacion de permisos vive en Room; aqui solo se hace el I/O
          state.room.handleMessage(state.conn, msg);
          const r = await exportCase(state.room, casesDir);
          say(`[sala ${state.room.code}] caso exportado en ${r.dir}`);
          state.room.broadcast({ t: 'case:exported', ...r, by: state.conn.id });
          return;
        }
        state.room.handleMessage(state.conn, msg);
      } catch (e) {
        if (e instanceof ProtocolError) sendError(e.code, e.message);
        else { say('[error]', e); sendError('internal', 'error interno'); }
      }
    });

    ws.on('close', () => {
      if (state.room && state.conn) {
        state.room.leave(state.conn);
        say(`[sala ${state.room.code}] -${state.conn.role} (${state.conn.id}) -> ${state.room.clients.size} clientes`);
      }
      say(`[ws] cierre ${remote}`);
    });
    ws.on('error', (e) => say(`[ws] error ${remote}: ${e.message}`));
  });

  let hb = null;
  let sweeper = null;

  function start() {
    hb = setInterval(() => {
      for (const ws of wss.clients) {
        // sin pong desde el ultimo ciclo => cliente muerto
        if (ws.__alive === false) { ws.terminate(); continue; }
        ws.__alive = false;
        ws.ping();
      }
    }, heartbeatMs);
    sweeper = setInterval(() => {
      for (const code of rooms.sweep()) say(`[sala ${code}] eliminada por inactividad`);
    }, Math.min(60000, roomTtlMs));
    return new Promise((resolve) => server.listen(port, host, () => {
      const addr = server.address();
      say(`Servidor escuchando en ${host}:${addr.port} (ws + GET /health)`);
      resolve(addr.port);
    }));
  }

  function stop() {
    clearInterval(hb);
    clearInterval(sweeper);
    for (const ws of wss.clients) ws.terminate();
    return new Promise((resolve) => wss.close(() => server.close(() => resolve())));
  }

  return { server, wss, rooms, start, stop };
}

module.exports = { createServer, MAX_PAYLOAD };

if (require.main === module) {
  const port = Number(process.env.PORT) || 8080;
  const host = process.env.HOST || '0.0.0.0';
  const casesDir = process.env.CASES_DIR || path.join(__dirname, '..', 'cases');
  const app = createServer({ port, host, casesDir });
  app.start();
  const shutdown = () => { log('apagando...'); app.stop().then(() => process.exit(0)); };
  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}
