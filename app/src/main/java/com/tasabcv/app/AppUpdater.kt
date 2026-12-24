package com.tasabcv.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Datos de una versión nueva publicada en el repositorio oficial. */
data class UpdateInfo(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val apkSha256: String
)

/**
 * Estados del botón-ficha "Buscar actualización" en Ajustes.
 * [animationKey] agrupa el progreso de descarga bajo una sola clave para que
 * la transición de entrada ocurra una vez y el porcentaje avance sin rebotar
 * en cada punto porcentual.
 */
sealed class ManualUpdateState(val animationKey: String) {
    data object Idle : ManualUpdateState("idle")
    data object Checking : ManualUpdateState("checking")
    data object UpToDate : ManualUpdateState("up_to_date")
    data object Offline : ManualUpdateState("offline")
    data object CheckFailed : ManualUpdateState("check_failed")
    data object DownloadFailed : ManualUpdateState("download_failed")
    data object VerificationFailed : ManualUpdateState("verify_failed")
    data object InstallFailed : ManualUpdateState("install_failed")
    data object PendingPermissionDenied : ManualUpdateState("permission_denied")
    data object PendingMissing : ManualUpdateState("pending_missing")
    data class Downloading(val progress: Int) : ManualUpdateState("downloading")
}

/** Error mostrado en el cartel diario de actualización. */
enum class UpdateError { OFFLINE, DOWNLOAD, VERIFY, INSTALL }

private sealed interface CheckResult {
    data class Available(val info: UpdateInfo) : CheckResult
    data object UpToDate : CheckResult
    data object Offline : CheckResult
    data object Failed : CheckResult
}

private sealed interface DownloadResult {
    data class Success(val file: File) : DownloadResult
    data object Offline : DownloadResult
    data object DownloadFailed : DownloadResult
    data object VerificationFailed : DownloadResult
}

/** Resultado de intentar entregar el APK ya validado al instalador. */
private enum class InstallOutcome { LAUNCHED, SETTINGS_OPENED, PENDING_SAVED, FAILED }

/** Tipo de operación en curso: una sola a la vez en todo el actualizador. */
private enum class OperationKind { NONE, MANUAL, DAILY_CHECK, DIALOG_DOWNLOAD }

/**
 * Sistema ligero de actualización propia:
 *   1. Revisión automática 1 sola vez al día (cada 24 h), 2 segundos después
 *      de abrir la app para no competir con la descarga de las tasas.
 *   2. Revisión manual instantánea desde la 3.ª ficha de Ajustes: si encuentra
 *      versión nueva, la descarga e instala directo mostrando el porcentaje.
 *   3. Usa únicamente HttpURLConnection + org.json + FileProvider del sistema.
 *   4. Una sola operación a la vez (chequeo o descarga), descarga temporal
 *      validada (nombre, origen, tamaño, huella, paquete/versión/firma) y
 *      pendiente persistido para reintentar la instalación al volver a primer
 *      plano si el proceso o la actividad quedaron en segundo plano.
 */
object AppUpdater {

    private const val ENDPOINT_LATEST_RELEASE =
        "https://api.github.com/repos/null-entropy/Tasa-BCV-Clean/releases/latest"
    private const val APK_ASSET_NAME = "TasaBCV-Clean.apk"
    private const val KEY_LAST_UPDATE_CHECK = "last_update_check_time"
    private const val KEY_PENDING_PATH = "pending_update_apk_path"
    private const val KEY_PENDING_VERSION = "pending_update_version"
    private const val KEY_PENDING_PERMISSION_OPENED = "pending_update_permission_opened"
    private const val DAILY_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val CHECK_TIMEOUT_MS = 6000
    private const val DOWNLOAD_TIMEOUT_MS = 15000
    private const val FEEDBACK_DISPLAY_MS = 2500L
    private const val MIN_CHECKING_VISUAL_MS = 450L
    private const val MAX_APK_SIZE_BYTES = 50L * 1024L * 1024L
    private const val HEX_CHARS = "0123456789abcdef"
    private val VERSION_TAG_REGEX = Regex("^[vV]?\\d+(?:\\.\\d+)+$")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var manualState: ManualUpdateState by mutableStateOf(ManualUpdateState.Idle)
        private set

    var dailyPromptInfo: UpdateInfo? by mutableStateOf(null)
        private set

    var dialogDownloadProgress: Int? by mutableStateOf(null)
        private set

    var dialogError: UpdateError? by mutableStateOf(null)
        private set

    /** Token de la operación activa (0 = ninguna) y su tipo. */
    private var tokenCounter = 0L
    private var activeToken = 0L
    private var activeOp = OperationKind.NONE

    /** Evita programar dos chequeos diarios mientras el primero espera su turno. */
    private var dailyCheckScheduled = false

    /** Job de la descarga iniciada desde el cartel diario (para cancelarla). */
    private var dialogDownloadJob: Job? = null

    /** Conexiones activas de descargas del diálogo, por token (se cierran al cancelar). */
    private val dialogConnections = ConcurrentHashMap<Long, HttpURLConnection>()

    /** Archivos temporales de cada intento de descarga, por token (para cancelar solo los suyos). */
    private val attemptFiles = ConcurrentHashMap<Long, AttemptFiles>()

    private data class AttemptFiles(val partFile: File, val finalFile: File)

    /** La actividad está en primer plano (MainActivity.onResume / onPause). */
    private var isAppInForeground = false

    // ---------------------------------------------------------------------
    // Ciclo de vida de la actividad
    // ---------------------------------------------------------------------

