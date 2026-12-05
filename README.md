# Golf para Galaxy Watch

App de Wear OS (Galaxy Watch4 o más nuevo) con dos pantallas:

- **Distancias**: GPS del reloj + datos de OpenStreetMap. Muestra distancia al frente, centro y
  fondo del green del hoyo actual, bunkers y agua por delante (llegar / pasar), y mide la
  distancia de un golpe. Cambia de hoyo solo al llegar al tee siguiente, o con ‹ ›.
  Mantener apretada la pantalla vuelve a descargar el campo.
- **Tempo**: giroscopio a 200 Hz. Detecta address, tope e impacto y da el ratio subida:bajada
  (referencia 3:1) con un consejo corto.

- **App del celular** (`wear/mobile`): lee lo que sincroniza el reloj (swings y datos crudos del
  giroscopio) por la capa de datos de Wear OS. Muestra resumen, gráfico de proporción sobre tu rango,
  la lista de swings con la curva de cada uno, y exporta a CSV. Tiene el mismo id y la misma firma que
  la app del reloj, que es lo que exige Wear OS para que se hablen.

## Estructura

- `wear/` – app Android/Wear OS en Kotlin, sin dependencias externas.
  - `SwingDetector.kt` – detección del swing (testeado con swings simulados).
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
