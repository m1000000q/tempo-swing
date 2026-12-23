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

## Driving range (`range.html`)

Simulador de juego largo en la tele. Con el M5 en el palo (debajo del grip) se mide el palo
(velocidad de cabeza, cara, path, ataque, tempo) y el juego calcula la bola: velocidad (smash del
palo), salida, spin estimado y el vuelo con arrastre y efecto Magnus. Los coeficientes están
ajustados con promedios de TrackMan (`herramientas/vuelo_fit.js`): driver de profesional ≈ 249 m de
carry (real 251), hierro 7 ≈ 161 (157), PW ≈ 120 (124). Sirve con bola de gomaespuma, con bola
real contra una red o sin bola. Palos de driver a sand, banderas de 50 a 230 m, vista detrás /
donde cayó / dispersión, promedios por palo, metros o yardas, tiro de prueba por nivel.

Mensaje que espera del M5: `SWING velocidad,cara,path,ataque,tempo,subidaMs,bajadaMs,ts,saturado`
(velocidad de cabeza en m/s ya con el largo del palo; cara + cerrada, path + afuera→adentro,
ataque + hacia arriba). Le manda al M5 `CLUB <id> <largo m>` al elegir palo. Mientras el
firmware no tenga el modo swing, también acepta las líneas `PUTT` (escala la velocidad al largo
del palo), pero un swing completo puede saturar el giróscopo.
