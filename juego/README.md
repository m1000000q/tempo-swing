# Juego de putt (hoyos reales)

Página web que se conecta al M5 por Bluetooth (Chrome en compu o Android) y simula cada putt
en un green real (Centro Nacional de Golf y Barberán, de OpenStreetMap) en 3D.
Publicada en https://putt-juego.vercel.app

- `plantilla.html`: el juego (Three.js en `lib/`, versión 0.160).
- `armar.py`: lee los campos de `wear/app/src/main/assets/courses/` y arma `index.html`
  (`python3 juego/armar.py`). Las caídas de cada green son inventadas: el mapa no trae alturas.
- Bluetooth: el mismo protocolo que Golf MOVIL (`TIME`, `INFO`, líneas `PUTT …`). El M5 acepta un
  solo aparato a la vez.

Imágenes (Poly Haven, CC0): fondo y luz `limpopo_golf_course`, detalle de pasto `leafy_grass`
y `sparse_grass`, arena `park_sand`. Three.js 0.187.

## Campos de EE. UU. con caídas reales

Pebble Beach, Bethpage Black, Pinehurst No. 2, Torrey Pines South, TPC Sawgrass (Stadium),
Chambers Bay, Whistling Straits y TPC Harding Park. Las formas salen de OpenStreetMap y las
alturas del green del LiDAR público del USGS (3DEP, 1 m), suavizadas y guardadas en `dem/`.
Faltan unos pocos hoyos que OpenStreetMap no tiene mapeados.

Para regenerarlos (desde `juego/herramientas/`): `python3 osmapi.py <campo> <lat> <lon> [radio]`
y después `python3 lidar.py <campo>`; luego copiar los `us_courses_*.json` a `cursos_eeuu.json`
y correr `armar.py`.

## Repaso del putt e idioma

Después de cada putt: Repetir (R), Desde arriba / Desde atrás (V), con la línea recta al hoyo,
el quiebre máximo y dónde quedó. Fichas con velocidad de cabeza y de bola, cara, path, tempo,
backswing y recorrido. Botón English / Español (arranca en el idioma del navegador).

## Firmware del M5 en la web

`putt-juego.vercel.app/m5/` tiene siempre el último firmware del M5 para bajar (`golf-putt-m5.bin`,
más una copia con la versión) y los pasos para cargarlo. Cada `pio run` en `m5/` deja el archivo en
`juego/m5/` (lo hace `m5/extra_script.py`); al publicar el juego, se publica también la carpeta `m5/`.
