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
