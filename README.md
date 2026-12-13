# Golf para Galaxy Watch

App de Wear OS (Galaxy Watch4 o más nuevo) con tres pantallas:

- **Distancias**: GPS del reloj + datos de OpenStreetMap. Muestra distancia al frente, centro y
  fondo del green del hoyo actual, bunkers y agua por delante (llegar / pasar), y mide la
  distancia de cada golpe. Cambia de hoyo solo al llegar al tee siguiente, o con ‹ ›.
  Golpes: cada swing completo (giroscopio) marca un golpe donde estás parada y cierra el
  anterior, así queda medido de bola a bola; el último del hoyo se cierra al quedarte quieta en
  el green. Un swing de práctica en el mismo lugar no cuenta doble. Tocar la línea de golpe lo
  marca a mano (chips, o si no lo detectó); mantenerla abre la lista, donde se elige el palo de
  cada golpe, se borran los falsos y se ve el promedio por palo.
  Los golpes se pasan al móvil: pestaña Golpes, con la distancia por palo (promedio, más corto y
  más largo) y cada vuelta hoyo por hoyo; se exportan en golpes.csv.
  Mantener apretada la pantalla vuelve a descargar el campo.
- **Tempo**: giroscopio a 200 Hz. Detecta address, tope e impacto y da el ratio subida:bajada
  (referencia 3:1) con un consejo corto.
- **Putt**: con el reloj atado al grip del putter, acelerómetro + giroscopio (lo más rápido que dé
  el reloj; el Galaxy Watch4 da 100 Hz). En el address toma la vertical; integra el giro y en el
  impacto (el golpe de la bola en el acelerómetro o, si no se ve, el péndulo de vuelta al ángulo del
  address) da el ángulo de la cara (abierta / cerrada), el path, el tempo del putt, la velocidad
  estimada de la cabeza y el largo del backswing. El path necesita una calibración (Ajustes › Putt:
  calibrar path: 5 putts rectos siguiendo una línea), que se repite cada vez que se ata el reloj.
  Diestro / zurdo en Ajustes.

- **App del celular** (`wear/mobile`): lee lo que sincroniza el reloj (swings y datos crudos del
  giroscopio) por la capa de datos de Wear OS. Muestra resumen, gráfico de proporción sobre tu rango,
  la lista de swings con la curva de cada uno, y exporta a CSV. Tiene el mismo id y la misma firma que
  la app del reloj, que es lo que exige Wear OS para que se hablen. Arriba se elige Swing o Putt.

## Estructura

- `wear/` – app Android/Wear OS en Kotlin, sin dependencias externas.
  - `SwingDetector.kt` – detección del swing (testeado con swings simulados).
  - `PuttDetector.kt` – detección del putt con cuaterniones (testeado con putts simulados).
  - `Course.kt` – lectura de OpenStreetMap y cálculo de distancias (testeado con un hoyo de prueba).
- `web/` – primer prototipo de tempo para celular (publicado en Vercel).

## Compilar

```
cd wear
echo "sdk.dir=/ruta/al/android-sdk" > local.properties
gradle :app:testDebugUnitTest :app:assembleRelease :mobile:assembleRelease
```

El APK del reloj queda en `wear/app/build/outputs/apk/release/` y el del celular en
`wear/mobile/build/outputs/apk/release/`. Se firma con `wear/signing/tempo.keystore`
(clave de desarrollo, contraseña `android`) para que cada versión se instale encima de la anterior.

Datos de campos © colaboradores de OpenStreetMap (ODbL).
