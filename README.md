# Telepatología con microscopio — Práctica 3, Programación de Smart TVs

```
App TV1  ─┐                 ┌─ App TV2
          ├──  Servidor  ───┤
Smartphone1┘   (WebSocket)  └─ Smartphone2
```

Un teléfono (**microscopio**) transmite su cámara; los participantes **anotan en tiempo real** (trazo libre, flecha,
círculo, marcador con nota) y todos lo ven sincronizado en las TVs. Se puede congelar la imagen, anotar sobre ella y exportar el caso.

```
server/       Node.js + ws, Dockerfile, docker-compose, systemd, tests, scripts/simulate.js
tv-app/       Android TV (Kotlin, Compose for TV, D-pad)
phone-app/    Android teléfono (Kotlin, Compose, CameraX) — modos Microscopio y Anotador
PROTOCOL.md   Especificación del protocolo (JSON + frames binarios)
```

## 1. Servidor

Configuración por variables de entorno: `PORT` (8080), `HOST` (0.0.0.0), `CASES_DIR` (`./cases`).
`GET /health` devuelve `{"status":"ok",...}`. Los logs muestran conexiones, altas/bajas de salas y casos exportados.

### Opción A — Docker (recomendada)

En el servidor Ubuntu (con Docker y el plugin compose):

```bash
cd server
docker compose up -d --build
docker compose logs -f
curl http://localhost:8080/health
```

Los casos exportados quedan en `server/cases/` (volumen). Cambiar el puerto publicado: `PORT=9000 docker compose up -d`.

### Opción B — systemd

```bash
# Node 20+ instalado (p. ej. con NodeSource)
sudo useradd --system --home /opt/telepatologia --shell /usr/sbin/nologin telepatologia
sudo mkdir -p /opt/telepatologia/cases
sudo cp -r server/package*.json server/src /opt/telepatologia/
cd /opt/telepatologia && sudo npm ci --omit=dev
sudo chown -R telepatologia: /opt/telepatologia
sudo cp server/telepatologia.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now telepatologia
journalctl -u telepatologia -f
```

Abre el puerto si usas firewall: `sudo ufw allow 8080/tcp`.

### Desarrollo local y pruebas

```bash
cd server
npm install
npm start              # ws://localhost:8080
npm test               # 24 tests (node:test): salas, roles, broadcast por sala, estado para quien llega tarde, exportar, maxPayload, heartbeat
npm run simulate       # prueba de punta a punta: 2 TV + 2 teléfonos (levanta un servidor temporal)
node scripts/simulate.js ws://IP_DEL_SERVIDOR:8080   # contra el servidor ya desplegado
```

## 2. Apps Android

Los APK de debug ya compilados están en:

* `tv-app/app/build/outputs/apk/debug/app-debug.apk`
* `phone-app/app/build/outputs/apk/debug/app-debug.apk`

Para regenerarlos: `cd tv-app && ./gradlew assembleDebug` (y lo mismo en `phone-app`). Se necesita el JDK de Android Studio (`JAVA_HOME`).

### Instalar

```bash
adb connect IP_DE_LA_TV:5555          # TV física (activar "Depuración por red/USB" en opciones de desarrollador)
adb -s IP_DE_LA_TV:5555 install -r tv-app/app/build/outputs/apk/debug/app-debug.apk
adb -s <serial-telefono> install -r phone-app/app/build/outputs/apk/debug/app-debug.apk
```

### Configurar la URL del servidor (en cada app)

La URL **no está en el código**: en *Configurar servidor* se escribe IP/host y puerto (se guardan en SharedPreferences).
Por defecto `ws://10.0.2.2:8080` (el host visto desde el emulador). Para dispositivos físicos usa la IP LAN del servidor
(p. ej. `192.168.1.50`, puerto `8080`). Las apps permiten `ws://` sin cifrar (`network_security_config`).

## 3. Probar con 2 emuladores de TV y 2 teléfonos

1. Arranca el servidor en tu PC (`npm start`). Desde los emuladores el servidor es `10.0.2.2:8080` (valor por defecto).
2. Crea/arranca 2 AVD *Android TV* y 2 AVD de teléfono (o 1 real + 1 emulador). Instala el APK de TV en las dos TV y el de teléfono en los dos teléfonos.
3. **TV1:** *Crear sala* → muestra el código de 4 dígitos. **TV2:** *Unirme con un código* → teclado numérico con el D-pad → *Unirme*.
4. **Smartphone1:** rol *Microscopio*, escribe el código, concede el permiso de cámara. **Smartphone2:** rol *Anotador* + código.
5. Cámara en emuladores: en AVD abre *Extended controls → Camera* y usa la escena virtual (o "webcam0" para tu webcam).
6. Si los dispositivos están en máquinas distintas, en *Configurar servidor* pon la IP LAN del servidor.

