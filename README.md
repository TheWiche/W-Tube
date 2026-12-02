# W-Tube

**W-Tube** es un navegador Android TV dedicado exclusivamente a **YouTube TV** (`https://www.youtube.com/tv`), construido en **Kotlin** sobre **Mozilla GeckoView** con **uBlock Origin** integrado y activo desde el primer arranque, sin barra de direcciones, pestañas ni configuraciones manuales.

---

## Características principales

- **Bloqueo de anuncios automático desde el primer inicio:** integra **uBlock Origin (`1.77.4`)** como WebExtension nativa (`WebExtensionController.ensureBuiltIn`) antes de cargar YouTube TV. Conserva su almacenamiento y mantiene sus listas de filtros actualizadas entre reinicios.
- **Modo YouTube TV puro a pantalla completa:** abre directamente `https://www.youtube.com/tv` en modo inmersivo real, manteniendo ocultas las barras del sistema y redirigiendo cualquier intento de salto hacia YouTube móvil o de escritorio de vuelta a `/tv`.
- **Spoofing de Smart TV configurable:** envía un `User-Agent` compatible con Smart TV (`Samsung Tizen Smart TV` por defecto, con opción de alternar a `Cobalt Android TV` o `PS4 Leanback` desde el Menú rápido).
- **Experiencia nativa Android TV (Leanback):**
  - Banner TV (`320×180`), soporte `LEANBACK_LAUNCHER` y compatibilidad sin pantalla táctil.
  - Mapeo dedicado del mando a distancia (`D-Pad Center -> Enter`, botones multimedia conectados a `MediaSession`, y `Atrás -> Escape` interno).
  - Protección contra cierres accidentales: `Atrás` navega siempre dentro de la interfaz de YouTube TV y solo permite salir tras **doble pulsación** en la pantalla principal (con aviso en pantalla) o confirmación explícita.
- **Sesión persistente y reproducción continua:** conserva cookies y almacenamiento local tras vincular tu cuenta mediante código/QR (`yt.be/activate`), mantiene la pantalla encendida (`FLAG_KEEP_SCREEN_ON`) y habilita aceleración por hardware.
- **Interfaz mínima y recuperación ante fallos:**
  - Pantalla de carga oscura de alto contraste mientras inicializa GeckoView y uBlock Origin.
  - Pantalla de error usable con control remoto (`Reintentar` / `Menú rápido`) cuando no hay internet, con reconexión automática al recuperar red.
  - **Menú rápido** discreto para recargar, verificar el estado en vivo de uBlock Origin, cambiar perfil Smart TV, limpiar caché (sin cerrar sesión), cerrar sesión o salir.

---

## Descargas (Releases) y optimización de tamaño

GeckoView embebe el motor completo de Firefox (`.so` nativos), por lo que en **Release** se aplican **R8 (`isMinifyEnabled`)**, **Resource Shrinking (`isShrinkResources`)**, **compresión de librerías nativas (`useLegacyPackaging = true`)** y **ABI Splits** para reducir cada APK en más de un **82%** respecto a una compilación universal sin comprimir (~510 MB).

Elige la compilación adecuada para tu dispositivo:

| Archivo | Arquitectura | Tamaño aprox. | Dispositivos recomendados |
| :--- | :--- | :---: | :--- |
| `wtube-v1.0.0-arm64-v8a-release.apk` | **64-bit ARM** (`arm64-v8a`) | **~92 MB** | **Recomendado.** Google TV Streamer, Nvidia Shield TV Pro, Xiaomi TV Box S (2ª gen+), Android TV modernos (64-bit) y teléfonos Android modernos. |
| `wtube-v1.0.0-armeabi-v7a-release.apk` | **32-bit ARM** (`armeabi-v7a`) | **~90 MB** | Chromecast con Google TV HD/4K (32-bit OS), Mi Box S (1ª gen), Fire TV/TV Boxes económicos o antiguos (32-bit). |
| `wtube-v1.0.0-x86_64-release.apk` | **64-bit x86** (`x86_64`) | **~97 MB** | Emuladores Android Studio, Android-x86, PCs / mini-PCs con Android TV. |
| `wtube-v1.0.0-universal-release.apk` | **Todas las ABIs** | **~235 MB** | Úsalo solo si no conoces la arquitectura de tu dispositivo. |

> **Nota sobre instalación:** si instalas por ADB en Android TV:
> ```bash
> adb install -r wtube-v1.0.0-arm64-v8a-release.apk
> ```

---

## ¿Funciona en teléfonos y tablets?

