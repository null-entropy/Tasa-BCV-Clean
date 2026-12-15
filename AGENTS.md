# AGENTS.md — Tasa BCV - Clean

Instrucciones para agentes. Este archivo manda: si cambias comportamiento, actualízalo en el mismo cambio. El detalle de implementación vive en el código.

## 0. Comunicación

- Asume que el usuario no es programador y que está haciendo Vibe Coding. Procura hablarle al usuario en lenguaje llano, simple y formal, sin tecnicismos ni ejemplos innecesarios. Al iterar algo en la app di exactamente qué cambia, cómo se hará y qué efecto tiene en la práctica.
- Si un término técnico es inevitable (archivo, carpeta, botón o nombre visible), explícalo de la mejor manera para que entienda perfectamente.

## 1. Producto

- App Android nativa Kotlin + Compose (`com.tasabcv.app`): 3 pestañas **Ajustes · Tasas · Calculadora** (Tasas inicial), dólar/euro oficial BCV, calculadora Bs↔USD/EUR y widget.
- El BCV publica **un solo valor por día hábil** (~4–6:30 pm Caracas); nunca simular actualizaciones intradía.
- Lema visible: `"Aplicación confiable, ligera y sin anuncios"` (`ajustes_info_lema`, 1 línea centrada); debe coincidir en `README.md`.
- Optimización obligatoria: entre diseños equivalentes, el más ligero; sin trabajo pesado por frame, animaciones infinitas, polling, dependencias innecesarias ni recomposiciones evitables. Sin anuncios, analytics ni Firebase.

## 2. Entorno y comandos

- JDK 17; SDK único `C:\Android\Sdk` (`local.properties` acepta ruta escapada o normal; `android.overridePathCheck=true` resuelve espacios). PowerShell 5.1; `adb` en `C:\Android\Sdk\platform-tools\adb.exe` (no está en el PATH; los programas lo localizan).
- **STUDIO-FREE:** no abrir con Android Studio ni crear `.idea/`.
- Preparación normal: `.\herramientas\probar.ps1` (ver §6). Manual: `.\gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk` (0 errores; único aviso aceptado: el "experimental" de `android.overridePathCheck=true`).
- **Sin pruebas automáticas ni CI:** la verificación real es preparar, verificar la firma y probar en un teléfono físico.
- Versión actual: `versionCode 51 / versionName 4.9.10` en `app/build.gradle.kts` y en este archivo. `probar.ps1` y `publicar.ps1` leen esta línea con un patrón: mantén su formato exacto. Cada publicación exige `versionCode` mayor; el próximo número se propone una vez por ciclo (ver §6).
- La consola de Windows deforma acentos y flechas aunque el UTF-8 esté bien; no reescribas archivos por lo que veas ahí.

## 3. Arquitectura y datos

Flujo: `Compose → DolarViewModel → DolarRepository → HTTP GET (HttpURLConnection)`.

- `DolarUiState`: USD y EUR con `Loading | Loaded(rate,isFromCache,warning) | Empty`. La caché se pinta al instante; `warning` solo aparece si falló la consulta y se muestra lo guardado.
- `loadOnFirstOpen()` pinta la caché al instante; `loadOnFirstOpen()` y `onAppResumed()` refrescan si pasaron ≥30 min o nunca hubo consulta. `refresh()` actualiza USD y EUR juntos y `isRefreshing` bloquea dobles consultas. **Sin polling en segundo plano ni WorkManager.**
- Caché en `dolar_bcv_prefs`; las tasas se guardan como String (tolera Float viejo), válidas en `(0, 1_000_000]`, comparación `sameRate` 0.00005; incluye tasas, fechas, fuente, `previous_*`, tema, moneda del widget y última revisión.
- Proveedor único **dolarapi.com** (el BCV no tiene API pública), solo HTTPS y solo USD/EUR oficiales; no hay USDT ni criptomonedas.
- USD y EUR en paralelo, 2 GET independientes, timeout **6 s** por moneda.
- Tasa anterior: reutilizar `previous_*` si la fecha publicada no cambió; si no, consultar histórico diario `AAAA/MM/DD`, retrocediendo día a día, **saltando sábados y domingos**, máximo **5 días hábiles**, timeout **3 s** por intento. 404 = día sin publicación; otro fallo corta el retroceso y se usa lo guardado.
- Fin de semana o feriado: el proveedor devuelve el valor vigente; no calcular qué tasa "toca". **Prohibido** el histórico completo sin fecha (~112 KB).
- El User-Agent se arma en runtime con el `versionName` real.
- Endpoints: `https://ve.dolarapi.com/v1/dolares/oficial` y `/euros/oficial` (`promedio`, `fechaActualizacion`); históricos `.../v1/historicos/{dolares|euros}/oficial/{AAAA/MM/DD}` (`promedio`, `fecha`).

