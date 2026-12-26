<p align="center">
  <img src="docs/wtube-logo.png" alt="W-Tube Logo" width="128" />
</p>

<h1 align="center">W-Tube</h1>

**W-Tube** (`com.wtube.lite`) es un cliente ligero dedicado a **YouTube** sin anuncios y con interfaz personalizada para **Android TV / Google TV**, **TV Boxes** y **teléfonos/tablets Android**, construido en **Kotlin** sobre **Android System WebView** + **`adblock-rust` nativo**.

---

## Características principales

- **Bloqueo de anuncios nativo con `adblock-rust` (sin mantenimiento manual):**
  - Motor nativo **`adblock-rust`** (`0.13.6`, compilado a `libwtube_adblock.so` sin `single-thread` para filtrado concurrente seguro en `shouldInterceptRequest` y Service Workers).
  - Más de **27.000 reglas base integradas** que se actualizan automáticamente en segundo plano desde `https://ublockorigin.github.io/uAssetsCDN/` (**>51.000 reglas**), devolviendo respuestas `200 {}` con CORS completo para evitar reintentos/demoras.
  - Script `document_start` nativo (`WebViewCompat.addDocumentStartJavaScript`) que limpia `adPlacements`, `playerAds` y `adSlots` en `/player`, `/get_watch` y `/next`, desactiva AV1 por software para arrancar al instante en **VP9/H.264 por hardware**, aplica CSS cosmético y salta cualquier anuncio residual.
  - Pre-calentado silenciosamente al iniciar la app, con una transición única y limpia directo hacia YouTube.
- **Identidad visual propia y personalización en vivo:**
  - **Temas visuales:** **Negro OLED** (`#000000` + acento `#FF2E4C`), **Azul Noche** (`#060B16` + acento `#38BDF8`) y **Oscuro Suave** (`#0C0C10` + acento `#E62117`), aplicables al instante sin recargar.
  - **Estética refinada sobre YouTube:** esquinas redondeadas modernas en miniaturas, anillo de foco TV con brillo del acento, barra de progreso estilizada, controles translúcidos y micro-insignia `W`.
  - **Interfaz limpia:** oculta banners promocionales de YouTube Premium, encuestas, tarjetas comerciales y botones rotos/innecesarios.
  - **Solo vídeo (Móvil):** en la página de un vídeo deja el reproductor y los siguientes; oculta título, canal, botones y comentarios. Activado por defecto y configurable desde el Panel W-Tube.
  - **Ocultar Shorts:** interruptor en vivo desde el panel para limpiar la portada, pestañas y resultados de Shorts.
  - **Velocidad de reproducción:** selector rápido (`0.75x`, `1.0x`, `1.25x`, `1.5x`, `2.0x`) aplicado directamente al reproductor.
  - **Minirreproductor flotante (Móvil):** desliza hacia abajo sobre el vídeo o pulsa Atrás para encogerlo en una ventana `16:9` arrastrable mientras navegas por el inicio.
  - **Reproducción en segundo plano y notificaciones:** sigue escuchando con la pantalla apagada o al cambiar de app, con reproductor multimedia (`MediaSession`), carátula y controles en notificaciones y pantalla de bloqueo (activado por defecto en móvil y configurable desde el Panel W-Tube).
- **Actualizaciones integradas:**
  - Una vez al día consulta la última versión en GitHub Releases y la ofrece con sus novedades; también hay un botón en el **Panel W-Tube**.
  - Descarga el APK de tu arquitectura y solo abre el instalador si coinciden el **SHA-256**, el paquete y la **firma** de la app instalada.
  - La primera vez Android pide permitir «instalar apps desconocidas» a W-Tube.
- **Ligero en tamaño y memoria:**
  - **APK:** ~3–8 MB según ABI.
  - **Consumo de RAM típico:** ~75–80 MB PSS (ideal para TV Boxes antiguos o de 1–2 GB RAM).
