# IptvDoom

Reproductor IPTV para **Android, Android TV y Google TV** (Android 8.0 / API 26 o superior).
Kotlin · Jetpack Compose · MVVM · Hilt · Room · Media3/ExoPlayer.

> IptvDoom es **solo un reproductor**: no incluye canales, listas ni contenido. Lee el [aviso legal](#aviso-legal).

---

## Funciones

| Área | Qué incluye |
|---|---|
| Listas | M3U/M3U8 por URL, archivo local (selector del sistema o "Abrir con…") y Xtream Codes (directos, películas y series). Varias listas; una activa. Actualización manual y automática (WorkManager). |
| Organización | Grupos automáticos (`group-title`, `#EXTGRP`, categorías Xtream), búsqueda con retardo, filtros Todos / Favoritos / Recientes, país (`tvg-country`) e idioma (`tvg-language`). Búsqueda global. |
| EPG | XMLTV (también `.gz`), detecta `url-tvg` de la cabecera y la EPG de Xtream. Ahora / a continuación en la lista, guía por canal, recordatorios con notificación, desfase horario. |
| Reproductor | Media3 ExoPlayer: HLS, DASH, RTSP, MPEG-TS, MP4/MKV. Pistas de audio y subtítulos, calidad (auto o fija, límites máx./mín.), formato de imagen, velocidad, PiP, segundo plano con controles en notificación y pantalla de bloqueo. |
| Timeshift / catch-up | Pausa y retroceso en directos HLS con ventana DVR ("Ir al directo"); catch-up Xtream (`/timeshift/…`) y `catchup-source` de M3U desde la guía. |
| Grabación | Directos MPEG-TS (copia de flujo) y HLS sin cifrar (descarga de segmentos). Se guardan en `Android/data/com.iptvdoom.app/files/Movies/IptvDoom`. |
| VOD | Reanudación automática con botón "Empezar desde el inicio". |
| Control parental | PIN (hash SHA-256 con sal), bloqueo de categorías con pulsación larga, ocultarlas, proteger ajustes. |
| TV | Lanzador Leanback + banner, foco visible con D-pad, ↑/↓ y CH+/CH− cambian de canal, ←/→ buscan, OK muestra controles, teclas multimedia. |
| Errores | Mensajes claros (canal caído, HTTP 401/403/404, URL inválida, formato no compatible, sin red), reintentos con espera exponencial, reconexión automática al volver la red, cambio automático a HLS si el flujo no tiene extensión. |
| Ajustes | Buffer (preajustes), caché de VOD, decodificador hardware/software, calidad, reintentos, User-Agent, idiomas preferidos, temas (Doom, Tóxico, Océano, AMOLED) y animaciones. |

## Intro de arranque

`ui/intro/CinematicIntro.kt` es un componente independiente (≈2,8 s): bandas de cine, destello anamórfico, resplandor, letras del logo que se asientan escalonadas, barrido de brillo, lema y salida con zoom y fundido sobre brasas animadas. Se dibuja **encima** de la app, que ya se carga por debajo, así que no retrasa el inicio. Se salta con un toque, cualquier tecla del mando o Atrás, sale una vez por arranque y se desactiva en **Ajustes › Apariencia › Intro de cine al abrir**. En Android 12+ el splash del sistema es negro para enlazar sin corte.

## Servicios integrados

Cada servicio es un módulo independiente en `data/integrations/<servicio>/` que implementa una interfaz de dominio (`domain/integrations`). Se registran con Hilt en `di/IntegrationsModule.kt`: para quitar uno basta con borrar su línea y su paquete. Todas las claves se guardan **cifradas con el Android Keystore** (AES-256-GCM) y se configuran en la pantalla **Servicios**.

| Servicio | Interfaz | Para qué | Clave | Errores propios que se traducen |
|---|---|---|---|---|
| Real-Debrid | `DebridService` | Ver y reproducir tus torrents en la nube; añadir magnets | Token de real-debrid.com/apitoken | `error_code` de RD: token inválido, premium requerido, límites de tráfico/descargas, archivo no disponible o infractor, mantenimiento |
| TorBox | `DebridService` | Igual que RD, con enlaces directos `requestdl` | API key de torbox.app › Settings | Campo `error`: `BAD_TOKEN`, `PLAN_RESTRICTED_FEATURE`, `ACTIVE_LIMIT`, `DOWNLOAD_NOT_CACHED`, `*_ERROR` del servidor… |
| TMDb | `MetadataProvider` (prioridad 1) | Fichas en español: póster, fondo, sinopsis, géneros, nota e ids IMDb/TMDb | API key v3 o token v4 (gratis) | `status_code` 7/10 (clave), 34 (no existe), 25 (límite) |
| OMDb | `MetadataProvider` (respaldo) | Ficha y nota IMDb si TMDb no encuentra | API key gratis (1000/día) | `Response:False` + `Error` (clave inválida, límite diario) |
| Trakt | `TrackingService` | Seguimiento: registra lo que ves (scrobble inicio/pausa/fin) y tu historial | Client ID + Secret de tu app en trakt.tv/oauth/applications; inicio de sesión por código en trakt.tv/activate | 401 (renueva el token solo), 403, 420 (límite sin VIP), 423, 426 (VIP), 429 (Retry-After) |

- Las películas abren una **ficha** con datos de TMDb/OMDb (con caché de 30 días en Room) y botón Reproducir/Reanudar.
- Las series Xtream usan la ficha de la serie y envían a Trakt temporada y episodio.
- **Nube** lista tus descargas de Real-Debrid/TorBox y reproduce los archivos de vídeo directamente.
- Ningún servicio es obligatorio: sin claves, la app funciona igual que antes.

### Addons compatibles con Stremio (`ContentSource`)

`domain/integrations/ContentSource.kt` define la interfaz común de **proveedor de catálogo y streams**. La implementa `StremioAddonSource` (cliente propio del protocolo público de addons de Stremio, sin código de Stremio):

- **Instalar**: pantalla **Addons**, pega `…/manifest.json`, la URL base o `stremio://…`. Se valida el manifiesto (`id`, `resources`, `types`, `catalogs`, `idPrefixes`, `behaviorHints`). Si el addon exige configuración (`configurationRequired`), se avisa de que hay que configurarlo antes en su página `/configure`.
- **Catálogos**: `/catalog/{type}/{id}.json` y, con parámetros, `/catalog/{type}/{id}/search=…&genre=…&skip=….json`. La pantalla **Explorar** muestra una fila por catálogo y busca en todos los que admiten `search`.
- **Fichas**: `/meta/{type}/{id}.json`, con temporadas y episodios (`videos`).
- **Streams**: `/stream/{type}/{id}.json` de todos los addons cuyo `types`/`idPrefixes` encaje (episodios: `tt…:temporada:episodio`), consultados en paralelo con 20 s de límite por addon; un addon caído no bloquea a los demás.
- **Resolución** (`StreamResolver`): `url` → reproducción directa (respeta `proxyHeaders` de User-Agent/Referer); `infoHash` → se envía a Real-Debrid o TorBox y se espera hasta 90 s a que esté listo (la app no hace P2P); `ytId`/`externalUrl` → se abre fuera.
- Errores por addon con su nombre (HTTP 404/429/5xx, JSON inválido, tiempo agotado). Orden y activación de cada addon configurables.
- Con ids IMDb (`tt…`), lo visto desde addons también se registra en Trakt.

### Catálogos de TMDb
Con la clave de TMDb configurada, **Explorar** muestra arriba las filas de TMDb: tendencias, populares, en cines, mejor valoradas y próximos estrenos (películas), y tendencias, populares, en emisión y mejor valoradas (series), además de búsqueda. `TmdbContentSource` implementa la misma interfaz `ContentSource` que los addons. Al abrir un título se traduce al id IMDb y se piden los streams a los addons instalados; TMDb no da streams por sí mismo.

**Todo el catálogo de TMDb:** las filas *Todas las películas* y *Todas las series* usan `/discover` con filtros de **género, año y orden** (populares, mejor valoradas, más recientes, taquilla, A-Z) y carga infinita en **Ver todo**. Hay además una fila por cada género. Límite de la API de TMDb: cada consulta llega como máximo a la página 500 (10 000 títulos); para llegar al resto se combinan filtros (por ejemplo, año por año).

### Preferencias de streams (Latino primero, 4K ≤ 20 GB)
`StreamRanker` lee lo que cada addon muestra en el texto del stream (idioma, resolución y tamaño) y, según **Ajustes › Streams de addons**, pone primero el idioma prioritario (Español latino por defecto) y oculta —o manda al final— los 4K que superen el tamaño máximo (20 GB por defecto). Funciona con cualquier addon, esté configurado o no.

**Torrentio:** *Addons › Configurar Torrentio* genera su URL con `language=latino,spanish`, `sizefilter`, sin CAM/Screener y tu clave de Real-Debrid o TorBox. **Comet:** *Addons › Configurar Comet* genera su configuración (JSON en base64 en la ruta, instancia comet.elfhosted.com) con idiomas preferidos `la` (latino) y `es`, `maxSize` en bytes y tu debrid. La base64 se genera sin `/` ni `+` reescribiendo el JSON de forma equivalente. Tras instalarlo se prueba con una película conocida para detectar avisos de "configuración/cuenta inválida".

### Pasar listas con QR (móvil → TV)
*Ajustes › Pasar listas con QR* abre en la TV un pequeño servidor web local (NanoHTTPD, solo mientras el QR está en pantalla y con un código aleatorio) y muestra un QR. Desde el móvil, en la misma Wi-Fi, se abre un formulario para enviar listas M3U (varias), una cuenta Xtream, URLs de addons y claves de TMDb, OMDb, Real-Debrid y TorBox. Todo se aplica al instante en la TV.

### Nuvio
**Nuvio no ofrece una API pública documentada:** es una app cliente que usa addons de Stremio y su propio sistema de *plugins*. Por eso IptvDoom integra Nuvio de dos formas:

1. **Addons:** cualquier URL de addon que uses en Nuvio funciona en la pantalla Addons.
2. **Área de plugins (Plugins Nuvio):** se añade la URL del repositorio (`manifest.json` con la lista de plugins y su `filename`). La app descarga el JavaScript de cada plugin y lo ejecuta en un **WebView sin ventana y aislado**: sin acceso a archivos y con la red bloqueada, salvo el `fetch()` que la app atiende con OkHttp a través de un puente. Se llama a `getStreams(tmdbId, mediaType, season, episode)` y sus resultados (`name`, `title`, `url`, `quality`, `size`, `headers`) se unen a los de los addons, con el mismo filtro de idioma y tamaño. Incluye `require('crypto-js')` (MIT, en `assets/nuvio`) y un `cheerio` mínimo basado en DOMParser. Los plugins reciben ids de TMDb, así que necesitan la clave de TMDb. Los que usen módulos no incluidos fallan con un mensaje claro.

### Cebrid
**No existe un servicio público llamado "Cebrid"** con API documentada; parece una errata de "Debrid" (que ya cubren Real-Debrid y TorBox). Si buscabas otro servicio debrid, las alternativas con API pública documentada son **AllDebrid**, **Premiumize** y **Debrid-Link**; cualquiera se añade como una implementación más de `DebridService` (y la resolución de torrents de los addons lo usaría automáticamente).

### Sobre "Track"
No existe un servicio público llamado "Track" para seguimiento de contenido: el estándar es **Trakt** (trakt.tv), con API pública documentada, y es lo que se integró. Si querías otra cosa: el **historial y la reanudación local** ya funcionan sin cuenta; como alternativa a Trakt, **Simkl** también tiene API pública y se añadiría como otra implementación de `TrackingService`.

### Limitaciones
- Real-Debrid desactivó su consulta de disponibilidad instantánea (caché), así que no se puede saber antes de añadir si un magnet estará listo al momento.
- Trakt exige que cada usuario cree su propia app gratuita (Client ID/Secret); no se incluye ninguna en el código.
- Las claves de TMDb y OMDb son personales: no se incluye ninguna en el APK.

## Botón de actualización

- **Barra lateral › Actualizar**, **Más › Buscar actualización** o **Ajustes › Actualizaciones**. Al abrir la app también se comprueba en silencio y solo avisa si hay versión nueva.
- Consulta la última *release* de `baskettv23/iptvdoom` en GitHub, descarga `IptvDoom.apk` con progreso y abre el instalador de Android. La primera vez pide permitir "instalar apps desconocidas" para IptvDoom.
- Cada push a `main` crea la release `v1.0.N` (N = número de compilación = `versionCode`), que es lo que detecta el botón.

## Estructura

```
IptvDoom/
├── .github/workflows/build.yml      ← compila APK debug y release en cada push
├── gradle/libs.versions.toml        ← todas las versiones en un sitio
├── build.gradle.kts · settings.gradle.kts · gradle.properties
└── app/
    ├── build.gradle.kts             ← firma, R8, dependencias
    └── src/main/java/com/iptvdoom/app/
        ├── IptvDoomApp.kt           ← Hilt, WorkManager, canales de notificación, Coil
        ├── di/                      ← Room y OkHttp
        ├── domain/
        │   ├── model/               ← Channel, Playlist, Program, PlaybackRequest…
        │   └── usecase/             ← peticiones de reproducción y catch-up
        ├── data/
        │   ├── db/                  ← Room: entidades y DAOs
        │   ├── parser/              ← M3U y XMLTV por streaming
        │   ├── remote/              ← HTTP y API Xtream
        │   ├── repository/          ← listas, canales, EPG, PIN
        │   └── settings/            ← DataStore
        ├── player/                  ← PlayerManager, PlayerActivity (PiP), sesión, pistas
        ├── recording/               ← servicio de grabación
        ├── reminders/               ← alarmas de la EPG
        ├── work/                    ← actualización periódica
        └── ui/                      ← Compose: tema, navegación, pantallas
```

## Decisiones técnicas (y por qué)

- **Un módulo Gradle con capas por paquetes** (data / domain / ui / player) en lugar de varios módulos: misma separación MVVM, pero compila más rápido y es más difícil de romper al tocar Gradle. Si el proyecto crece, cada paquete se puede pasar a su propio módulo sin cambiar el código.
- **Un solo ExoPlayer (`PlayerManager`, singleton)** compartido por la pantalla, el PiP y el `MediaSessionService`: así el segundo plano y la notificación no crean un segundo reproductor.
- **`PlayerActivity` separada**: el PiP muestra solo el vídeo y la navegación principal no se reinicia.
- **Parsers por streaming** (lectura línea a línea para M3U, `JsonReader` para Xtream, `XmlPullParser` para XMLTV): soportan listas de cientos de miles de entradas en TV con poca memoria.
- **Room como fuente de verdad**: la interfaz observa `Flow`s; al actualizar una lista, los canales se sustituyen en una transacción y, si la descarga falla, se conserva la versión anterior.
- **Claves de canal estables** (id Xtream o hash de la URL): favoritos e historial sobreviven a las actualizaciones.
- **OkHttp en todo** (listas, EPG, logos y reproducción): un único pool de conexiones y el mismo User-Agent.
- **Alarmas inexactas** para recordatorios: evitan pedir el permiso especial de alarmas exactas (avisan unos 2 min antes).

## Compilar

### Opción A — GitHub Actions (sin instalar nada)

1. Sube el proyecto a tu repositorio `IptvDoom`.
2. Cada push a `main` ejecuta **Compilar APK**. Al terminar, en la pestaña *Actions* → la ejecución → *Artifacts* → descarga `IptvDoom-apk`.
3. Dentro vienen dos APK:
   - `app-debug.apk` (paquete `com.iptvdoom.app.debug`, se puede instalar junto al release).
   - `IptvDoom.apk` (release) firmado con la clave estable del repo (`keystore/`), así las nuevas versiones se instalan encima. También se publica como *release* para el botón de actualización.

### Opción B — Android Studio

1. Android Studio Ladybug (2024.2) o más reciente, con JDK 17.
2. *File › Open* → carpeta `IptvDoom`. Espera a que sincronice Gradle.
3. *Run ▶* en un móvil, emulador o Android TV (con depuración USB o ADB por red).

### Opción C — Línea de comandos

```bash
# Requisitos: JDK 17 y Android SDK (ANDROID_HOME o local.properties con sdk.dir)
./gradlew assembleDebug           # → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease         # → app/build/outputs/apk/release/app-release.apk
```

## Firmar el release

Por defecto, Actions firma con `keystore/iptvdoom-release.jks` (incluida en el repo para que todas las compilaciones tengan la misma firma y el actualizador funcione). Como la clave es visible en el repo, cualquiera con acceso podría firmar una APK "compatible". Si el repo es público o vas a distribuir la app, crea tu propia clave y configúrala como secretos (abajo). Al cambiar de clave hay que desinstalar una vez.

1. Crea tu clave **una sola vez** y guárdala bien (si la pierdes no podrás publicar actualizaciones):
   ```bash
   keytool -genkeypair -v -keystore iptvdoom.jks -alias iptvdoom \
     -keyalg RSA -keysize 2048 -validity 10000
   ```
2. **Local**: copia `iptvdoom.jks` a la raíz del proyecto y crea `keystore.properties` (está en `.gitignore`, no se sube):
   ```properties
   storeFile=iptvdoom.jks
   storePassword=TU_CONTRASEÑA
   keyAlias=iptvdoom
   keyPassword=TU_CONTRASEÑA
   ```
   Luego `./gradlew assembleRelease`.
3. **GitHub Actions**: en el repo → *Settings › Secrets and variables › Actions* añade:
   - `KEYSTORE_BASE64` → salida de `base64 -w0 iptvdoom.jks`
   - `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`

   A partir de ahí, todos los release salen firmados con tu clave y se actualizan encima.

Comprobar la firma: `apksigner verify --print-certs app-release.apk`.

## Instalar y probar

- **Móvil**: abre el APK (permite "instalar apps desconocidas" para tu navegador/gestor de archivos).
- **Google TV / Android TV**: `adb connect IP_DE_LA_TV` y `adb install -r app-release.apk`, o usa una app tipo "Downloader"/"Send Files to TV". Activa *Opciones de desarrollador › Depuración por red* si usas ADB.
- **Lista de prueba** (flujo público de ejemplo de Apple para HLS):
  ```
  #EXTM3U
  #EXTINF:-1 tvg-id="test" group-title="Pruebas",Apple BipBop HLS
  https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
  ```
  Guárdala como `prueba.m3u` y ábrela desde *Listas › Añadir › Archivo*. Sirve para probar pistas de audio, subtítulos y calidades.
- Lista de comprobación: añadir lista → grupos → búsqueda → reproducir → ↑/↓ para cambiar de canal → audio/subtítulos/calidad → Inicio (PiP) → volver → cortar la Wi-Fi (debe aparecer "Sin conexión" y reanudar sola) → favorito → bloquear categoría con PIN.

## Limitaciones técnicas

- No reproduce contenido con DRM (Widevine, etc.) de listas IPTV; tampoco graba HLS cifrado (AES/DRM).
- El timeshift en directo depende de la fuente: requiere HLS con ventana DVR. Con MPEG-TS puro solo hay pausa dentro del buffer.
- El catch-up necesita que el proveedor lo ofrezca (`tv_archive` en Xtream o `catchup-source` en M3U).
- Cambiar el tamaño de la caché se aplica al reiniciar la app. Buffer y decodificador se aplican al siguiente canal.
- La guía muestra como máximo 1500 canales a la vez para mantener la fluidez en TV.
- Los recordatorios usan alarmas inexactas; en modo de ahorro extremo pueden llegar con algo de retraso.

## Aviso legal

- IptvDoom es un **reproductor multimedia**. No incluye, aloja, vende ni distribuye canales, listas, películas, series ni ningún otro contenido, ni ofrece listas preinstaladas.
- **Eres el único responsable** de las listas, cuentas y fuentes que añades. Usa únicamente contenido al que tengas derecho legal de acceso: por ejemplo, el servicio IPTV de tu operador contratado, emisiones libres y públicas, o tu propio contenido.
- Acceder a contenido protegido sin autorización puede infringir derechos de autor y la ley de tu país.
- Los autores no se responsabilizan del uso que se haga de la aplicación. Si distribuyes la app (por ejemplo, en Google Play), revisa las políticas de la tienda sobre apps IPTV y no enlaces ni promociones fuentes no autorizadas.
