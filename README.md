<p align="center">
  <img src="docs/wtube-logo.png" alt="W-Tube Logo" width="128" />
</p>

<h1 align="center">W-Tube &amp; W-Tube Lite</h1>

**W-Tube** es un navegador dedicado a **YouTube** sin anuncios para **Android TV / Google TV**, **TV Boxes** y **teléfonos/tablets Android**, construido en **Kotlin** con adaptación automática entre modo Smart TV (`youtube.com/tv`) y modo Móvil (`m.youtube.com`).

El repositorio incluye **dos ediciones instalables por separado** (incluso lado a lado en el mismo dispositivo):

| Característica | **W-Tube Lite (`com.wtube.lite`)** | **W-Tube (`com.wtube.tv`)** |
| :--- | :--- | :--- |
| **Motor web** | **Android System WebView** (usa el WebView del sistema) | **Mozilla GeckoView** (embebido en el APK) |
| **Bloqueador de anuncios** | **`adblock-rust` nativo (JNI en Rust)** + sanitizador `document_start` | **uBlock Origin (`1.77.4`)** completo + extensión `wtube_adblock` |
| **Actualización de filtros** | Automática en segundo plano desde **`uAssetsCDN`** (sin mantenimiento manual) | Automática integrada en uBlock Origin |
| **Tamaño del APK** | **3,11 MB – 7,77 MB** | **~90 MB – 235 MB** |
| **Consumo de RAM típico** | **~75–80 MB PSS** (ideal para TV Boxes antiguos / 1–2 GB RAM) | Mayor consumo (motor Firefox completo) |
| **Recomendado para** | **TV Boxes antiguos o con poca RAM** y teléfonos que busquen ligereza | Dispositivos modernos o quienes necesiten uBlock Origin completo |

---

## Características principales

- **Bloqueo de anuncios automático sin mantenimiento manual:**
  - **En W-Tube Lite (`:lite`):** motor nativo **`adblock-rust`** (`0.13.6`, compilado a `libwtube_adblock.so` sin `single-thread` para filtrado concurrente seguro en `shouldInterceptRequest` y Service Workers) con más de **27.000 reglas base integradas** de uBlock que se actualizan automáticamente en segundo plano desde `https://ublockorigin.github.io/uAssetsCDN/` (**>51.000 reglas**) devolviendo respuestas `200 {}` con CORS completo para evitar reintentos/demoras. Se combina con un script `document_start` nativo (`WebViewCompat.addDocumentStartJavaScript`) que limpia `adPlacements`, `playerAds` y `adSlots` en `/player`, `/get_watch` y `/next`, desactiva AV1 por software para arrancar al instante en **VP9/H.264 por hardware**, aplica CSS cosmético de `adblock-rust` y salta cualquier anuncio residual.
  - **En W-Tube (`:app`):** **uBlock Origin (`1.77.4`)** integrado como WebExtension nativa (`WebExtensionController.ensureBuiltIn`) junto con **W-Tube AdGuard Companion (`wtube-adguard@wtube.tv`)** vía `webRequest.filterResponseData`.
- **Modo Dual Automático (TV / Móvil):**
  - **Modo TV:** abre `https://www.youtube.com/tv` sin barras ni pestañas, con `User-Agent` de Smart TV configurable (`Samsung Tizen`, `Cobalt Android TV` y `PS4 Leanback` en `:app`), bloqueo de redirecciones hacia móvil/escritorio y factor de fuente fijo (`1.0x`) para evitar desbordes en pantallas `720p`/`1080p`.
  - **Modo Móvil:** abre `https://m.youtube.com` con viewport móvil, desplazamiento táctil nativo, respeto a barras/notch (Android 15+ edge-to-edge), rotación adaptativa y fullscreen automático en horizontal al reproducir vídeos.
  - Alterna manualmente entre **`Automático`**, **`Forzar TV`** y **`Forzar Móvil`** desde el **Menú rápido**.
- **Experiencia nativa Android TV (Leanback):**
  - Ícono propio (`W` + botón Play) y banner Leanback (`320×180`) para el launcher de Android TV.
  - Mapeo dedicado del mando a distancia (`D-Pad Center -> Enter`, botones multimedia, y `Atrás -> Escape` interno).
  - Protección contra cierres accidentales: `Atrás` navega siempre dentro de YouTube (o sale de fullscreen / historial atrás en móvil) y solo sale tras **doble pulsación** en la pantalla principal.
- **Sesión persistente y reproducción continua:** conserva cookies y almacenamiento local tras iniciar sesión o vincular cuenta (`yt.be/activate`), mantiene la pantalla encendida (`FLAG_KEEP_SCREEN_ON`) y habilita aceleración por hardware.
- **Menú rápido compacto (2 columnas):** diseñado para caber sin scroll incluso en TVs `720p`; muestra en vivo el estado de **`adblock-rust` + versión de WebView** (en Lite) o de **uBlock Origin** (en `:app`), permite forzar actualización de filtros, recargar, cambiar modo TV/Móvil, alternar perfil Smart TV, limpiar caché, cerrar sesión o salir.

---

## Descargas (Releases)

Elige la edición y compilación adecuada para tu dispositivo en la sección [Releases](../../releases):

### W-Tube Lite (`WebView + adblock-rust`) — Recomendado para TV Boxes antiguos / poca RAM