### Controles

* **TV (D-pad):** ▲▼ recorre la lista de notas (la nota enfocada se resalta con halo pulsante sobre la imagen); ◄► / ▼ llegan a *Exportar caso* y *Salir*. OK activa el botón enfocado. *Atrás* sale de la sala.
* **Teléfono:** herramientas Trazo / Flecha / Círculo / Nota (toca para colocar el marcador y escribe el texto), *Deshacer* (solo lo propio), *Limpiar todo*, *Congelar / Reanudar vivo*, *Exportar caso*.
  El microscopio además tiene **zoom digital**, **linterna**, **pausa** y **fps (8–15)**.
* Cada usuario tiene su color (círculo junto a las herramientas).

## 4. Guion de demo

1. Servidor arriba (`curl /health`). TV1 muestra el código en grande; TV2, Smartphone1 (microscopio) y Smartphone2 (anotador) se unen. El panel de la TV lista a los conectados.
2. **Stream en ambas TVs:** apunta Smartphone1 a una muestra; ambas TVs muestran el video en vivo (badge "● EN VIVO"). Prueba zoom y linterna.
3. **Trazo en < 300 ms:** con Smartphone2 dibuja un trazo libre; aparece en TV1, TV2 y Smartphone1 mientras se dibuja (`npm run simulate` mide la latencia en el servidor).
4. **Congelar:** en Smartphone2 pulsa *Congelar*: ambas TVs muestran "IMAGEN CONGELADA" con la misma imagen; anota flechas y círculos sobre ella.
5. **Nota:** Smartphone2 → *Nota*, toca la imagen y escribe "Núcleo atípico". En la TV navega con ▲▼ por la lista y observa cómo se resalta cada anotación.
6. *Deshacer* (solo quita lo propio) y *Reanudar vivo*.
7. **Exportar:** *Exportar caso* (teléfono o TV) → aviso "Caso guardado…" y en el servidor `server/cases/<sala>-<fecha>/{snapshot.jpg,annotations.json}`.
8. **Resiliencia:** apaga el servidor unos segundos: las apps muestran "Reconectando… (intento n)" y vuelven a entrar solas a la sala. Una TV que se une tarde recibe el último frame/snapshot y todas las anotaciones.

## 5. Decisiones de diseño

* **Control de flujo:** ventana de 2 frames sin `frame:ack` en el microscopio + `STRATEGY_KEEP_ONLY_LATEST` de CameraX + descarte en el servidor para espectadores lentos + `SharedFlow` con `DROP_OLDEST` al decodificar. Ver `FrameStreamer.kt`, `Room.handleBinary` y `WsClient.kt`.
* **YUV→JPEG:** `YuvJpeg.kt` (YUV_420_888 → NV21 respetando strides → rotación sobre bytes → `YuvImage.compressToJpeg`, calidad 65). La resolución es la más cercana a 640×480 que soporte la cámara (4:3).
* **Sincronización de anotaciones:** coordenadas normalizadas; el servidor es la fuente de verdad (asigna autor/color, guarda estado, retransmite sin eco). Ver `Room.js` y `PROTOCOL.md §3`.
* **Reconexión:** backoff exponencial 1 s → 15 s con jitter; el `clientId` persistente permite reentrar con el mismo rol/color.
* **Código compartido:** `protocol/` (y `render/AnnotationRenderer.kt`) están duplicados e idénticos en ambas apps (sin módulo compartido, como pide la práctica). Su contenido idéntico se puede verificar con `diff -r`.
* **Dependencias añadidas:** OkHttp 4.12 (WebSocket), kotlinx.serialization-json 1.9 (JSON), kotlinx-coroutines-android 1.10, lifecycle-viewmodel-compose (ViewModel, ya en el ecosistema AndroidX), CameraX 1.5 (solo teléfono). Servidor: `ws`. No se tocaron versiones de Gradle/AGP/Kotlin; solo se añadió el plugin `kotlin-serialization` con la misma versión de Kotlin (2.2.10).

## 6. Limitaciones conocidas

* Sin autenticación ni TLS (red local de laboratorio). Para internet, poner un proxy inverso con `wss://` y cambiar el esquema en `ServerConfigStore`.
* Las anotaciones no se reproyectan si la cámara se mueve (viven en coordenadas de pantalla sobre el vivo); por eso se recomienda congelar antes de anotar con precisión.
* Un solo microscopio por sala. Las TVs no anotan (solo visualizan/navegan notas y exportan).