## 4. Límites técnicos

- Red/JSON solo **`HttpURLConnection` + `org.json`** (sin Retrofit, OkHttp ni Gson). `JSONObject` no acepta `InputStream` ni `Reader`: convertir el cuerpo a `String` y usar `JSONObject(body)`.
- Sin dependencias nuevas sin justificar y actualizar este archivo.
- ProGuard conserva el modelo (`DolarRate`, `DolarResult`, `DolarUiState`, `SingleRateState`, `UpdateInfo`, `ManualUpdateState` y `$*`), `MainActivity`, `DolarWidgetProvider` y `kotlin.Metadata`; `org.json` solo `dontwarn`. Si añades reflexión, añade reglas.
- Nombre visible `Tasa BCV - Clean`; permisos: `INTERNET`, `ACCESS_NETWORK_STATE` (sin uso actual) y `REQUEST_INSTALL_PACKAGES` (actualización propia). No añadir permisos sin necesidad.
- Comentarios en español, estilo Kotlin oficial y opt-ins `ExperimentalMaterial3Api`/`ExperimentalFoundationApi`. Sin `java.time` (minSdk 24): `Format.kt` parsea por prefijo.

## 5. Invariantes de interfaz

- Edge-to-edge, orientación vertical bloqueada, **cero scroll** en las 3 pantallas; `BoxWithConstraints`, `MaxContentWidth = 560.dp` y `boundedSp`.
- Márgenes adaptables: exterior horizontal 24/20/16 dp según ancho (cortes en 370 y 340 dp); exterior vertical 12/10/8 dp y separación entre fichas 20/16/12/8 dp según alto; barra inferior 22 dp laterales y 8 dp verticales. Usar las funciones de `Components.kt`.
- Transición de pestañas por **índice** (`routeIndex`: ajustes 0 · tasas 1 · calculadora 2), nunca por texto de ruta. El ícono de cada pestaña se elige por la etiqueta visible (`when (label)` en `MainScreen`, pasado a `NavItemContent`); si cambia un texto de pestaña, actualizar ese `when`.
- Movimiento único: `MotionSpring`/`MotionSpringIntOffset` (0.9/350), `PopSpring` (0.75/420) y fades de 140–200 ms; prohibidos los muelles ad-hoc. `MotionSpringColor` es el único de color.
- `pulseClick`: pulso **one-shot** con `Modifier.clickable` (indication null) y `graphicsLayer` sin recomposiciones. **Nunca estado "presionado" persistente** (fallas b/414319919 y b/186223077); el valor siempre converge a 1f.
- Cristal 3D: degradado vertical estático + contorno de 3 paradas + sombra. **Sin `RenderEffect` ni blur**.
- Temas: 4 variantes (`SISTEMA`=Grafito, `AZUL`, `VERDE`, `ROSADO`) × modo claro/oscuro del sistema = 8 paletas; el modo lo decide el sistema. `ThemeStore` persiste en `dolar_bcv_prefs` y se carga en `MainActivity.onCreate` y `DolarWidgetProvider.buildViews` **antes de pintar**.
- Widget: `RemoteViews` clásico (no Glance), **solo lee caché, nunca HTTP**; 4×2, mínimo 250×110 dp, aviso cada 30 min; toggle `com.tasabcv.app.TOGGLE_CURRENCY`; tocarlo abre `MainActivity`.
- Fondos del widget: 8 shapes. `widget_background` = grafito **oscuro**, `widget_bg_grafito_light` = grafito claro; **NO existe `widget_bg_grafito_dark.xml`**. Dos chips (oscuro/claro) y colores de texto desde `ThemeStore.paletteFor`.
- Íconos: 4 alias con MAIN/LAUNCHER. `.MainActivity` siempre `enabled="true"` **sin** LAUNCHER (si no, se rompen widget y alias); el cambio se aplica en `MainActivity.onStop` con `ThemeStore.applyIconIfNeeded`.
- Tasas: sin botones de copiar/compartir; tocar la ficha copia (`pulseClick` 0.97f) y muestra "Tasa copiada" ~1.2 s. Pill de estado centrada; **sin botón "Reintentar"** (refresco en barra superior y `onAppResumed`). El chip de delta siempre reserva espacio: flecha de tendencia real o "—" fantasma.
- Ajustes: sin título, 4 fichas, 3 separaciones iguales, sin scroll. La ficha del widget usa `requestPinAppWidget` solo si el launcher lo soporta; si no, el toque no hace nada. La ficha de actualización solo muestra texto animado; la de información cierra con el lema en 1 línea.
- Calculadora: `.` = miles, `,` = decimales (2), máximo 12 dígitos enteros; `CurrencyVisualTransformation` + `sanitizeInput()`; sin etiquetas "Monto en…" (las siglas son placeholder); el selector limpia campos; 2 botones de copiar y 4 atajos (5/10/20/50); sin scroll y con `imePadding`.
- `sanitizeInput()`: punto con exactamente 3 dígitos detrás y parte entera de 1–3 dígitos (distinta de cero) = miles (`1.000` → `1000`); el resto de puntos sueltos = decimales (`36.50` → `36,50`, `0.500` → `0,50`).
- Actualización propia: `https://api.github.com/repos/null-entropy/Tasa-BCV-Clean/releases/latest`; revisar cada 24 h, 2 s después de abrir; **404 = al día, no "sin conexión"**; descargar en `cacheDir/updates/` e instalar con `FileProvider`; si falta permiso de orígenes desconocidos, reanudar en `MainActivity.onResume`.

