'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');

function stamp(d = new Date()) {
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`;
}

/**
 * Guarda el caso en <baseDir>/<sala>-<fecha>/ : snapshot.jpg + annotations.json.
 * Devuelve { dir, snapshot: boolean, annotations: n }.
 */
async function exportCase(room, baseDir, now = new Date()) {
  const { jpeg, annotations, peers } = room.exportData();
  const name = `${room.code}-${stamp(now)}`;
  const dir = path.join(baseDir, name);
  await fs.mkdir(dir, { recursive: true });
  if (jpeg) await fs.writeFile(path.join(dir, 'snapshot.jpg'), jpeg);
  const doc = {
    room: room.code,
    exportedAt: now.toISOString(),
    frozen: room.frozen,
    coordinates: 'normalizadas 0..1 respecto al snapshot (origen arriba-izquierda)',
    peers,
    annotations,
  };
  await fs.writeFile(path.join(dir, 'annotations.json'), JSON.stringify(doc, null, 2));
  return { dir: name, snapshot: !!jpeg, annotations: annotations.length };
}

module.exports = { exportCase, stamp };