    /** MainActivity.onResume: la app vuelve a primer plano. */
    fun onAppResumed(context: Context) {
        isAppInForeground = true
        if (activeOp != OperationKind.NONE) return
        val appContext = context.applicationContext
        val updatesDir = File(appContext.cacheDir, "updates")
        val pending = readPending(appContext)
        if (pending == null) {
            // Sin pendiente ni operación activa ningún archivo de updates/
            // está en uso: limpia huérfanos (p. ej. el APK que se dejó para el
            // instalador, ya sin pendiente, al volver a la app).
            if (canCleanUpdatesDir()) {
                cleanUpdatesDir(updatesDir, null)
            }
            return
        }
        val apkFile = File(pending.path)

        if (!apkFile.exists() || !apkFile.isFile || apkFile.length() <= 0L) {
            clearPending(appContext)
            apkFile.delete()
            if (canCleanUpdatesDir()) cleanUpdatesDir(updatesDir, null)
            notifyPendingProblem(
                appContext,
                ManualUpdateState.PendingMissing,
                R.string.update_pending_missing_msg
            )
            return
        }

        // Si ya hay instalada una versión igual o mayor, el pendiente sobra.
        if (!isNewerVersion(installedVersionName(appContext), pending.versionName)) {
            clearPending(appContext)
            apkFile.delete()
            if (canCleanUpdatesDir()) cleanUpdatesDir(updatesDir, null)
            return
        }

        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !appContext.packageManager.canRequestPackageInstalls()
        if (needsPermission) {
            if (pending.permissionOpened) {
                // Volvió de los ajustes sin conceder el permiso: se limpia el
                // pendiente y se avisa con claridad (ni mudo ni días después).
                clearPending(appContext)
                apkFile.delete()
                if (canCleanUpdatesDir()) cleanUpdatesDir(updatesDir, null)
                notifyPendingProblem(
                    appContext,
                    ManualUpdateState.PendingPermissionDenied,
                    R.string.update_pending_permission_denied_msg
                )
            } else {
                markPendingPermissionOpened(appContext)
                if (!openUnknownSourcesSettings(appContext)) {
                    clearPending(appContext)
                    apkFile.delete()
                    if (canCleanUpdatesDir()) cleanUpdatesDir(updatesDir, null)
                    notifyPendingProblem(
                        appContext,
                        ManualUpdateState.InstallFailed,
                        R.string.update_pending_install_failed_msg
                    )
                }
            }
            return
        }

        // Listo para instalar: se limpia el pendiente ANTES de lanzar el
        // instalador para no relanzarlo al volver del instalador.
        clearPending(appContext)
        cleanUpdatesDir(updatesDir, apkFile.absolutePath)
        if (launchPackageInstaller(appContext, apkFile)) {
            recordLastCheckTime(appContext)
        } else {
            apkFile.delete()
            notifyPendingProblem(
                appContext,
                ManualUpdateState.InstallFailed,
                R.string.update_pending_install_failed_msg
            )
        }
    }

    /** MainActivity.onPause: la app pasa a segundo plano. */
    fun onAppPaused() {
        isAppInForeground = false
    }

    /**
     * Permite borrar `updates/` completo solo si no hay pendiente ya resuelto
     * ni operación/flujo (manual, cartel diario, chequeo diario) que pueda
     * estar usando sus archivos.
     */
    private fun canCleanUpdatesDir(): Boolean {
        if (activeOp != OperationKind.NONE) return false
        if (dailyCheckScheduled) return false
        if (manualState !is ManualUpdateState.Idle) return false
        if (dailyPromptInfo != null) return false
        if (dialogDownloadProgress != null || dialogError != null) return false
        if (dialogDownloadJob != null) return false
        if (attemptFiles.isNotEmpty()) return false
        return true
    }

    // ---------------------------------------------------------------------
    // Revisión automática diaria
    // ---------------------------------------------------------------------

    /**
     * Revisión automática diaria (máximo 1 vez cada 24 h). Espera 2 segundos
     * tras abrir la app para que el dólar y el euro carguen primero sin estorbo.
     * No se repite mientras el diálogo esté visible ni con otra operación en
     * curso; un fallo de conexión/servidor no gasta el turno diario.
     */
    fun checkDailyIfNeeded(context: Context) {
        if (activeOp != OperationKind.NONE) return
        if (dailyPromptInfo != null) return
        if (dailyCheckScheduled) return
        val appContext = context.applicationContext
        val prefs = prefsOf(appContext)
        val lastCheck = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
        // Una marca futura (reloj corregido hacia atrás) cuenta como vencida.
        val elapsed = System.currentTimeMillis() - lastCheck
        if (lastCheck != 0L && elapsed in 0L until DAILY_INTERVAL_MS) {
            return
        }

        dailyCheckScheduled = true
        scope.launch {
            try {
                delay(2_000L)
                if (!isAppInForeground) return@launch
                val now = System.currentTimeMillis()
                val freshLast = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)
                val freshElapsed = now - freshLast
                if (freshLast != 0L && freshElapsed in 0L until DAILY_INTERVAL_MS) return@launch
                if (activeOp != OperationKind.NONE || dailyPromptInfo != null) return@launch

                val token = beginOperation(OperationKind.DAILY_CHECK)
                try {
                    when (val result = withContext(Dispatchers.IO) { checkRemoteRelease(appContext) }) {
                        is CheckResult.Available -> {
                            // El turno diario NO se registra aquí: se registra
                            // al posponer/cerrar el aviso o al instalar con éxito.
                            dailyPromptInfo = result.info
                        }
                        CheckResult.UpToDate -> recordLastCheckTime(appContext)
                        CheckResult.Offline, CheckResult.Failed -> {
                            // Sin conexión o fallo del servidor: no se gasta el turno diario.
                        }
                    }
                } finally {
                    finishOperation(token)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Un fallo inesperado no deja bloqueado el chequeo diario.
            } finally {
                dailyCheckScheduled = false
            }
        }
    }

    // ---------------------------------------------------------------------
    // Acciones del usuario
    // ---------------------------------------------------------------------

    /**
     * Acción al presionar la 3.ª ficha de Ajustes ("Buscar actualización"):
     *   Idle -> Checking ("Buscando…") ->
     *     • Available: descarga directa ("Descargando actualización… X %") e instala
     *     • UpToDate: "Ya tienes la última versión" (2.5 s) -> Idle
     *     • Offline: "Sin conexión" (2.5 s) -> Idle
     *     • Fallos del servidor/descarga/verificación: mensaje propio (2.5 s) -> Idle
     * Se ignora cualquier clic si hay otra operación en curso o el estado no es Idle.
     */
    fun onManualCardClick(context: Context) {
        if (activeOp != OperationKind.NONE) return
        if (manualState !is ManualUpdateState.Idle) return
        if (dailyPromptInfo != null) return
        val appContext = context.applicationContext
        val token = beginOperation(OperationKind.MANUAL)
        manualState = ManualUpdateState.Checking

        scope.launch {
            try {
                val start = System.currentTimeMillis()
                val result = withContext(Dispatchers.IO) { checkRemoteRelease(appContext) }
                // Un cambio de reloj durante el chequeo nunca alarga la espera.
                val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
                if (elapsed < MIN_CHECKING_VISUAL_MS) {
                    delay(MIN_CHECKING_VISUAL_MS - elapsed)
                }

                when (result) {
                    is CheckResult.Available -> {
                        manualState = ManualUpdateState.Downloading(0)
                        val downloadResult = withContext(Dispatchers.IO) {
                            downloadApk(appContext, result.info, token) { pct ->
                                scope.launch {
                                    if (token == activeToken &&
                                        manualState is ManualUpdateState.Downloading
                                    ) {
                                        manualState = ManualUpdateState.Downloading(pct)
                                    }
                                }
                            }
                        }
                        when (downloadResult) {
                            is DownloadResult.Success -> {
                                when (deliverUpdate(appContext, downloadResult.file, result.info)) {
                                    InstallOutcome.LAUNCHED -> {
                                        recordLastCheckTime(appContext)
                                        manualState = ManualUpdateState.Idle
                                        finishOperation(token)
                                    }
                                    InstallOutcome.SETTINGS_OPENED,
                                    InstallOutcome.PENDING_SAVED -> {
                                        manualState = ManualUpdateState.Idle
                                        finishOperation(token)
                                    }
                                    InstallOutcome.FAILED ->
                                        settleManual(ManualUpdateState.InstallFailed, token)
                                }
                            }
                            DownloadResult.Offline ->
                                settleManual(ManualUpdateState.Offline, token)
                            DownloadResult.DownloadFailed ->
                                settleManual(ManualUpdateState.DownloadFailed, token)
                            DownloadResult.VerificationFailed ->
                                settleManual(ManualUpdateState.VerificationFailed, token)
                        }
                    }
                    CheckResult.UpToDate -> {
                        recordLastCheckTime(appContext)
                        settleManual(ManualUpdateState.UpToDate, token)
                    }
                    CheckResult.Offline -> settleManual(ManualUpdateState.Offline, token)
                    CheckResult.Failed -> settleManual(ManualUpdateState.CheckFailed, token)
                }
            } catch (e: CancellationException) {
                cleanupAttemptFiles(token)
                throw e
            } catch (_: Exception) {
                manualState = ManualUpdateState.Idle
                finishOperation(token)
            } finally {
                attemptFiles.remove(token)
            }
        }
    }

