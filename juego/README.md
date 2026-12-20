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
