'use strict';
/**
 * Constantes, validacion y codec binario del protocolo (ver ../../PROTOCOL.md).
 */

const ROLES = ['tv', 'microscope', 'annotator'];
const TOOLS = ['stroke', 'arrow', 'circle', 'marker'];

// ---- Frames binarios -------------------------------------------------------
// [0]      u8   tipo (1 = frame en vivo, 2 = snapshot congelado)
// [1..4]   u32  id de frame (big endian)
// [5..12]  u64  timestamp ms (epoch, big endian) del momento de captura
// [13..]   JPEG
const HEADER_BYTES = 13;
const FRAME_LIVE = 1;
const FRAME_SNAPSHOT = 2;

function encodeFrame(type, id, ts, jpeg) {
  const h = Buffer.alloc(HEADER_BYTES);
  h.writeUInt8(type, 0);
  h.writeUInt32BE(id >>> 0, 1);
  h.writeBigUInt64BE(BigInt(Math.trunc(ts)), 5);
  return Buffer.concat([h, jpeg]);
}

/** Devuelve {type,id,ts,jpeg} o null si el buffer no es un frame valido. */
function decodeFrame(buf) {
  if (!Buffer.isBuffer(buf) || buf.length <= HEADER_BYTES + 2) return null;
  const type = buf.readUInt8(0);
  if (type !== FRAME_LIVE && type !== FRAME_SNAPSHOT) return null;
  const jpeg = buf.subarray(HEADER_BYTES);
  if (jpeg[0] !== 0xff || jpeg[1] !== 0xd8) return null; // magic JPEG
  return { type, id: buf.readUInt32BE(1), ts: Number(buf.readBigUInt64BE(5)), jpeg };
}

// ---- Permisos por rol ------------------------------------------------------
const ALL = ROLES;
const DRAWERS = ['microscope', 'annotator'];
const PERMISSIONS = {
  'ann:add': DRAWERS,
  'ann:stroke': DRAWERS,
  'ann:undo': DRAWERS,
  'ann:clear': DRAWERS,
  freeze: DRAWERS,
  resume: DRAWERS,
  'case:export': ALL,
  'ping:app': ALL,
};

// ---- Validacion ------------------------------------------------------------
class ProtocolError extends Error {
  constructor(code, message) {
    super(message || code);
    this.code = code;
  }
}

const MAX_PTS_PER_MSG = 4000; // numeros (x,y,x,y...) por mensaje
const MAX_STROKE_PTS = 40000; // numeros por trazo completo
const MAX_TEXT = 200;
const MAX_ANNOTATIONS = 2000;

function isId(s) {
  return typeof s === 'string' && s.length >= 1 && s.length <= 64 && /^[\w.:-]+$/.test(s);
}

function cleanPts(pts, label = 'pts') {
  if (!Array.isArray(pts) || pts.length === 0 || pts.length % 2 !== 0 || pts.length > MAX_PTS_PER_MSG) {
    throw new ProtocolError('bad_annotation', `${label} invalido (par de coordenadas, max ${MAX_PTS_PER_MSG})`);
  }
  return pts.map((n) => {
    if (typeof n !== 'number' || !Number.isFinite(n)) throw new ProtocolError('bad_annotation', 'coordenada no numerica');
    return Math.min(1, Math.max(0, n)); // coordenadas normalizadas 0..1
  });
}

/** Valida y normaliza una anotacion completa (ann:add). No asigna autor/color. */
function validateAnnotation(a) {
  if (!a || typeof a !== 'object') throw new ProtocolError('bad_annotation', 'ann requerido');
  if (!isId(a.id)) throw new ProtocolError('bad_annotation', 'id invalido');
  if (!TOOLS.includes(a.tool)) throw new ProtocolError('bad_annotation', 'tool invalida');
  const pts = cleanPts(a.pts);
  const need = { stroke: null, arrow: 4, circle: 4, marker: 2 }[a.tool];
  if (need !== null && pts.length !== need) {
    throw new ProtocolError('bad_annotation', `${a.tool} requiere ${need} numeros en pts`);
  }
  const out = { id: a.id, tool: a.tool, pts };
  if (a.tool === 'marker') {
    const text = typeof a.text === 'string' ? a.text.slice(0, MAX_TEXT) : '';
    out.text = text;
  }
  return out;
}

module.exports = {
  ROLES, TOOLS, HEADER_BYTES, FRAME_LIVE, FRAME_SNAPSHOT, PERMISSIONS,
  encodeFrame, decodeFrame, ProtocolError, validateAnnotation, cleanPts, isId,
  MAX_STROKE_PTS, MAX_ANNOTATIONS,
};
