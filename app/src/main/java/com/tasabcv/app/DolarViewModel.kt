package com.tasabcv.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

sealed class SingleRateState {
    data object Loading : SingleRateState()

    data class Loaded(
        val rate: DolarRate,
        val isFromCache: Boolean,
        val isStale: Boolean = false
    ) : SingleRateState()

    data class Empty(val errorMessage: String) : SingleRateState()
}

data class DolarUiState(
    val usdState: SingleRateState = SingleRateState.Loading,
    val eurState: SingleRateState = SingleRateState.Loading
)

class DolarViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = DolarRepository(application)

    private val _uiState = MutableStateFlow(DolarUiState())
    val uiState: StateFlow<DolarUiState> = _uiState.asStateFlow()

    /** True mientras hay una descarga de tasas vigentes en curso; independiente del estado mostrado. */
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private var hasLoadedOnce = false

    /** Generación de refresco: invalida búsquedas de histórico de refrescos anteriores. */
    private var refreshGeneration = 0L

    /** Búsqueda de tasa anterior en segundo plano por moneda (cancela/ignora las viejas). */
    private val previousJobs = mutableMapOf<String, Job>()

    /**
     * Primer abrir: muestra la caché al instante (sin pantalla vacía) y
     * refresca en background SOLO si la caché tiene más de 30 min o nunca hubo
     * fetch. Con caché reciente no se golpea la red: el BCV publica un valor
     * por día hábil, no tiene sentido re-descargar si abres la app a los 5 min.
     * Una marca futura (reloj corregido hacia atrás) se trata como vencida.
     */
    fun loadOnFirstOpen() {
        if (hasLoadedOnce) return
        hasLoadedOnce = true
        showCacheNow()
        val lastFetch = repository.getLastSuccessfulFetchMillis()
        val elapsed = System.currentTimeMillis() - lastFetch
        if (lastFetch == 0L || elapsed !in 0L until REVALIDATE_INTERVAL_MS) {
            refresh()
        }
    }

    /**
     * Llamado cuando la app vuelve a primer plano. Revalida la red solo si pasó
     * suficiente tiempo desde el último fetch exitoso (un valor por día hábil:
     * no tiene sentido consultar más seguido). Una marca futura se trata como
     * vencida. Máximo unas pocas consultas al día.
     */
    fun onAppResumed() {
        if (!hasLoadedOnce) return
        val lastFetch = repository.getLastSuccessfulFetchMillis()
        val elapsed = System.currentTimeMillis() - lastFetch
        if (lastFetch == 0L || elapsed !in 0L until REVALIDATE_INTERVAL_MS) {
            refresh()
        }
    }

    /**
     * Actualización por moneda e independiente: USD y EUR se piden en paralelo
     * y el estado de CADA una se publica en cuanto su tasa vigente termina
     * (sin esperar a la otra); `isRefreshing` sigue true hasta que ambas
     * vigentes terminan. El histórico del día anterior se busca después, en
     * segundo plano y con tope total corto, sin bloquear la UI; si hay un
     * refresco nuevo se cancelan las búsquedas viejas (job + generación).
     */
    fun refresh() {
        if (_isRefreshing.value) return
        _isRefreshing.value = true
        val generation = ++refreshGeneration
        previousJobs.values.forEach { it.cancel() }
        previousJobs.clear()

        viewModelScope.launch {
            val anyCurrentSuccess = AtomicBoolean(false)
            try {
                coroutineScope {
                    launch { fetchCurrentCurrency("USD", generation, anyCurrentSuccess) }
                    launch { fetchCurrentCurrency("EUR", generation, anyCurrentSuccess) }
                }
            } finally {
                _isRefreshing.value = false
                if (anyCurrentSuccess.get()) {
                    DolarWidgetProvider.refreshAll(getApplication())
                }
            }
        }
    }

    /** Descarga la tasa vigente de una moneda y publica su estado de inmediato. */
    private suspend fun fetchCurrentCurrency(
        currency: String,
        generation: Long,
        anyCurrentSuccess: AtomicBoolean
    ) {
        val result = try {
            withContext(Dispatchers.IO) { repository.fetchCurrentRate(currency) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            DolarResult.Error(
                getApplication<Application>().getString(R.string.repository_offline_error),
                repository.getCachedRate(currency)
            )
        }
        val newState = mapResultToState(result)
        _uiState.update { current ->
            if (currency == "USD") current.copy(usdState = newState)
            else current.copy(eurState = newState)
        }
        if (result is DolarResult.Success) {
            anyCurrentSuccess.set(true)
            val rate = result.rate
            // Si ya se reutilizó un previous válido de la misma fecha no hay
            // nada que buscar; si no, se busca en segundo plano sin bloquear.
            if (rate.previousPromedio == null) {
                launchPreviousSearch(currency, rate.fechaActualizacion, rate.promedio, generation)
            }
        }
    }

    /**
     * Busca el histórico del día anterior en segundo plano. Solo aplica el
     * resultado si la generación del refresco no cambió y la tasa/fecha sigue
     * siendo la misma que originó la búsqueda (nunca pisa una más nueva).
     * La búsqueda bloqueante recibe una comprobación cooperativa del Job para
     * detenerse entre intentos y no aceptar resultados si fue cancelada.
     */
    private fun launchPreviousSearch(
        currency: String,
        fecha: String,
        promedio: Double,
        generation: Long
    ) {
        previousJobs.remove(currency)?.cancel()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val previous = withContext(Dispatchers.IO) {
                    repository.fetchPreviousRate(currency, fecha) {
                        currentJob?.isActive == true
                    }
                } ?: return@launch
                if (generation != refreshGeneration) return@launch
                // applyPreviousIfCurrent valida bajo el candado que la tasa/fecha
                // vigente siga siendo la que originó la búsqueda.
                val updated = repository.applyPreviousIfCurrent(currency, fecha, promedio, previous)
                    ?: return@launch
                _uiState.update { current ->
                    val state = if (currency == "USD") current.usdState else current.eurState
                    if (state is SingleRateState.Loaded) {
                        val updatedRate =
                            state.rate.copy(previousPromedio = updated.previousPromedio)
                        if (currency == "USD") {
                            current.copy(usdState = state.copy(rate = updatedRate))
                        } else {
                            current.copy(eurState = state.copy(rate = updatedRate))
                        }
                    } else {
                        current
                    }
                }
            } finally {
                if (previousJobs[currency] === coroutineContext[Job]) {
                    previousJobs.remove(currency)
                }
            }
        }
        previousJobs[currency] = job
        job.start()
    }

    override fun onCleared() {
        previousJobs.values.forEach { it.cancel() }
        previousJobs.clear()
        super.onCleared()
    }

    /**
     * Pinta al instante la última tasa guardada (lectura SharedPreferences,
     * ~0 ms). Las monedas sin caché quedan en Loading (la descarga está en
     * curso); una caché inválida (sanity check) también se ignora.
     * La banda "Sin conexión" NO se muestra aquí: aún no sabemos si hay fallo;
     * aparece solo si el fetch en background termina en error.
     */
    private fun showCacheNow() {
        val cachedUsd = repository.getCachedRate("USD")
        val cachedEur = repository.getCachedRate("EUR")
        _uiState.value = DolarUiState(
            usdState = cachedUsd?.let { SingleRateState.Loaded(it, isFromCache = true) }
                ?: SingleRateState.Loading,
            eurState = cachedEur?.let { SingleRateState.Loaded(it, isFromCache = true) }
                ?: SingleRateState.Loading
        )
    }

    private companion object {
        /** Umbral de revalidación al volver a primer plano: 30 minutos. */
        const val REVALIDATE_INTERVAL_MS = 30L * 60L * 1000L
    }

    private fun mapResultToState(result: DolarResult): SingleRateState {
        return when (result) {
            is DolarResult.Success -> {
                SingleRateState.Loaded(
                    rate = result.rate,
                    isFromCache = false
                )
            }
            is DolarResult.Error -> {
                val cached = result.cachedRate
                if (cached != null) {
                    SingleRateState.Loaded(
                        rate = cached,
                        isFromCache = true,
                        isStale = true
                    )
                } else {
                    SingleRateState.Empty(result.errorMessage)
                }
            }
        }
    }
}
