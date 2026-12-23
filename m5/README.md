# Sensor de putt en un M5StickC PLUS2

Firmware para el M5StickC PLUS2 atado al grip del putter. Lee el sensor de movimiento (MPU6886) a
400 Hz y detecta cada putt con el mismo algoritmo que el reloj (`src/putt.h`, portado de
`PuttDetector.kt`). En pantalla: cara, path, tempo, grados de subida y velocidad; con el botón del
costado, el recorrido de la cabeza visto desde arriba. Cada putt queda guardado y se manda por
Bluetooth al móvil.

- Botón M5 (frente): un toque pausa (no mide ni suena); dos toques seguidos vuelven a medir desde cero.
  Abajo de la pantalla dice qué hace cada botón.
- Botón del costado: menú (pausar / seguir, ver números o recorrido, calibrar el path con 5 putts
  rectos, diestra / zurda, sonido, nueva sesión, apagar). En el menú el costado baja y el M5 elige.
- Al encender, dejarlo quieto un segundo (mide el error del giróscopo).

Compilar: `pio run` → `.pio/build/stickc-plus2/firmware-merged.bin`, un solo archivo para grabar en
la dirección 0x0 (por ejemplo con https://espressif.github.io/esptool-js/ desde Chrome).

Probar el detector en la PC con los putts grabados en el reloj:
`g++ -O2 -std=c++17 -I src test/native/run_putts.cpp -o run_putts && ./run_putts ../wear/app/src/test/resources/putts_2026-12-10.csv`
(da los mismos valores que el detector del reloj).

Bluetooth: servicio UART de Nordic (6E400001-…), líneas de texto. Del móvil: `TIME <ms>`,
`SYNC <ts>` (manda los putts guardados después de ts y `END`), `LEFTY 0|1`, `INFO`. Del M5:
`INFO …` y `PUTT <cara,tempo,vel,subida,subida_ms,bajada_ms,ts,impacto,path>#<recorrido>`.

En el móvil (Golf MOVIL 0.22 o más nueva): con la app abierta busca el M5, se conecta sola, le pone
la hora y le pide los putts nuevos (`SYNC` desde el último que tiene). Se guardan en el móvil
(`m5_putts.txt`) y aparecen en la pestaña Putt junto con los del reloj, con su recorrido.

## Modo swing (0.7, rama `rango-m5`, sin probar todavía en el aparato)

Para el driving range de la tele (`juego/range.html`). Con el M5 en la punta del grip (el mismo
soporte), mide el swing completo: velocidad de la cabeza, cara, path y ataque en el impacto, y el
tempo. En este modo el sensor pasa a ±2000 °/s y ±16 g; si un swing muy rápido igual lo satura,
estima el pico con una parábola (lo marca como saturado y lo muestra en ámbar).

- Se activa solo cuando el range manda `MODE SWING` o `CLUB <id> <largo m>`; `MODE PUTT` vuelve
  al putt. También desde el menú: "Modo: putt / swing". Al prender arranca siempre en putt.
- Manda `SWING velocidad,cara,path,ataque,tempo,subidaMs,bajadaMs,ts,saturado`
  (m/s y grados; cara + cerrada, path + afuera→adentro, ataque + hacia arriba). No se guardan.
- Cómo calcula: quieta en el address toma la vertical y la dirección de la varilla (el eje Z del
  M5); la línea de juego es la horizontal perpendicular a la varilla. Integra el giróscopo
  desde ahí; el top es donde se invierte el giro y el impacto, donde la varilla vuelve a pasar
  por su posición del address (interpolado entre muestras, porque la cara gira ~2° por ms).
- Probado con swings simulados (`test/native/sim_swings.cpp`, incluye zurda y un driver que
  satura): velocidad ±2 %, cara y path ±1°, tempo ±25 ms.
  `g++ -O2 -std=c++17 -I src test/native/sim_swings.cpp -o sim && ./sim`
- Falta probarlo de verdad: en un swing real la varilla en el impacto no está igual que en el
  address (manos adelante), así que la cara y el path seguramente necesiten una calibración con
  5 golpes rectos, como el path del putt.

Binario listo para grabar: `firmware/golf-m5-0.7-swing.bin` (en 0x0, igual que siempre).
