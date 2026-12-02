# W-Tube

**W-Tube** es un navegador dedicado a **YouTube** sin anuncios, construido en **Kotlin** sobre **Mozilla GeckoView** con **uBlock Origin (`1.77.4`)** integrado y activo automáticamente desde el primer inicio.

Se adapta de forma inteligente al dispositivo donde se ejecute:
- En **Android TV / Google TV:** carga la interfaz oficial de Smart TV (`https://www.youtube.com/tv`) a pantalla completa inmersiva con control remoto nativo.
- En **teléfonos y tablets Android:** cambia automáticamente a **Modo Móvil** (`https://m.youtube.com`) con scroll táctil fluido, rotación libre, pantalla completa automática al reproducir vídeos y botón táctil discreto para el menú rápido.

---

## Características principales

- **Bloqueo de anuncios en doble capa (cero anuncios y arranque instantáneo):**
  - **uBlock Origin (`1.77.4`):** integrado como WebExtension nativa (`WebExtensionController.ensureBuiltIn`) antes de la primera carga, conservando su almacenamiento y actualizando listas entre reinicios.
  - **W-Tube AdGuard Companion (`wtube-adguard@wtube.tv`):** extensión ligera integrada que limpia al vuelo `adPlacements`, `playerAds` y `adSlots` en las respuestas JSON (`/youtubei/v1/player` y `/next`) vía `webRequest.filterResponseData`, evita demoras/timeouts negros antes de reproducir vídeos y salta o colapsa cualquier anuncio residual en TV y móvil.
- **Modo Dual Automático (TV / Móvil):**
  - **Modo TV:** abre `https://www.youtube.com/tv` sin barras ni pestañas, con `User-Agent` de Smart TV configurable (`Samsung Tizen`, `Cobalt Android TV` o `PS4 Leanback`), bloqueo de redirecciones hacia móvil/escritorio y factor de fuente fijo (`1.0x`) para que los botones no se desborden en TV Boxes `720p`/`1080p`.
  - **Modo Móvil:** abre `https://m.youtube.com` con viewport móvil, desplazamiento táctil nativo, respeto a barras/notch (Android 15+ edge-to-edge), rotación adaptativa y fullscreen automático en horizontal al ampliar un vídeo.
  - Puedes alternar manualmente entre **`Automático`**, **`Forzar TV`** y **`Forzar Móvil`** desde el **Menú rápido**.
- **Experiencia nativa Android TV (Leanback):**
  - Ícono propio (`W` + botón Play) y banner Leanback (`320×180`) para el launcher de Android TV.
  - Mapeo dedicado del mando a distancia (`D-Pad Center -> Enter`, botones multimedia conectados a `MediaSession`, y `Atrás -> Escape` interno).
  - Protección contra cierres accidentales: `Atrás` navega siempre dentro de YouTube (o historial/fullscreen en móvil) y solo sale tras **doble pulsación** en la pantalla principal.
- **Sesión persistente y reproducción continua:** conserva cookies y almacenamiento local tras iniciar sesión o vincular tu cuenta (`yt.be/activate`), mantiene la pantalla encendida (`FLAG_KEEP_SCREEN_ON`) y habilita aceleración por hardware.
- **Interfaz mínima y utilidades:**
  - Pantalla de carga oscura de alto contraste mientras inicializa GeckoView y las extensiones.
  - Pantalla de error usable con mando a distancia o toque (`Reintentar` / `Menú rápido`) cuando no hay internet, con reconexión automática al recuperar red.
  - **Menú rápido** compacto de 2 columnas (diseñado para caber sin scroll incluso en TVs `720p`) para recargar, verificar uBlock Origin en vivo, cambiar el modo TV/Móvil, alternar perfil Smart TV, limpiar caché, cerrar sesión o salir.

---

## Descargas (Releases) y optimización de tamaño

GeckoView embebe el motor completo de Firefox (`.so` nativos), por lo que las compilaciones **Release** aplican **R8 (`isMinifyEnabled`)**, **Resource Shrinking (`isShrinkResources`)**, **compresión de librerías nativas (`useLegacyPackaging = true`)** y **ABI Splits**, reduciendo el tamaño en más de un **82%** frente a un APK universal sin comprimir (~510 MB).