    /** Inicia la descarga e instalación desde el cartel de aviso diario. */
    fun startDialogUpdate(context: Context) {
        val info = dailyPromptInfo ?: return
        if (activeOp != OperationKind.NONE) return
        if (dialogDownloadProgress != null) return
        val appContext = context.applicationContext
        val token = beginOperation(OperationKind.DIALOG_DOWNLOAD)
        dialogError = null
        dialogDownloadProgress = 0

        val job = scope.launch {
            try {
                val downloadResult = withContext(Dispatchers.IO) {
                    downloadApk(
                        appContext,
                        info,
                        token,
                        onConnectionOpened = { id, conn -> dialogConnections[id] = conn },
                        onConnectionClosed = { id, conn -> dialogConnections.remove(id, conn) }
                    ) { pct ->
                        scope.launch {
                            if (token == activeToken && dialogDownloadProgress != null) {
                                dialogDownloadProgress = pct
                            }
                        }
                    }
                }
                if (token != activeToken) {
                    // Resultado de un intento ya cancelado: nunca instalar y
                    // borrar el APK validado para no dejar huérfanos.
                    (downloadResult as? DownloadResult.Success)?.file?.delete()
                    return@launch
                }

                when (downloadResult) {
                    is DownloadResult.Success -> {
                        when (deliverUpdate(appContext, downloadResult.file, info)) {
                            InstallOutcome.LAUNCHED -> {
                                recordLastCheckTime(appContext)
                                dialogDownloadProgress = null
                                dailyPromptInfo = null
                                finishOperation(token)
                            }
                            InstallOutcome.SETTINGS_OPENED,
                            InstallOutcome.PENDING_SAVED -> {
                                dialogDownloadProgress = null
                                dailyPromptInfo = null
                                finishOperation(token)
                            }
                            InstallOutcome.FAILED ->
                                settleDialogError(UpdateError.INSTALL, token)
                        }
                    }
                    DownloadResult.Offline -> settleDialogError(UpdateError.OFFLINE, token)
                    DownloadResult.DownloadFailed -> settleDialogError(UpdateError.DOWNLOAD, token)
                    DownloadResult.VerificationFailed -> settleDialogError(UpdateError.VERIFY, token)
                }
            } catch (e: CancellationException) {
                // Cancela este intento: borra solo los temporales de SU intento
                // (nunca toca una descarga nueva iniciada tras cancelar).
                cleanupAttemptFiles(token)
                throw e
            } catch (_: Exception) {
                if (token == activeToken) {
                    settleDialogError(UpdateError.DOWNLOAD, token)
                }
            } finally {
                if (dialogDownloadJob === coroutineContext[Job]) dialogDownloadJob = null
                attemptFiles.remove(token)
            }
        }
        dialogDownloadJob = job
    }

    /**
     * Cancela la descarga del cartel diario: invalida la operación, cancela el
     * job (el bucle de descarga comprueba cancelación y borra los temporales
     * únicos de su intento), elimina temporales de `updates/` conservando un
     * pendiente válido y devuelve el cartel a los botones «Más tarde /
     * Actualizar ahora» sin consumir el turno diario ni lanzar el instalador.
     */
    fun cancelDialogDownload(context: Context) {
        if (activeOp != OperationKind.DIALOG_DOWNLOAD) return
        val appContext = context.applicationContext
        val token = activeToken
        val job = dialogDownloadJob
        // Invalida primero la operación: ninguna continuación aplicará error,
        // instalación ni tocará el estado de una operación posterior.
        activeToken = 0L
        activeOp = OperationKind.NONE
        dialogDownloadJob = null
        dialogDownloadProgress = null
        dialogError = null
        // Cierra la conexión/lectura activa para cortar el bloqueo de red ya.
        dialogConnections.remove(token)?.disconnect()
        job?.cancel()
        cleanUpdatesDir(File(appContext.cacheDir, "updates"), readPending(appContext)?.path)
    }

    /**
     * Cierra el cartel diario ("Más tarde", tocar fuera o atrás). Con un error
     * visible NO consume el turno diario (el próximo onResume podrá volver a
     * comprobar); sin error, sí lo registra como «Más tarde».
     */
    fun dismissDailyPrompt(context: Context) {
        if (dialogDownloadProgress != null) return
        val hadPrompt = dailyPromptInfo != null
        val hadError = dialogError != null
        dailyPromptInfo = null
        dialogError = null
        if (activeOp == OperationKind.DIALOG_DOWNLOAD) {
            // Cancela la espera de un mensaje de error: su temporizador ya no
            // debe tocar el estado de una operación posterior.
            activeToken = 0L
            activeOp = OperationKind.NONE
        }
        if (hadPrompt && !hadError) {
            recordLastCheckTime(context.applicationContext)
        }
    }

    // ---------------------------------------------------------------------
    // Operación única y temporizadores seguros
    // ---------------------------------------------------------------------

    private fun beginOperation(kind: OperationKind): Long {
        tokenCounter += 1L
        activeToken = tokenCounter
        activeOp = kind
        return activeToken
    }

    private fun finishOperation(token: Long) {
        if (token == activeToken) {
            activeToken = 0L
            activeOp = OperationKind.NONE
        }
    }

    /** Muestra un estado pasajero en la tarjeta y vuelve a Idle. El flujo manual
     *  no se cancela desde fuera, así que el temporizador siempre es suyo. */
    private suspend fun settleManual(state: ManualUpdateState, token: Long) {
        manualState = state
        delay(FEEDBACK_DISPLAY_MS)
        manualState = ManualUpdateState.Idle
        finishOperation(token)
    }