| Archivo (`v1.0.1-lite`) | Arquitectura | Tamaño | Dispositivos recomendados |
| :--- | :--- | :---: | :--- |
| `wtube-lite-v1.0.1-armeabi-v7a-release.apk` | **32-bit ARM** (`armeabi-v7a`) | **3,11 MB** | **Ideal para TV Boxes antiguos / 32-bit** (Chromecast con Google TV HD/4K en sistema 32-bit, Mi Box S 1ª gen, TV Boxes económicos). |
| `wtube-lite-v1.0.1-arm64-v8a-release.apk` | **64-bit ARM** (`arm64-v8a`) | **3,66 MB** | **Recomendado.** Android TV / Google TV modernos de 64 bits y teléfonos/tablets Android modernos. |
| `wtube-lite-v1.0.1-x86_64-release.apk` | **64-bit x86** (`x86_64`) | **3,98 MB** | Emuladores Android, Android-x86 y mini-PCs `x86_64`. |
| `wtube-lite-v1.0.1-universal-release.apk` | **Todas las ABIs** | **7,77 MB** | Úsalo si no conoces la arquitectura de tu dispositivo. |

### W-Tube (`GeckoView + uBlock Origin`) — Edición completa

| Archivo (`v1.3.0`) | Arquitectura | Tamaño aprox. | Dispositivos recomendados |
| :--- | :--- | :---: | :--- |
| `wtube-v1.3.0-arm64-v8a-release.apk` | **64-bit ARM** (`arm64-v8a`) | **~92 MB** | Android TV / Google TV y móviles de 64 bits con uBlock Origin completo. |
| `wtube-v1.3.0-armeabi-v7a-release.apk` | **32-bit ARM** (`armeabi-v7a`) | **~90 MB** | Dispositivos ARM de 32 bits. |
| `wtube-v1.3.0-x86_64-release.apk` | **64-bit x86** (`x86_64`) | **~97 MB** | Emuladores Android, Android-x86 y mini-PCs `x86_64`. |
| `wtube-v1.3.0-universal-release.apk` | **Todas las ABIs** | **~235 MB** | Úsalo solo si no conoces la arquitectura de tu dispositivo. |

> **Instalación rápida por ADB:**
> ```bash
> adb install -r wtube-lite-v1.0.1-armeabi-v7a-release.apk
> ```

---

## Compatibilidad con teléfonos, tablets y TV

| Característica | Android TV / Google TV | Teléfono / Tablet |
| :--- | :--- | :--- |
| **Interfaz cargada por defecto** | `youtube.com/tv` (Smart TV) | `m.youtube.com` (Táctil móvil) |
| **Orientación** | Fija en horizontal (`16:9`) | Libre (pasa a horizontal al ampliar vídeo) |
| **Bloqueo de anuncios** | Automático (`adblock-rust` en Lite / `uBlock Origin` en `:app`) | Automático |
| **Acceso al Menú rápido** | Tecla `Menú`, `Ajustes` o pulsación larga en `Atrás` | Botón discreto `Menú rápido` (borde derecho) |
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
| **Play / Pause / Stop / Siguiente / Anterior / Avance / Retroceso** | Control directo de reproducción |

---

## Arquitectura del proyecto

```text
├── native/wtube_adblock_rs/               # Crate Rust JNI sobre adblock-rust (0.13.6, thread-safe)
│   ├── Cargo.toml
│   └── src/lib.rs                         # Puente JNI + test de concurrencia multi-hilo
├── lite/src/main/java/com/wtube/lite/     # W-Tube Lite (WebView + adblock-rust)
│   ├── WTubeLiteApplication.kt            # Repositorio de filtros compartido
│   ├── adblock/
│   │   ├── AdblockRustEngine.kt           # Wrapper JNI thread-safe (ReentrantReadWriteLock)
│   │   ├── FilterListRepository.kt        # Reglas base + actualización automática desde uAssetsCDN
│   │   └── YouTubeAdGuardScript.kt        # Script document_start (JSON + cosmético + auto-skip)
│   ├── config/LiteConfig.kt               # Modo Dual (TV/Móvil), reglas URL y User-Agent TV
│   ├── input/RemoteKeyMapper.kt           # Mapeo mando TV, Atrás en fullscreen/móvil y doble pulsación
│   ├── web/LiteWebViewController.kt       # WebViewClient + shouldInterceptRequest + fullscreen HTML5
│   └── ui/                                # LiteMainActivity, LiteQuickMenuController, NetworkMonitor
└── app/src/main/java/com/wtube/tv/        # W-Tube Clásico (GeckoView + uBlock Origin)
    ├── WTubeApplication.kt
    ├── config/AppConfig.kt
    ├── engine/                            # GeckoEngineManager, WebExtensionManager, YouTubeTvSessionController
    ├── input/RemoteKeyMapper.kt
    └── ui/                                # MainActivity, QuickMenuController, NetworkMonitor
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

# Ejecutar pruebas unitarias de ambos módulos (:app y :lite)
./gradlew testDebugUnitTest

# Generar APKs release de W-Tube Lite (~2.9 - 7.5 MB)
./gradlew :lite:assembleRelease

# Generar APKs release de W-Tube GeckoView
./gradlew :app:assembleRelease
```

Para firmar los APKs `release` con tu propia llave, crea un archivo `keystore.properties` en la raíz (ignorado por Git):
```properties
storeFile=mi-keystore.jks
storePassword=tu_password
keyAlias=tu_alias
keyPassword=tu_key_password
```