## 6. Probar, aprobar y publicar

> Solo publicar si el usuario lo pide expresamente y ya probó la versión en su teléfono. No sugerirlo. Si no dio `versionName`/`versionCode`, preguntar una vez por ciclo; en reintentos no volver a preguntar.

- Antes de la primera preparación del ciclo, subir `versionName` y `versionCode` en `app/build.gradle.kts` y en la línea de versión de este archivo. Debe ser mayor que la última versión publicada y que la instalada en el teléfono.
- **Probar:** `.\herramientas\probar.ps1` prepara, verifica versión/firma/huella, guarda copia y ficha en `entregas/` e instala conservando datos; abre la app y revisa fallos. Nunca desinstala ni publica. Opciones: `-SoloPreparar`, `-Dispositivo "SERIAL"` y `-Captura`.
- Sin teléfono o si Android rechaza la instalación: explicar sin desinstalar (activar «Depuración por USB», desbloquear y aceptar el aviso). Ante firma distinta o restricción del fabricante, detener y explicar.
- `entregas/` es temporal e ignorada por Git. No crearla vacía: `probar.ps1` la crea al guardar la primera copia y `publicar.ps1` la borra al publicar. Sin APK olvidados; si se abandona un ciclo, limpiarla. La huella de fuente incluye archivos sin seguimiento no ignorados: no crees ni cambies archivos sueltos en el proyecto entre probar y publicar (las notas van fuera del proyecto).
- Al entregar una prueba, informar versión, cambios, lo verificado y no verificado, ruta en `entregas/`, huella SHA-256, qué debe verse en Ajustes → Información y pasos de prueba; cerrar con «No se publicó nada; la versión pública sigue en X».
- Si falla: corregir y repetir con el mismo número de versión (reinstalar conserva datos). No publicar versiones de prueba ni etiquetas falsas: cualquier publicación visible avisa a usuarios reales; la actualización automática solo se prueba tras publicar o con otro teléfono.