    /** Muestra un error en el cartel diario y lo limpia solo si sigue siendo suyo. */
    private suspend fun settleDialogError(error: UpdateError, token: Long) {
        if (token != activeToken) return
        dialogDownloadProgress = null
        dialogError = error
        delay(FEEDBACK_DISPLAY_MS)
        if (token == activeToken) {
            // Si el usuario cerró el cartel durante el error, el token ya no
            // coincide (el temporizador no debe tocar nada).
            dialogError = null
            finishOperation(token)
        }
    }

    // ---------------------------------------------------------------------
    // Revisión de la release
    // ---------------------------------------------------------------------

    private fun checkRemoteRelease(context: Context): CheckResult {
        var connection: HttpURLConnection? = null
        return try {
            val installedVersion = installedVersionName(context)
            connection = (URL(ENDPOINT_LATEST_RELEASE).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CHECK_TIMEOUT_MS
                readTimeout = CHECK_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", DolarRepository.buildUserAgent(context))
                instanceFollowRedirects = true
            }
            val code = connection.responseCode
            // 404 en /releases/latest significa que el repositorio respondió
            // pero aún no hay una publicación nueva colgada: la app está al día.
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return CheckResult.UpToDate
            if (code != HttpURLConnection.HTTP_OK) return CheckResult.Failed

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = try {
                JSONObject(body)
            } catch (_: Exception) {
                return CheckResult.Failed
            }
            val rawTag = json.optString("tag_name", "").trim()
            // Etiqueta con formato desconocido: respuesta inválida, se informa
            // como fallo de comprobación (sin consumir el turno diario).
            if (!VERSION_TAG_REGEX.matches(rawTag)) return CheckResult.Failed
            val remoteVersion = rawTag.removePrefix("v").removePrefix("V").trim()
            if (!isNewerVersion(installedVersion, remoteVersion)) {
                return CheckResult.UpToDate
            }

            // Solo el activo oficial con nombre exacto; si falta, es una
            // respuesta inválida de la release (no "al día").
            var targetAsset: JSONObject? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name", "") == APK_ASSET_NAME) {
                        targetAsset = asset
                        break
                    }
                }
            }
            val asset = targetAsset ?: return CheckResult.Failed

            val apkUrl = asset.optString("browser_download_url", "").trim()
            if (!isAllowedApkUrl(apkUrl)) return CheckResult.Failed

            val apkSize = asset.optLong("size", -1L)
            if (apkSize <= 0L || apkSize > MAX_APK_SIZE_BYTES) return CheckResult.Failed

            // La huella SHA-256 es OBLIGATORIA: sin `digest` válido
            // (`sha256:<64 hex>`) no se acepta la actualización.
            val rawDigest = asset.optString("digest", "").trim()
            val apkSha256 = parseSha256Digest(rawDigest) ?: return CheckResult.Failed

            val rawNotes = json.optString("body", "").trim()
            val notes = rawNotes.ifBlank {
                context.getString(R.string.update_dialog_default_notes)
            }
            CheckResult.Available(
                UpdateInfo(
                    versionName = remoteVersion,
                    notes = notes,
                    apkUrl = apkUrl,
                    apkSize = apkSize,
                    apkSha256 = apkSha256
                )
            )
        } catch (_: IOException) {
            CheckResult.Offline
        } catch (_: Exception) {
            CheckResult.Failed
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Compara versiones numéricas tipo "4.8.1" vs "4.9.0". La versión remota
     * debe cumplir `^[vV]?\d+(\.\d+)+$`; si no, no se considera más nueva.
     */
    internal fun isNewerVersion(installed: String, remote: String): Boolean {
        val rawRemote = remote.trim()
        if (!VERSION_TAG_REGEX.matches(rawRemote)) return false
        val cleanRemote = rawRemote.removePrefix("v").removePrefix("V")
        val cleanInstalled = installed.trim().substringBefore("-")
        if (cleanInstalled == cleanRemote) return false
        val remoteParts = cleanRemote.split(".").map { it.toIntOrNull() ?: return false }
        val installedParts = cleanInstalled.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(installedParts.size, remoteParts.size)
        for (i in 0 until maxLen) {
            val cur = installedParts.getOrElse(i) { 0 }
            val rem = remoteParts.getOrElse(i) { 0 }
            if (rem > cur) return true
            if (rem < cur) return false
        }
        return false
    }

    /** URL de descarga: solo HTTPS y hosts de GitHub (o sus subdominios de contenido). */
    private fun isAllowedApkUrl(url: String): Boolean {
        if (url.isBlank()) return false
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase() ?: return false
        if (host == "github.com" || host == "githubusercontent.com") return true
        return host.endsWith(".githubusercontent.com")
    }

    /** Acepta `sha256:<64 hex>` (sin distinguir mayúsculas) y devuelve el hex en minúsculas. */
    private fun parseSha256Digest(raw: String): String? {
        val value = raw.trim()
        if (!value.startsWith("sha256:", ignoreCase = true)) return null
        val hex = value.substring(7).trim().lowercase()
        if (hex.length != 64) return null
        if (hex.any { it !in HEX_CHARS }) return null
        return hex
    }

    // ---------------------------------------------------------------------
    // Descarga y validación del APK
    // ---------------------------------------------------------------------

    /**
     * Descarga, valida y devuelve el APK en [DownloadResult]. Los temporales
     * tienen nombre único por intento; cualquier fallo (red, E/S de escritura
     * o cierre de los `use`, tamaño, SHA-256, renombrado o validación del APK)
     * se resuelve como fallo y el `finally` borra los temporales, mientras que
     * la cancelación cooperativa se propaga como CancellationException.
     */
    private suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        attemptId: Long,
        onConnectionOpened: ((Long, HttpURLConnection) -> Unit)? = null,
        onConnectionClosed: ((Long, HttpURLConnection) -> Unit)? = null,
        onProgress: (Int) -> Unit
    ): DownloadResult {
        if (!isAllowedApkUrl(info.apkUrl)) return DownloadResult.DownloadFailed
        if (info.apkSize <= 0L || info.apkSize > MAX_APK_SIZE_BYTES) {
            return DownloadResult.DownloadFailed
        }
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return DownloadResult.DownloadFailed
        }
        // Nombre único por intento: el token se reinicia en cada proceso, así
        // que se combina con nanoTime para no chocar con el APK de un
        // pendiente guardado por un proceso anterior.
        val attemptKey = "$attemptId-${System.nanoTime()}"
        val partFile = File(updatesDir, "update-$attemptKey.part")
        val finalFile = File(updatesDir, "TasaBCV-Clean-update-$attemptKey.apk")
        attemptFiles[attemptId] = AttemptFiles(partFile, finalFile)
        var connection: HttpURLConnection? = null
        var result: DownloadResult = DownloadResult.DownloadFailed
        try {
            val conn = try {
                (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = DOWNLOAD_TIMEOUT_MS
                    readTimeout = DOWNLOAD_TIMEOUT_MS
                    setRequestProperty("User-Agent", DolarRepository.buildUserAgent(context))
                    instanceFollowRedirects = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                result = DownloadResult.Offline
                return result
            }
            connection = conn
            coroutineContext.ensureActive()
            onConnectionOpened?.invoke(attemptId, conn)
            coroutineContext.ensureActive()
            val responseCode = try {
                conn.responseCode
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                coroutineContext.ensureActive()
                result = DownloadResult.Offline
                return result
            }
            if (responseCode != HttpURLConnection.HTTP_OK) {
                result = DownloadResult.DownloadFailed
                return result
            }
            val contentLength = try {
                conn.contentLengthLong
            } catch (_: Exception) {
                -1L
            }
            if (contentLength > 0L && contentLength != info.apkSize) {
                result = DownloadResult.DownloadFailed
                return result
            }

            val input = try {
                conn.inputStream
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                coroutineContext.ensureActive()
                result = DownloadResult.Offline
                return result
            }
            input.use { network ->
                val output = try {
                    FileOutputStream(partFile)
                } catch (_: Exception) {
                    result = DownloadResult.DownloadFailed
                    return result
                }
                output.use { fileOut ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(8 * 1024)
                    var downloadedBytes = 0L
                    var lastReportedPct = -1
                    var exceeded = false
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = try {
                            network.read(buffer)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: IOException) {
                            coroutineContext.ensureActive()
                            result = DownloadResult.Offline
                            return result
                        }
                        if (read == -1) break
                        // Cancelación atendida ANTES de escribir/digest/progreso.
                        coroutineContext.ensureActive()
                        downloadedBytes += read
                        if (downloadedBytes > info.apkSize || downloadedBytes > MAX_APK_SIZE_BYTES) {
                            exceeded = true
                            break
                        }
                        try {
                            fileOut.write(buffer, 0, read)
                        } catch (_: IOException) {
                            result = DownloadResult.DownloadFailed
                            return result
                        }
                        digest.update(buffer, 0, read)
                        val pct = ((downloadedBytes * 100L) / info.apkSize).toInt().coerceIn(0, 100)
                        if (pct != lastReportedPct) {
                            lastReportedPct = pct
                            onProgress(pct)
                        }
                    }
                    try {
                        fileOut.flush()
                    } catch (_: IOException) {
                        result = DownloadResult.DownloadFailed
                        return result
                    }
                    if (exceeded) {
                        result = DownloadResult.DownloadFailed
                        return result
                    }
                    if (downloadedBytes != info.apkSize) {
                        result = DownloadResult.DownloadFailed
                        return result
                    }
                    // La huella SHA-256 siempre se compara (obligatoria desde el JSON).
                    val actual = toHex(digest.digest())
                    if (!actual.equals(info.apkSha256, ignoreCase = true)) {
                        result = DownloadResult.VerificationFailed
                        return result
                    }

                    coroutineContext.ensureActive()
                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        result = DownloadResult.VerificationFailed
                        return result
                    }
                    if (!isValidDownloadedApk(context, finalFile, info)) {
                        result = DownloadResult.VerificationFailed
                        return result
                    }
                    // Última comprobación de cancelación tras validar: si se
                    // canceló durante la verificación, el finally borra el APK.
                    coroutineContext.ensureActive()
                }
            }
            // Recién ahora, con los `use` ya cerrados sin errores, se marca el
            // éxito: si el cierre lanza E/S, el catch lo trata como descarga
            // fallida y el finally borra el APK validado (sin huérfanos).
            coroutineContext.ensureActive()
            // La limpieza global de restos anteriores la hace deliverUpdate
            // cuando este intento ya está validado y garantizado como pendiente
            // o instalación; hacerla aquí podría borrar archivos de otro
            // intento si la coroutine se cancela justo después.
            onProgress(100)
            result = DownloadResult.Success(finalFile)
            // Si la cancelación llega en este último tramo, el catch cambia
            // el resultado y el finally borra el APK validado.
            coroutineContext.ensureActive()
            return result
        } catch (e: CancellationException) {
            // Cancelación cooperativa: el finally borra los temporales.
            result = DownloadResult.DownloadFailed
            throw e
        } catch (_: Exception) {
            // Cualquier fallo de E/S/cierre no previsto se informa como
            // descarga fallida; el finally borra el temporal/APK.
            result = DownloadResult.DownloadFailed
            return result
        } finally {
            // Solo limpia/desconecta ESTA conexión (las descargas nuevas usan
            // otro token y nunca se ven afectadas por una vieja).
            connection?.let { active ->
                onConnectionClosed?.invoke(attemptId, active)
                active.disconnect()
            }
            // Cualquier fallo borra el temporal y el archivo parcial; nunca
            // toca un pendiente válido previo (que tiene otro nombre).
            if (result !is DownloadResult.Success) {
                partFile.delete()
                finalFile.delete()
            } else {
                partFile.delete()
            }
        }
    }
    /**
     * Valida el APK descargado: paquete propio, versión remota y versionCode
     * mayor que el instalado, y certificado firmante idéntico (SHA-256) al de
     * la app instalada. Si algo no se puede verificar, devuelve false.
     */
    private fun isValidDownloadedApk(context: Context, apkFile: File, info: UpdateInfo): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            if (archiveInfo.packageName != context.packageName) return false
            val archiveVersionName = archiveInfo.versionName?.trim().orEmpty()
            if (archiveVersionName != info.versionName) return false

            @Suppress("DEPRECATION")
            val installedInfo = try {
                pm.getPackageInfo(context.packageName, flags)
            } catch (_: Exception) {
                return false
            }
            if (versionCodeOf(archiveInfo) <= versionCodeOf(installedInfo)) return false

            val archiveCert = signerSha256(archiveInfo) ?: return false
            val installedCert = signerSha256(installedInfo) ?: return false
            archiveCert == installedCert
        } catch (_: Exception) {
            false
        }
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    /** Huella SHA-256 del único certificado firmante; null si no se puede verificar. */
    private fun signerSha256(info: PackageInfo): String? {
        val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            val signers = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            signers ?: return null
        } else {
            @Suppress("DEPRECATION")
            info.signatures ?: return null
        }
        if (signatures.size != 1) return null
        return try {
            toHex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray()))
        } catch (_: Exception) {
            null
        }
    }

    private fun toHex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            builder.append(HEX_CHARS[value ushr 4]).append(HEX_CHARS[value and 0x0F])
        }
        return builder.toString()
    }

    // ---------------------------------------------------------------------
    // Entrega al instalador y pendiente persistido
    // ---------------------------------------------------------------------

    /**
     * Entrega el APK validado:
     *   - en segundo plano: guarda el pendiente (no se puede abrir el instalador);
     *   - sin permiso de orígenes desconocidos: guarda el pendiente y abre ajustes;
     *   - con permiso: limpia el pendiente y lanza el instalador.
     */
    private fun deliverUpdate(context: Context, apkFile: File, info: UpdateInfo): InstallOutcome {
        val updatesDir = File(context.cacheDir, "updates")
        if (!isAppInForeground) {
            savePending(context, apkFile, info.versionName, permissionOpened = false)
            cleanUpdatesDir(updatesDir, apkFile.absolutePath)
            return InstallOutcome.PENDING_SAVED
        }
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        if (needsPermission) {
            savePending(context, apkFile, info.versionName, permissionOpened = true)
            cleanUpdatesDir(updatesDir, apkFile.absolutePath)
            return if (openUnknownSourcesSettings(context)) {
                InstallOutcome.SETTINGS_OPENED
            } else {
                clearPending(context)
                apkFile.delete()
                InstallOutcome.FAILED
            }
        }
        // Se limpia el pendiente ANTES de lanzar el instalador para no
        // relanzarlo al volver del instalador; los archivos viejos se limpian
        // dejando solo el APK que se va a instalar.
        clearPending(context)
        cleanUpdatesDir(updatesDir, apkFile.absolutePath)
        return if (launchPackageInstaller(context, apkFile)) {
            InstallOutcome.LAUNCHED
        } else {
            apkFile.delete()
            InstallOutcome.FAILED
        }
    }

    private data class PendingUpdate(
        val path: String,
        val versionName: String,
        val permissionOpened: Boolean
    )

    private fun prefsOf(context: Context): SharedPreferences =
        context.getSharedPreferences(DolarRepository.PREFS_NAME, Context.MODE_PRIVATE)

    private fun readPending(context: Context): PendingUpdate? {
        val prefs = prefsOf(context)
        val path = prefs.getString(KEY_PENDING_PATH, null) ?: return null
        val version = prefs.getString(KEY_PENDING_VERSION, null) ?: return null
        if (path.isBlank() || version.isBlank()) return null
        return PendingUpdate(
            path = path,
            versionName = version,
            permissionOpened = prefs.getBoolean(KEY_PENDING_PERMISSION_OPENED, false)
        )
    }

    /** commit() para que el pendiente sobreviva aunque el proceso muera justo después. */
    private fun savePending(
        context: Context,
        apkFile: File,
        versionName: String,
        permissionOpened: Boolean
    ) {
        prefsOf(context).edit()
            .putString(KEY_PENDING_PATH, apkFile.absolutePath)
            .putString(KEY_PENDING_VERSION, versionName)
            .putBoolean(KEY_PENDING_PERMISSION_OPENED, permissionOpened)
            .commit()
    }

    private fun markPendingPermissionOpened(context: Context) {
        prefsOf(context).edit().putBoolean(KEY_PENDING_PERMISSION_OPENED, true).commit()
    }

    private fun clearPending(context: Context) {
        prefsOf(context).edit()
            .remove(KEY_PENDING_PATH)
            .remove(KEY_PENDING_VERSION)
            .remove(KEY_PENDING_PERMISSION_OPENED)
            .commit()
    }

    private fun recordLastCheckTime(context: Context) {
        prefsOf(context).edit()
            .putLong(KEY_LAST_UPDATE_CHECK, System.currentTimeMillis())
            .apply()
    }

    /** Borra los temporales del intento [attemptId] (si siguen registrados). */
    private fun cleanupAttemptFiles(attemptId: Long) {
        attemptFiles.remove(attemptId)?.let { files ->
            files.partFile.delete()
            files.finalFile.delete()
        }
    }

    /**
     * Borra los archivos de updates/ salvo [keepPath] (si existe). Con
     * [keepPath] nulo se usa al volver a la app sin pendiente ni operación
     * activa para retirar APKs huérfanos.
     */
    private fun cleanUpdatesDir(updatesDir: File, keepPath: String?) {
        val keepFile = keepPath?.let { File(it) }
        updatesDir.listFiles()?.forEach { child ->
            if (keepFile != null && child.absolutePath == keepFile.absolutePath) return@forEach
            if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
    }

    private fun notifyPendingProblem(
        context: Context,
        state: ManualUpdateState,
        messageRes: Int
    ) {
        try {
            Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
        }
        if (activeOp == OperationKind.NONE &&
            manualState is ManualUpdateState.Idle &&
            dailyPromptInfo == null
        ) {
            manualState = state
            // El aviso transitorio no se puede reemplazar desde fuera: los
            // clics se ignoran mientras el estado no sea Idle.
            scope.launch {
                delay(FEEDBACK_DISPLAY_MS)
                manualState = ManualUpdateState.Idle
            }
        }
    }

    private fun installedVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
        } catch (_: Exception) {
            "0.0.0"
        }
    }

    private fun openUnknownSourcesSettings(context: Context): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchPackageInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