- **Modo Dual Automático (TV / Móvil):**
  - **Modo TV:** abre `https://www.youtube.com/tv` sin barras ni pestañas, con `User-Agent` de Smart TV configurable (`Samsung Tizen` o `Cobalt Android TV`), bloqueo de redirecciones hacia móvil/escritorio y factor de fuente fijo (`1.0x`).
  - **Modo Móvil:** abre `https://m.youtube.com` con viewport móvil, desplazamiento táctil nativo, respeto a barras/notch (edge-to-edge), rotación adaptativa y fullscreen automático en horizontal al reproducir vídeos.
  - Alterna manualmente entre **`Automático`**, **`Forzar TV`** y **`Forzar Móvil`** desde el **Panel W-Tube**.
- **Experiencia nativa Android TV (Leanback):**
  - Ícono propio y banner Leanback (`320×180`) para el launcher de Android TV.
  - Mapeo dedicado del mando a distancia (`D-Pad Center -> Enter`, botones multimedia y `Atrás -> Escape` interno).
  - Protección contra cierres accidentales: `Atrás` navega siempre dentro de YouTube y solo sale tras **doble pulsación** en la pantalla principal.
- **Panel W-Tube compacto (2 columnas en TV/horizontal):** diseñado para caber sin scroll incluso en TVs `720p`; agrupa controles de diseño, reproducción, modo TV/Móvil, caché, actualización de filtros y sesión.

---

## Descargas (Releases)

Elige la compilación adecuada para tu dispositivo en la sección [Releases](../../releases):

| Archivo (`vX.Y.Z`) | Arquitectura | Tamaño | Dispositivos recomendados |
| :--- | :--- | :---: | :--- |
| `wtube-vX.Y.Z-armeabi-v7a-release.apk` | **32-bit ARM** (`armeabi-v7a`) | **3,13 MB** | **Ideal para TV Boxes antiguos / 32-bit** (Chromecast con Google TV HD/4K en sistema 32-bit, Mi Box S 1ª gen, TV Boxes económicos). |
| `wtube-vX.Y.Z-arm64-v8a-release.apk` | **64-bit ARM** (`arm64-v8a`) | **3,67 MB** | **Recomendado.** Android TV / Google TV modernos de 64 bits y teléfonos/tablets Android modernos. |
| `wtube-vX.Y.Z-x86_64-release.apk` | **64-bit x86** (`x86_64`) | **3,99 MB** | Emuladores Android, Android-x86 y mini-PCs `x86_64`. |
| `wtube-vX.Y.Z-universal-release.apk` | **Todas las ABIs** | **7,79 MB** | Úsalo si no conoces la arquitectura de tu dispositivo. |

> **Instalación rápida por ADB:**
> ```bash
> adb install -r wtube-vX.Y.Z-arm64-v8a-release.apk
> ```

---

## Compatibilidad con teléfonos, tablets y TV

| Característica | Android TV / Google TV | Teléfono / Tablet |
| :--- | :--- | :--- |
| **Interfaz cargada por defecto** | `youtube.com/tv` (Smart TV) | `m.youtube.com` (Táctil móvil) |
| **Orientación** | Fija en horizontal (`16:9`) | Libre (pasa a horizontal al ampliar vídeo) |
| **Bloqueo de anuncios** | Automático (`adblock-rust` nativo) | Automático (`adblock-rust` nativo) |
| **Acceso al Panel W-Tube** | Tecla `Menú`, `Ajustes` o pulsación larga en `Atrás` | Botón flotante discreto (esquina inferior derecha) |
| **Botón Atrás** | Envía `Escape` dentro de YouTube TV; doble pulsación en Home para salir | Sale de fullscreen → historial atrás → doble pulsación en Home para salir |

*(Si conectas una tablet a un monitor/TV o usas un mando Bluetooth, puedes elegir `Forzar TV` desde el Panel W-Tube para usar la interfaz `youtube.com/tv`).*

---

## Controles del mando a distancia (Android TV)