**Qué autoriza cada orden:**

- «prepárala / instálala / prueba»: preparar, guardar en `entregas/` e instalar; no guardar en Git ni publicar.
- «guarda / comitea / sube»: guardar y subir a `origin/main`; **no** publicar.
- «aprobado / publícalo / publica»: con la copia ya probada, guardar y subir si falta y publicar esa copia exacta; no rehacer la app. Si no se probó, preparar e instalar primero.

**Publicar con `.\herramientas\publicar.ps1`:**

1. Tras aprobar: revisar `git status`/`git diff`, guardar y subir a `origin/main` (sin commit vacío).
2. Ensayar con `-Apk "entregas\TasaBCV-Clean-v<version>-<huella8>.apk" -Version "<version>" -Notas "<texto llano>" -Simular`; publicar con los mismos datos y `-Confirmar` (o `-NotasArchivo "<archivo fuera del proyecto>"`). Notas en texto plano, lenguaje llano, sin Markdown y ≤1200 caracteres.
3. El programa exige copia con ficha, firma/versión/tamaño/huella correctos, proyecto sin cambios desde la prueba, árbol de trabajo limpio, `AGENTS.md` y `origin/main` sincronizados y versión mayor a la publicada. Publica con el **commit exacto**, sube `TasaBCV-Clean.apk`, verifica tamaño/huella y enlaces públicos, borra publicaciones y etiquetas anteriores, deja **una sola release y una sola etiqueta** y limpia `entregas/`. Si falla antes de publicar limpia el borrador; si falla después no borra la publicación nueva y se corrige con versión mayor (reintentar con la misma copia reanuda la limpieza).
4. Release: `tag_name = v<versionName>`, `name = Tasa BCV - Clean v<versionName>`, `target_commitish = <commit aprobado>`, `draft`/`prerelease` en `false`, notas en texto plano y único adjunto `TasaBCV-Clean.apk` tipo `application/vnd.android.package-archive`.

Firma (crítico): `keystore/dolarbcv-release.keystore` (PKCS12, alias `dolarbcv`, RSA 2048), contraseñas en `keystore.properties`, DN `CN=Dolar BCV, OU=App, O=Dolar BCV, L=Caracas, ST=Distrito Capital, C=VE`, huella SHA-256 `0e3eea8bfe7bb0bc24492b488b82d86839a0c2453167d710eaa6bc1f30eaef37` (exigida por los programas). **Nunca** perder, regenerar, renombrar ni subir la clave o las contraseñas; `storeFile` es relativo a la raíz. Si `apksigner` dice `v1 scheme: false` pero `jarsigner -verify` dice `jar verified`, no tocar nada.

Autenticación: el token sale solo en memoria de `git credential fill`; nunca pedirlo al usuario, imprimirlo ni guardarlo. Los programas hablan directo con GitHub sin depender del MCP.

## 7. Git

- `origin`: `https://github.com/null-entropy/Tasa-BCV-Clean`, rama `main`.
- Sin pedido de guardar: mostrar `git status`/`git diff` y preguntar antes de comitear; nunca commit vacío. Prohibido `--force`, rebase interactivo y tocar configuración.
- Órdenes de guardado/publicación en §6. No hay hook `post-commit`: el push se hace explícito.
- Nunca subir `keystore/`, `keystore.properties`, `local.properties` ni `entregas/`.