/** Escala máxima que aplica boundedSp al mensaje de error del cartel diario. */
private const val ErrorTextMaxScale = 1.1f

/**
 * Mayor tamaño base (entre 14f y 9f, en pasos de 0,5f) con el que [text],
 * pintado con boundedSp([ErrorTextMaxScale]) en Poppins SemiBold y sin
 * separación extra, cabe en 2 líneas sin recorte al ancho interior real
 * [availableWidthDp]. Mide el salto de línea REAL con TextMeasurer (no una
 * estimación por carácter): un texto puede envolver en 3 líneas aunque su
 * ancho total quepa en 2. Devuelve el tamaño base para usar con boundedSp.
 */
private fun fittedTwoLineErrorBase(
    measurer: TextMeasurer,
    density: Density,
    fontScale: Float,
    text: String,
    availableWidthDp: Float
): Float {
    val effectiveScale = fontScale
        .coerceAtLeast(0.85f)
        .coerceAtMost(ErrorTextMaxScale)
    val maxWidthPx = with(density) {
        availableWidthDp.coerceAtLeast(1f).dp.roundToPx()
    }.coerceAtLeast(1)
    // Se mide con fontScale = 1 y el tamaño ya renderizado en sp para que el
    // layout use exactamente los píxeles que pintará boundedSp.
    val measureDensity = Density(density.density, fontScale = 1f)
    val baseStyle = TextStyle(
        fontFamily = PoppinsFontFamily,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp
    )
    val annotated = AnnotatedString(text)
    var base = 14f
    while (base >= 9f) {
        val layout = measurer.measure(
            text = annotated,
            style = baseStyle.copy(fontSize = (base * effectiveScale).sp),
            maxLines = 2,
            constraints = Constraints(maxWidth = maxWidthPx),
            density = measureDensity
        )
        if (!layout.hasVisualOverflow && layout.lineCount <= 2) return base
        base -= 0.5f
    }
    return 9f
}

