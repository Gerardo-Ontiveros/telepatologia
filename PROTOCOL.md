# Protocolo Telepatología

Transporte: **WebSocket** (`ws://host:puerto`, sin ruta especial). Dos tipos de frames:

* **Texto (JSON):** control y anotaciones. Todo mensaje es un objeto con el campo discriminador `"t"`.
* **Binario:** video (frames JPEG con cabecera).

Límite de mensaje: **2 MB** (`maxPayload`); si se excede, el servidor cierra con código 1009.
El servidor envía *ping* WebSocket cada 30 s y termina las conexiones que no responden con *pong*.
HTTP: `GET /health` → `{"status":"ok","uptime":<s>,"rooms":n,"clients":n}`.

## 1. Roles

| Rol | Quién | Puede |
|---|---|---|
| `tv` | App TV | recibir todo, crear sala, exportar caso. **No** anota ni congela |
| `microscope` | Teléfono con cámara | enviar video (único rol que puede), anotar, congelar, exportar. **Uno por sala** |
| `annotator` | Teléfono remoto | anotar, congelar, exportar |

El servidor valida el rol de cada mensaje (`forbidden` si no corresponde) y solo hace broadcast **dentro de la sala**.

## 2. Salas y conexión

El cliente genera un `clientId` estable (string `[\w.:-]{1,64}`, p. ej. `c-3f9a1b2c4d5e`) y lo reutiliza al reconectar:
el servidor reemplaza el socket anterior con ese id y **conserva el color** asignado.

### Cliente → servidor

```json
{"t":"create","clientId":"c-123","name":"TV Sala A"}            // solo TV; crea sala y entra
{"t":"join","room":"4821","role":"annotator","clientId":"c-456","name":"Dra. Ruiz"}
```

### Servidor → cliente

```json
{"t":"room:created","room":"4821"}                               // solo tras "create"
{"t":"joined","room":"4821","id":"c-123","role":"tv","color":"#FF5252",
 "peers":[{"id":"c-123","role":"tv","name":"TV Sala A","color":"#FF5252"}],
 "frozen":false,
 "annotations":[ <Annotation>, ... ]}
{"t":"peer:join","peer":{"id","role","name","color"}}
{"t":"peer:leave","id":"c-456"}
{"t":"error","code":"room_not_found","message":"la sala no existe"}
```

Después de `joined`, quien llega tarde recibe **como frames binarios** el último frame en vivo y, si la sala está congelada, también el snapshot (§4).

Códigos de `error`: `bad_json`, `unknown_type`, `forbidden`, `not_joined`, `already_joined`, `bad_client_id`, `bad_role`,
`room_not_found`, `microscope_taken`, `bad_frame`, `bad_annotation`, `no_frame`, `limit`, `internal`.

El código de sala son **4 dígitos** (1000–9999). Una sala vacía se elimina tras 10 min (para permitir reconexiones).

## 3. Anotaciones

Coordenadas **normalizadas 0..1** respecto a la imagen (origen arriba-izquierda); el servidor recorta valores fuera de rango.

```json
Annotation = {"id":"a-9f3c","tool":"arrow","pts":[x1,y1,x2,y2],"text":"…",
              "author":"<clientId>","color":"#40C4FF","ts":1733580000000}
```

| `tool` | `pts` | Notas |
|---|---|---|
| `stroke` | `x0,y0,x1,y1,…` (≥ 1 punto) | trazo libre |
| `arrow` | `x1,y1,x2,y2` | de la cola a la punta |
| `circle` | `cx,cy,ex,ey` | centro y un punto del borde (radio = distancia) |
| `marker` | `x,y` | + `text` (máx. 200 caracteres) |

`author`, `color` y `ts` **los asigna el servidor**; el cliente no los envía.

### Sincronización

El servidor es la fuente de verdad. El emisor dibuja localmente al instante; el servidor guarda la anotación (para quien llegue tarde) y la reenvía a **todos los demás de la sala, sin eco al emisor**.
Excepciones, que sí llegan también al emisor: `ann:remove` y `ann:cleared`.

| Dirección | Mensaje | Efecto |
|---|---|---|
| C→S | `{"t":"ann:add","ann":{"id","tool","pts","text?"}}` | agrega. Idempotente por `id` |
| S→C | `{"t":"ann:add","ann":<Annotation completa>}` | |
| C→S | `{"t":"ann:stroke","id":"a-1","pts":[…],"end":false}` | **segmento** de un trazo libre: agrega puntos al trazo `id` (se crea al primer segmento). `end:true` marca el último |
| S→C | `{"t":"ann:stroke","id","pts","end","color","author"}` | los demás ven crecer el trazo |
| C→S | `{"t":"ann:undo"}` | borra la **última anotación propia** |
| S→C | `{"t":"ann:remove","id","by"}` | |
| C→S | `{"t":"ann:clear"}` | borra todas |
| S→C | `{"t":"ann:cleared","by"}` | |

Límites: 4000 números por mensaje, 40 000 por trazo, 2000 anotaciones por sala. Solo el autor puede agregar segmentos a su trazo.

## 4. Video (frames binarios)

```
offset  tamaño  campo
0       1       tipo: 1 = frame en vivo, 2 = snapshot congelado
1       4       id de frame (uint32, big endian)
5       8       timestamp de captura en ms desde epoch (uint64, big endian)
13      n       JPEG (debe empezar con FF D8)
```

* **Solo `microscope`** envía frames (tipo 1). El servidor responde `forbidden` a cualquier otro rol.
* El servidor retransmite el frame (mismo contenido) a los demás de la sala y guarda el último (`lastFrame`).
* **Control de flujo:** tras procesar cada frame el servidor envía al microscopio `{"t":"frame:ack","id":<id>}`.
  El microscopio mantiene como máximo **2 frames sin ack** y descarta (no encola) los siguientes. Además el servidor
  omite el frame para un espectador cuyo socket tenga >512 KB pendientes. Así la latencia no se acumula.
* Recomendado: ~640×480, JPEG calidad 60–70, 8–15 fps (configurable en la app).

## 5. Congelar imagen

| Dirección | Mensaje |
|---|---|
| C→S (`microscope`/`annotator`) | `{"t":"freeze"}` — error `no_frame` si aún no hay imagen |
| S→C (todos) | `{"t":"freeze:on","by":"<id>","frameId":n}` seguido de un frame binario **tipo 2** (el snapshot) |
| C→S | `{"t":"resume"}` |
| S→C | `{"t":"freeze:off","by":"<id>"}` |

Mientras la sala está congelada el servidor **descarta** los frames en vivo (pero sigue enviando `frame:ack`).
Las anotaciones se conservan al reanudar. Quien llega tarde a una sala congelada recibe `frozen:true` + snapshot.

## 6. Exportar caso

```json
C→S {"t":"case:export"}                                  // cualquier rol
S→todos {"t":"case:exported","dir":"4821-20261207-133000","snapshot":true,"annotations":3,"by":"c-456"}
```

El servidor escribe en `cases/<sala>-<AAAAMMDD-HHMMSS>/`:

* `snapshot.jpg` — el snapshot si está congelado; si no, el último frame en vivo.
* `annotations.json` — `{room, exportedAt, frozen, coordinates, peers, annotations}`.
