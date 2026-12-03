package com.lpr.fieldconfig.data.discovery

import android.content.Context
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.domain.CapabilitySet
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.ValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LanDiscoveryPhase {
    IDLE,
    SCANNING,
    FINISHED,
    ERROR,
}

data class LanDiscoveryUiState(
    val phase: LanDiscoveryPhase = LanDiscoveryPhase.IDLE,
    val scanned: Int = 0,
    val total: Int? = null,
    val candidates: List<DiscoveredCamera> = emptyList(),
    val warnings: List<String> = emptyList(),
    val error: String? = null,
)

data class LanAddResult(
    val added: Int,
    val skipped: Int,
)

interface LanDiscoveryController {
    val state: StateFlow<LanDiscoveryUiState>

    fun start()

    fun stop()

    suspend fun addToInventory(keys: Set<String>): LanAddResult

    fun dispose()
}

/** Owns one user-triggered scan; stop/cancel is bound to the screen lifecycle. */
class LanDiscoveryControllerImpl(
    context: Context,
    private val repository: DeviceRepository,
    private val service: LanDiscoveryService = LanDiscoveryService(context),
) : LanDiscoveryController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(LanDiscoveryUiState())
    override val state: StateFlow<LanDiscoveryUiState> = _state.asStateFlow()
    private var job: Job? = null

    override fun start() {
        if (job?.isActive == true) return
        _state.value = LanDiscoveryUiState(phase = LanDiscoveryPhase.SCANNING)
        job = scope.launch {
            try {
                service.discover { event ->
                    when (event) {
                        DiscoveryEvent.Started -> _state.update { it.copy(phase = LanDiscoveryPhase.SCANNING, error = null) }
                        is DiscoveryEvent.Progress -> _state.update { it.copy(scanned = event.scanned, total = event.total) }
                        is DiscoveryEvent.CandidateUpdated -> _state.update { state ->
                            state.copy(candidates = state.candidates.filterNot { it.key == event.camera.key } + event.camera)
                        }
                        is DiscoveryEvent.Warning -> _state.update { it.copy(warnings = it.warnings + event.message) }
                        is DiscoveryEvent.Finished -> _state.update { state ->
                            state.copy(
                                phase = LanDiscoveryPhase.FINISHED,
                                candidates = state.candidates.ifEmpty { event.summary.confirmed + event.summary.hints },
                                warnings = (state.warnings + event.summary.warnings).distinct(),
                            )
                        }
                    }
                }
            } catch (t: CancellationException) {
                // A user-initiated stop is not an error.
            } catch (t: Exception) {
                _state.update { it.copy(phase = LanDiscoveryPhase.ERROR, error = t.message ?: "搜索失败") }
            } finally {
                if (_state.value.phase == LanDiscoveryPhase.SCANNING) {
                    _state.update { it.copy(phase = LanDiscoveryPhase.FINISHED) }
                }
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        if (_state.value.phase == LanDiscoveryPhase.SCANNING) {
            _state.update { it.copy(phase = LanDiscoveryPhase.FINISHED) }
        }
    }

    override suspend fun addToInventory(keys: Set<String>): LanAddResult {
        val existing = repository.devices.first()
            .map { cameraKey(it.host, it.httpPort) }
            .toSet()
        val candidates = _state.value.candidates.filter { it.key in keys }
        var added = 0
        var skipped = 0
        for (camera in candidates) {
            val invalid = Validators.ipv4(camera.host) != ValidationResult.Valid ||
                Validators.port(camera.port) != ValidationResult.Valid ||
                camera.host.isBlank()
            if (invalid || camera.key in existing) {
                skipped++
                continue
            }
            val confirmed = camera.confidence == DiscoveryConfidence.CONFIRMED
            repository.save(
                Device(
                    name = camera.name?.takeIf { it.isNotBlank() } ?: "相机 ${camera.host}",
                    host = camera.host,
                    httpPort = camera.port,
                    serialNumber = camera.serial.orEmpty(),
                    status = if (confirmed) DeviceStatus.ONLINE else DeviceStatus.UNKNOWN,
                    capabilities = if (confirmed) CapabilitySet.verified(DeviceCapability.WEB_FALLBACK) else CapabilitySet(),
                    lastSeenAt = if (confirmed) System.currentTimeMillis() else null,
                    firmwareVersion = camera.firmware?.text,
                ),
            )
            added++
        }
        return LanAddResult(added, skipped)
    }

    override fun dispose() {
        stop()
        scope.cancel()
    }
}