Elige la compilación adecuada para tu dispositivo desde la sección [Releases](../../releases):

| Archivo (`v1.3.0`) | Arquitectura | Tamaño aprox. | Dispositivos recomendados |
| :--- | :--- | :---: | :--- |
| `wtube-v1.3.0-arm64-v8a-release.apk` | **64-bit ARM** (`arm64-v8a`) | **~92 MB** | **Recomendado.** Android TV / Google TV modernos de 64 bits (Nvidia Shield TV Pro, Google TV Streamer, Xiaomi TV Box S 2ª gen+) y teléfonos/tablets Android modernos. |
| `wtube-v1.3.0-armeabi-v7a-release.apk` | **32-bit ARM** (`armeabi-v7a`) | **~90 MB** | **Recomendado para TV Boxes antiguos / 32-bit** (Chromecast con Google TV HD/4K en sistema 32-bit, Mi Box S 1ª gen, TV Boxes económicos). |
| `wtube-v1.3.0-x86_64-release.apk` | **64-bit x86** (`x86_64`) | **~97 MB** | Emuladores Android, Android-x86 y mini-PCs `x86_64`. |
| `wtube-v1.3.0-universal-release.apk` | **Todas las ABIs** | **~235 MB** | Úsalo solo si no conoces la arquitectura de tu dispositivo. |

> **Instalación rápida por ADB:**
> ```bash
> adb install -r wtube-v1.3.0-arm64-v8a-release.apk
> ```

---

## Compatibilidad con teléfonos, tablets y TV

| Característica | Android TV / Google TV | Teléfono / Tablet |
| :--- | :--- | :--- |
| **Interfaz cargada por defecto** | `youtube.com/tv` (Smart TV) | `m.youtube.com` (Táctil móvil) |
| **Orientación** | Fija en horizontal (`16:9`) | Libre (pasa a horizontal al ampliar vídeo) |
| **Bloqueo de anuncios** | uBlock Origin automático | uBlock Origin automático |
| **Acceso al Menú rápido** | Tecla `Menú`, `Ajustes` o pulsación larga en `Atrás` | Botón discreto `Menú rápido` (esquina inferior derecha) |
| **Botón Atrás** | Envía `Escape` dentro de YouTube TV; doble pulsación en Home para salir | Sale de fullscreen → historial atrás → doble pulsación en Home para salir |

*(Si conectas una tablet a un monitor/TV o usas un mando Bluetooth, puedes elegir `Forzar TV` desde el Menú rápido para usar la interfaz `youtube.com/tv`).*

---

## Controles del mando a distancia (Android TV)

| Botón / Atajo | Acción |
| :--- | :--- |
| **Flechas D-Pad** | Navegación espacial dentro de YouTube TV, Menú rápido y pantalla de error |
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
│   └── AppConfig.kt                   # Modo Dual (TV/Móvil), reglas de URL y perfiles User-Agent
├── engine/
│   ├── GeckoEngineManager.kt          # GeckoRuntime, ajustes globales y limpieza StorageController
│   ├── WebExtensionManager.kt         # Registro/verificación automática de uBlock Origin (ensureBuiltIn)
│   └── YouTubeTvSessionController.kt  # GeckoSession adaptativa (TV/Móvil), permisos, fullscreen y MediaSession
├── input/
│   └── RemoteKeyMapper.kt             # Mapeo de mando TV, gestos Atrás móviles y doble pulsación segura
└── ui/
    ├── MainActivity.kt                # Activity inmersiva/adaptativa, orientación y ciclo de vida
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
No hace falta descargar ni extraer manualmente el `.xpi` si cuentas con acceso a internet:
- La tarea Gradle `prepareUBlockExtension` en [app/build.gradle.kts](app/build.gradle.kts) descarga automáticamente el `.xpi` firmado oficial de [`gorhill/uBlock`](https://github.com/gorhill/uBlock/releases) (`1.77.4`) y lo extrae en los assets generados (conservando `_locales/` mediante `ignoreAssetsPattern`).
- **Compilación offline / versión personalizada:** coloca tu archivo `.xpi` en `extensions/ublock_origin.xpi` y Gradle lo usará automáticamente.

### Comandos
```bash
# Ejecutar pruebas unitarias y generar APKs debug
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