/** [fittedTwoLineErrorBase] recordado por texto/ancho/letra/densidad: cero trabajo por frame. */
@Composable
private fun rememberTwoLineErrorBase(
    measurer: TextMeasurer,
    text: String,
    innerWidthDp: Float,
    fontScale: Float,
    density: Density
): Float = remember(text, innerWidthDp, fontScale, density) {
    fittedTwoLineErrorBase(
        measurer = measurer,
        density = density,
        fontScale = fontScale,
        text = text,
        availableWidthDp = innerWidthDp
    )
}

/**
 * Cartel de cristal que aparece cuando la revisión automática diaria encuentra
 * una versión nueva: muestra número de versión, resumen de mejoras y los
 * botones "Actualizar ahora" y "Más tarde".
 */
@Composable
fun UpdatePromptDialog(info: UpdateInfo) {
    val colors = appColors
    val context = LocalContext.current
    val downloadProgress = AppUpdater.dialogDownloadProgress
    val error = AppUpdater.dialogError
    val hasError = error != null
    val isDownloading = downloadProgress != null
    val fontScale = LocalDensity.current.fontScale
    val maxTextScale = 1.15f

    val footerState = when {
        hasError -> DialogFooterState.ErrorState(error ?: UpdateError.OFFLINE)
        isDownloading -> DialogFooterState.Downloading(downloadProgress ?: 0)
        else -> DialogFooterState.Buttons
    }

    Dialog(
        onDismissRequest = {
            if (!isDownloading) AppUpdater.dismissDailyPrompt(context)
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Fondo que captura los toques fuera del cartel: cierra solo si
            // no hay descarga en curso y sin añadir nodo accesible.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isDownloading) {
                        detectTapGestures {
                            if (!isDownloading) AppUpdater.dismissDailyPrompt(context)
                        }
                    }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth()
                ) {
                    val innerWidthDp = (maxWidth.value - 44f).coerceAtLeast(40f)
                    val dialogMaxHeight = maxHeight
                    val density = LocalDensity.current
                    val measurer = rememberTextMeasurer()
                    val titleText = stringResource(R.string.update_dialog_title)
                    val titleBase = fittedSingleLineBase(
                        base = 18f,
                        maxFontScale = maxTextScale,
                        fontScale = fontScale,
                        textLength = titleText.length,
                        availableWidthDp = innerWidthDp,
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    val versionText = stringResource(
                        R.string.update_dialog_version,
                        info.versionName
                    )
                    val versionBase = fittedSingleLineBase(
                        base = 13f,
                        maxFontScale = maxTextScale,
                        fontScale = fontScale,
                        textLength = versionText.length,
                        availableWidthDp = (innerWidthDp - 24f).coerceAtLeast(1f),
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    val laterText = stringResource(R.string.update_dialog_later)
                    val nowText = stringResource(R.string.update_dialog_now)
                    val cancelText = stringResource(R.string.update_dialog_cancel)
                    val offlineErrorText = stringResource(R.string.update_card_offline)
                    val downloadErrorText = stringResource(R.string.update_card_download_failed)
                    val verifyErrorText = stringResource(R.string.update_card_verify_failed)
                    val installErrorText = stringResource(R.string.update_card_install_failed)
                    val buttonTextWidthDp = ((innerWidthDp - 12f) / 2f - 16f).coerceAtLeast(40f)
                    // Botones con hasta 2 líneas: el piso de 11sp solo aplica
                    // si la palabra más larga cabe; en anchos extremos el
                    // autoajuste baja lo justo para no recortar.
                    fun multiLineButtonBase(text: String, textWidthDp: Float): Float {
                        val longestWord = text.split(' ')
                            .maxOfOrNull { it.length }
                            ?.coerceAtLeast(1) ?: 1
                        val wordFitBase = fittedSingleLineBase(
                            base = 13f,
                            maxFontScale = maxTextScale,
                            fontScale = fontScale,
                            textLength = longestWord,
                            availableWidthDp = textWidthDp,
                            inheritedLetterSpacing = false,
                            minBase = 1f
                        )
                        return fittedSingleLineBase(
                            base = 13f,
                            maxFontScale = maxTextScale,
                            fontScale = fontScale,
                            textLength = text.length,
                            availableWidthDp = textWidthDp,
                            inheritedLetterSpacing = false,
                            minBase = minOf(11f, wordFitBase)
                        )
                    }
                    val laterBase = multiLineButtonBase(laterText, buttonTextWidthDp)
                    val nowBase = multiLineButtonBase(nowText, buttonTextWidthDp)
                    val cancelBase = fittedSingleLineBase(
                        base = 13f,
                        maxFontScale = maxTextScale,
                        fontScale = fontScale,
                        textLength = cancelText.length,
                        availableWidthDp = (innerWidthDp - 16f).coerceAtLeast(1f),
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )

                    // Reserva dinámica del cromo (título, chip, divisores y el
                    // pie más alto posible) según letra y ancho reales. Si el
                    // alto útil no deja al menos 24dp para las notas, TODO el
                    // cartel se vuelve desplazable para que botones y Cancelar
                    // siempre sean alcanzables; si sobra, solo las notas ruedan.
                    val effectiveScale = fontScale
                        .coerceAtLeast(0.85f)
                        .coerceAtMost(maxTextScale)
                    val titleRendered = titleBase * effectiveScale
                    val versionRendered = versionBase * effectiveScale
                    val nowRendered = nowBase * effectiveScale
                    val laterRendered = laterBase * effectiveScale
                    val cancelRendered = cancelBase * effectiveScale
                    // Error a 2 líneas: tamaño base máximo que cabe sin recorte
                    // en el ancho interior real, medido con TextMeasurer y
                    // recordado por texto/ancho/letra (cero trabajo por frame).
                    // La reserva usa el mayor tamaño renderizado entre los 4
                    // mensajes posibles, con el mismo tope de escala que el Text.
                    val offlineErrorBase = rememberTwoLineErrorBase(
                        measurer, offlineErrorText, innerWidthDp, fontScale, density
                    )
                    val downloadErrorBase = rememberTwoLineErrorBase(
                        measurer, downloadErrorText, innerWidthDp, fontScale, density
                    )
                    val verifyErrorBase = rememberTwoLineErrorBase(
                        measurer, verifyErrorText, innerWidthDp, fontScale, density
                    )
                    val installErrorBase = rememberTwoLineErrorBase(
                        measurer, installErrorText, innerWidthDp, fontScale, density
                    )
                    val errorRendered = maxOf(
                        offlineErrorBase, downloadErrorBase, verifyErrorBase, installErrorBase
                    ) * fontScale
                        .coerceAtLeast(0.85f)
                        .coerceAtMost(ErrorTextMaxScale)
                    val reserveProgressText =
                        stringResource(R.string.update_card_downloading, 100)
                    val reserveProgressBase = fittedSingleLineBase(
                        base = 14f,
                        maxFontScale = maxTextScale,
                        fontScale = fontScale,
                        textLength = reserveProgressText.length,
                        availableWidthDp = innerWidthDp,
                        inheritedLetterSpacing = false,
                        minBase = 5f
                    )
                    val progressRendered = reserveProgressBase * effectiveScale
                    val buttonsHeight = maxOf(
                        48f,
                        2f * 1.4f * maxOf(nowRendered, laterRendered) + 22f
                    )
                    val cancelHeight = maxOf(48f, 1.4f * cancelRendered + 22f)
                    val downloadingHeight =
                        1.4f * progressRendered + 12f + 8f + cancelHeight
                    val errorHeight = 2f * 1.4f * errorRendered + 20f
                    val footerReserve = maxOf(buttonsHeight, downloadingHeight, errorHeight)
                    val chromeReserve = 122f +
                        1.4f * titleRendered +
                        1.4f * versionRendered +
                        footerReserve
                    val wholeScroll = dialogMaxHeight.value < chromeReserve + 24f
                    val notesMaxHeight =
                        (dialogMaxHeight.value - chromeReserve).coerceAtLeast(24f).dp

                    val cardScrollState = rememberScrollState()
                    val cardModifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = dialogMaxHeight)
                        .glassRaised(colors, RoundedCornerShape(32.dp), elevation = 16.dp)
                        // Los toques dentro del cartel nunca cierran el diálogo.
                        .pointerInput(Unit) { detectTapGestures { } }
                        .then(
                            if (wholeScroll) Modifier.verticalScroll(cardScrollState)
                            else Modifier
                        )
                        .padding(horizontal = 22.dp, vertical = 20.dp)

                    Column(
                        modifier = cardModifier,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = titleText,
                            fontSize = titleBase.boundedSp(maxTextScale),
                            letterSpacing = 0.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(8.dp))

                        Box(
                            modifier = Modifier
                                .background(
                                    colors.accent.copy(alpha = 0.12f),
                                    RoundedCornerShape(16.dp)
                                )
                                .border(
                                    1.dp,
                                    colors.accent.copy(alpha = 0.30f),
                                    RoundedCornerShape(16.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = versionText,
                                fontSize = versionBase.boundedSp(maxTextScale),
                                letterSpacing = 0.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.accent,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider(color = colors.divider)
                        Spacer(Modifier.height(12.dp))

                        val notesModifier = if (wholeScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = notesMaxHeight)
                                .verticalScroll(rememberScrollState())
                        }
                        Text(
                            text = info.notes,
                            fontSize = 13f.boundedSp(maxTextScale),
                            lineHeight = 18f.boundedSp(maxTextScale),
                            letterSpacing = 0.sp,
                            color = colors.muted,
                            textAlign = TextAlign.Start,
                            modifier = notesModifier
                        )

                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider(color = colors.divider)
                        Spacer(Modifier.height(14.dp))

                        AnimatedContent(
                            targetState = footerState,
                            transitionSpec = {
                                (fadeIn(tween(180)) +
                                    slideInVertically(MotionSpringIntOffset) { it / 3 } +
                                    scaleIn(PopSpring, initialScale = 0.85f)) togetherWith
                                    (fadeOut(tween(140)) +
                                        scaleOut(targetScale = 0.92f, animationSpec = tween(140)))
                            },
                            contentKey = { state ->
                                when (state) {
                                    DialogFooterState.Buttons -> "buttons"
                                    is DialogFooterState.Downloading -> "downloading"
                                    is DialogFooterState.ErrorState -> "error_${state.error.name}"
                                }
                            },
                            label = "UpdateDialogFooter"
                        ) { state ->
                            when (state) {
                                is DialogFooterState.ErrorState -> {
                                    val errorTextRes = when (state.error) {
                                        UpdateError.DOWNLOAD -> R.string.update_card_download_failed
                                        UpdateError.VERIFY -> R.string.update_card_verify_failed
                                        UpdateError.INSTALL -> R.string.update_card_install_failed
                                        UpdateError.OFFLINE -> R.string.update_card_offline
                                    }
                                    val errorText = stringResource(errorTextRes)
                                    val errorBase = when (state.error) {
                                        UpdateError.DOWNLOAD -> downloadErrorBase
                                        UpdateError.VERIFY -> verifyErrorBase
                                        UpdateError.INSTALL -> installErrorBase
                                        UpdateError.OFFLINE -> offlineErrorBase
                                    }
                                    Text(
                                        text = errorText,
                                        fontSize = errorBase.boundedSp(ErrorTextMaxScale),
                                        letterSpacing = 0.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.error,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 10.dp)
                                    )
                                }
                                is DialogFooterState.Downloading -> {
                                    val progressText = stringResource(
                                        R.string.update_card_downloading,
                                        state.progress
                                    )
                                    val progressBase = fittedSingleLineBase(
                                        base = 14f,
                                        maxFontScale = maxTextScale,
                                        fontScale = fontScale,
                                        textLength = progressText.length,
                                        availableWidthDp = innerWidthDp,
                                        inheritedLetterSpacing = false,
                                        minBase = 5f
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = progressText,
                                            fontSize = progressBase.boundedSp(maxTextScale),
                                            letterSpacing = 0.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.accent,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 6.dp)
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .pulseClick(
                                                    pressedScale = 0.96f,
                                                    role = Role.Button
                                                ) {
                                                    AppUpdater.cancelDialogDownload(context)
                                                }
                                                .glassInset(colors, RoundedCornerShape(20.dp))
                                                .heightIn(min = 48.dp)
                                                .padding(horizontal = 8.dp, vertical = 11.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = cancelText,
                                                fontSize = cancelBase.boundedSp(maxTextScale),
                                                letterSpacing = 0.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.muted,
                                                textAlign = TextAlign.Center,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                                DialogFooterState.Buttons -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .pulseClick(
                                                    pressedScale = 0.96f,
                                                    role = Role.Button
                                                ) {
                                                    AppUpdater.dismissDailyPrompt(context)
                                                }
                                                .glassInset(colors, RoundedCornerShape(20.dp))
                                                .heightIn(min = 48.dp)
                                                .padding(horizontal = 8.dp, vertical = 11.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = laterText,
                                                fontSize = laterBase.boundedSp(maxTextScale),
                                                letterSpacing = 0.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.muted,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                softWrap = true
                                            )
                                        }

                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .pulseClick(
                                                    pressedScale = 0.96f,
                                                    role = Role.Button
                                                ) {
                                                    AppUpdater.startDialogUpdate(context)
                                                }
                                                .glassRaised(
                                                    colors,
                                                    RoundedCornerShape(20.dp),
                                                    elevation = 6.dp
                                                )
                                                .heightIn(min = 48.dp)
                                                .padding(horizontal = 8.dp, vertical = 11.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = nowText,
                                                fontSize = nowBase.boundedSp(maxTextScale),
                                                letterSpacing = 0.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.accent,
                                                textAlign = TextAlign.Center,
                                                maxLines = 2,
                                                softWrap = true
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Estado del pie del cartel diario, con sus datos para conservarlos al animar. */
private sealed interface DialogFooterState {
    data object Buttons : DialogFooterState
    data class Downloading(val progress: Int) : DialogFooterState
    data class ErrorState(val error: UpdateError) : DialogFooterState
}