| Botón / Atajo | Acción |
| :--- | :--- |
| **Flechas D-Pad** | Navegación espacial dentro de YouTube TV, Panel W-Tube y pantalla de error |
| **OK / Enter (`DPAD_CENTER`)** | Seleccionar elemento (`Enter` en YouTube TV) |
| **Atrás (pulsación corta)** | Retrocede dentro de YouTube TV (cerrar reproductor, menús o volver en flujo de login). En la pantalla principal solicita **doble pulsación** para salir |
| **Atrás (pulsación larga) / Menú / Ajustes** | Abre o cierra el **Panel W-Tube** |
| **Play / Pause / Stop / Siguiente / Anterior / Avance / Retroceso** | Control directo de reproducción |

---

## Arquitectura del proyecto

```text
├── native/wtube_adblock_rs/               # Crate Rust JNI sobre adblock-rust (0.13.6, thread-safe)
│   ├── Cargo.toml
│   └── src/lib.rs                         # Puente JNI + test de concurrencia multi-hilo
└── lite/src/main/java/com/wtube/lite/     # W-Tube (WebView + adblock-rust)
    ├── WTubeLiteApplication.kt            # Pre-calentamiento silencioso de filtros
    ├── adblock/
    │   ├── AdblockRustEngine.kt           # Wrapper JNI thread-safe (ReentrantReadWriteLock)
    │   ├── FilterListRepository.kt        # Reglas base + actualización automática desde uAssetsCDN
    │   └── YouTubeAdGuardScript.kt        # Script document_start (JSON + CSS/UI + Shorts + velocidad)
    ├── config/LiteConfig.kt               # Modo Dual, temas visuales, preferencias y reglas URL
    ├── input/RemoteKeyMapper.kt           # Mapeo mando TV, Atrás en fullscreen/móvil y doble pulsación
    ├── web/LiteWebViewController.kt       # WebViewClient + shouldInterceptRequest + puente JS
    └── ui/                                # LiteMainActivity, LiteQuickMenuController, NetworkMonitor
```

---

## Compilar desde el código fuente

### Requisitos
- **Android SDK** (`android-36`, `minSdk = 26`, `targetSdk = 36`) y **NDK** (`27.1.12297006`)
- **JDK 17+** (probado con JDK 25 y Gradle `9.4.1` / AGP `9.2.1`)
- **Rust + `cargo-ndk`** (solo si modificas `native/wtube_adblock_rs/`):
  ```bash
  rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
  cargo install cargo-ndk
  ```

### Comandos
```bash
# Compilar librería nativa Rust para Android (opcional si no editas native/)
cd native/wtube_adblock_rs
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 26 -o ../../lite/src/main/jniLibs build --release
cd ../..

# Ejecutar pruebas unitarias y del script de filtrado (Node 22+)
./gradlew testDebugUnitTest
node --test lite/src/test/js/adguard.test.mjs

# Generar APKs release (~3 - 8 MB)
./gradlew :lite:assembleRelease
```

Para firmar los APKs `release` con tu propia llave, crea un archivo `keystore.properties` en la raíz (ignorado por Git):
```properties
storeFile=mi-keystore.jks
storePassword=tu_password
keyAlias=tu_alias
keyPassword=tu_key_password
```

### Publicar una versión

1. Sube `versionCode` y `versionName` en `lite/build.gradle.kts`.
2. Escribe las novedades en `docs/releases/vX.Y.Z.md` (es lo que muestra la app).
3. Con todo en `main` y subido: `.\scripts\publish-release.ps1` (con `-DryRun` hace todo menos publicar).

El actualizador busca los nombres `wtube-vX.Y.Z-<abi>-release.apk` que genera el script.

> **Guarda una copia de `wtube-release.jks` y `keystore.properties` fuera del equipo.** Android solo actualiza una app si el APK nuevo lleva la misma firma; si se pierde la clave, habría que desinstalar para instalar versiones nuevas.