**Sí, se puede instalar y usar en teléfonos y tablets Android (`Android 8.0+ / API 26+`)**, aunque conviene tener en cuenta cómo funciona la interfaz web de YouTube TV:

- **Lo que funciona:**
  - El manifiesto declara `android.software.leanback` y `android.hardware.touchscreen` con `required="false"`, e incluye el launcher estándar.
  - Se ejecuta en modo horizontal a pantalla completa con uBlock Origin activo y reproducción sin anuncios.
  - En dispositivos táctiles que **no son Android TV**, W-Tube muestra un botón discreto **`Menú rápido`** en la esquina superior derecha para abrir el menú con un toque (oculto automáticamente en Android TV).
- **Limitación propia de `youtube.com/tv`:**
  - Google diseñó `youtube.com/tv` exclusivamente para navegación espacial con cruceta (`D-Pad` / `Enter`), no para desplazamiento táctil por arrastre (`swipe`). En teléfono podrás pulsar elementos visibles y reproducir vídeos, o usar un mando Bluetooth / teclado, pero para uso táctil diario en móvil sigue siendo más cómodo un cliente móvil tradicional.

---

## Controles del mando a distancia

| Botón / Atajo | Acción |
| :--- | :--- |
| **Flechas D-Pad** | Navegación espacial dentro de YouTube TV (o en el Menú rápido / pantalla de error) |
| **OK / Enter (`DPAD_CENTER`)** | Seleccionar elemento (`Enter` en YouTube TV) |
| **Atrás (pulsación corta)** | Retrocede dentro de YouTube TV (cerrar reproductor, menús o volver en flujo de login). En la pantalla principal solicita **doble pulsación** para salir |
| **Atrás (pulsación larga) / Menú / Ajustes** | Abre o cierra el **Menú rápido** |
| **Play / Pause / Stop / Siguiente / Anterior / Avance / Retroceso** | Control directo vía `MediaSession` y atajos nativos de YouTube TV |

---

## Arquitectura del proyecto

```text
app/src/main/java/com/wtube/tv/
├── WTubeApplication.kt                # Singletons de configuración y motor Gecko
├── config/
│   └── AppConfig.kt                   # Reglas de URLs, detección de Home TV y perfiles User-Agent
├── engine/
│   ├── GeckoEngineManager.kt          # GeckoRuntime, ajustes globales y limpieza StorageController
│   ├── WebExtensionManager.kt         # Registro/verificación automática de uBlock Origin (ensureBuiltIn)
│   └── YouTubeTvSessionController.kt  # GeckoSession, UA Smart TV, permisos autoplay/EME y MediaSession
├── input/
│   └── RemoteKeyMapper.kt             # Mapeo puro de control remoto, atajos y doble Atrás seguro
└── ui/
    ├── MainActivity.kt                # Activity inmersiva Leanback/táctil y ciclo de vida
    ├── QuickMenuController.kt         # Menú rápido navegable por D-Pad y toque
    ├── NetworkMonitor.kt              # Detección reactiva de red y reconexión automática
    └── UiState.kt                     # Modelos de estado de UI y extensión
```

---

## Compilar desde el código fuente

### Requisitos
- **Android SDK** (Platform `android-36`, `minSdk = 26`, `targetSdk = 36`)
- **JDK 17+** (probado con JDK 25 y Gradle `9.4.1` / AGP `9.2.1`)

### Integración automática de uBlock Origin
No es necesario descargar ni extraer manualmente el `.xpi` si cuentas con acceso a internet:
- La tarea Gradle `prepareUBlockExtension` en [app/build.gradle.kts](app/build.gradle.kts) descarga automáticamente el `.xpi` firmado oficial de [`gorhill/uBlock`](https://github.com/gorhill/uBlock/releases) (`1.77.4`) y lo extrae en los assets generados (conservando `_locales/` mediante `ignoreAssetsPattern`).
- **Compilación offline / versión personalizada:** coloca tu archivo `.xpi` en `extensions/ublock_origin.xpi` y Gradle lo usará automáticamente.

### Comandos
```bash
# Ejecutar pruebas unitarias y generar APK debug
./gradlew testDebugUnitTest assembleDebug

# Generar APKs release optimizados (por ABI + universal)
./gradlew assembleRelease
```

Para firmar los APKs `release` con tu propia llave, crea un archivo `keystore.properties` en la raíz (ignorado por Git):
```properties
storeFile=mi-keystore.jks
storePassword=tu_password
keyAlias=tu_alias
keyPassword=tu_key_password
```
