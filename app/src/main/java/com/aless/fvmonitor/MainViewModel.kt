package com.aless.fvmonitor

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MegaVoltageCalibration(val v24: Float, val g1: Float, val g2: Float, val g3: Float) {
    fun wireValues(): String = listOf(v24, g1, g2, g3).joinToString(";") {
        String.format(Locale.US, "%.5f", it)
    }

    companion object {
        fun parse(
            v24: String?, g1: String?, g2: String?, g3: String?,
            fromTelemetry: Boolean = false
        ): MegaVoltageCalibration? {
            val values = listOf(v24, g1, g2, g3).map {
                it?.trim()?.replace(',', '.')?.toFloatOrNull() ?: return null
            }
            val range = if (fromTelemetry) 0.5f..1.5f else 0.50001f..1.49999f
            if (values.any { it !in range }) return null
            return MegaVoltageCalibration(values[0], values[1], values[2], values[3])
        }
    }
}

class MainViewModel(context: Context) : ViewModel() {

    private val prefs = context.getSharedPreferences("fv_monitor_prefs", Context.MODE_PRIVATE)

    private val _host = MutableStateFlow(prefs.getString("ip_host", "192.168.10.222") ?: "192.168.10.222")
    val host: StateFlow<String> = _host.asStateFlow()

    private val _port = MutableStateFlow(prefs.getInt("ip_port", 8888))
    val port: StateFlow<Int> = _port.asStateFlow()

    private val legacyCalV24 = prefs.getFloat("cal_v24", 1.0f)
    private val legacyCalG1 = prefs.getFloat("cal_g1", 1.0f)
    private val legacyCalG2 = prefs.getFloat("cal_g2", 1.0f)
    private val legacyCalG3 = prefs.getFloat("cal_g3", 1.0f)

    private val _megaCalibration = MutableStateFlow<MegaVoltageCalibration?>(null)
    val megaCalibration: StateFlow<MegaVoltageCalibration?> = _megaCalibration.asStateFlow()

    private val _calibrationSaveMessage = MutableStateFlow("")
    val calibrationSaveMessage: StateFlow<String> = _calibrationSaveMessage.asStateFlow()

    private val _isSavingCalibration = MutableStateFlow(false)
    val isSavingCalibration: StateFlow<Boolean> = _isSavingCalibration.asStateFlow()

    private data class CalibrationRequest(val expectedAck: String, val response: CompletableDeferred<Boolean>)

    @Volatile
    private var calibrationRequest: CalibrationRequest? = null

    private val _telemetry = MutableStateFlow(TelemetryData())
    val telemetry: StateFlow<TelemetryData> = _telemetry.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _otaStatus = MutableStateFlow("")
    val otaStatus: StateFlow<String> = _otaStatus.asStateFlow()

    private val _otaProgress = MutableStateFlow(-1)
    val otaProgress: StateFlow<Int> = _otaProgress.asStateFlow()

    private val _isUploading = MutableStateFlow(false)
    val isUploading: StateFlow<Boolean> = _isUploading.asStateFlow()


    private var tcpService: TcpService? = null

    fun bindTcpService(service: TcpService) {
        tcpService = service
        tcpService?.onLineReceived = { line ->
            processRawChunk(line)
        }
        tcpService?.onConnectionStateChanged = { connected, msg ->
            if (!connected) {
                _megaCalibration.value = null
                calibrationRequest?.response?.complete(false)
            }
            _isConnected.value = connected
            addLog(msg)
        }
        addLog("Service collegato. Avvio connessione...")
        connect()
    }

    fun updateConnectionSettings(newHost: String, newPort: Int) {
        prefs.edit()
            .putString("ip_host", newHost)
            .putInt("ip_port", newPort)
            .apply()

        _host.value = newHost
        _port.value = newPort
        connect()
    }

    fun clearCalibrationSaveMessage() {
        _calibrationSaveMessage.value = ""
    }

    fun saveMegaCalibration(values: MegaVoltageCalibration) {
        if (_isSavingCalibration.value) return
        val service = tcpService
        if (service == null || !_isConnected.value || _megaCalibration.value == null ||
            _isUploading.value) {
            _calibrationSaveMessage.value = "Collega il Mega con firmware v9 o successivo."
            return
        }

        val fields = values.wireValues()
        val request = CalibrationRequest("ACK;CAL:ALL=$fields", CompletableDeferred())
        calibrationRequest = request
        _isSavingCalibration.value = true
        _calibrationSaveMessage.value = "In attesa della conferma del Mega…"
        viewModelScope.launch {
            try {
                service.sendCommand("CAL:ALL=$fields")
                _calibrationSaveMessage.value = when (withTimeoutOrNull(12_000) { request.response.await() }) {
                    true -> "Taratura salvata in EEPROM."
                    false -> "Salvataggio interrotto o rifiutato dal Mega."
                    null -> "Conferma assente. Controlla i valori in TEL prima di riprovare."
                }
                addLog(_calibrationSaveMessage.value)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _calibrationSaveMessage.value = "Invio della taratura non riuscito."
            } finally {
                calibrationRequest = null
                _isSavingCalibration.value = false
            }
        }
    }

    fun connect() {
        _megaCalibration.value = null
        _isConnected.value = false
        if (tcpService != null) {
            tcpService?.startConnection(_host.value, _port.value)
        } else {
            addLog("Attesa binding del servizio...")
        }
    }

    fun sendCommand(cmd: String) {
        if (tcpService != null && _isConnected.value) {
            tcpService?.sendCommand(cmd)
            addLog("TX CMD: $cmd")
        } else {
            addLog("Impossibile inviare '$cmd': Non connesso")
        }
    }

    fun uploadFirmware(hexText: String) {
        val service = tcpService
        if (service == null || !_isConnected.value) {
            _otaStatus.value = "Collega prima l'app al DT06."
            return
        }
        if (_isUploading.value) return
        _isUploading.value = true
        _otaProgress.value = 0
        _otaStatus.value = "Preparazione aggiornamento…"
        viewModelScope.launch {
            try {
                service.uploadFirmware(hexText) { percent, message ->
                    _otaProgress.value = percent
                    _otaStatus.value = message
                }
                addLog("Aggiornamento firmware completato")
            } catch (e: Exception) {
                _otaProgress.value = -1
                _otaStatus.value = e.message ?: "Aggiornamento non riuscito."
                addLog("OTA: ${e.message}")
            } finally {
                _isUploading.value = false
            }
        }
    }

    private fun processRawChunk(line: String) {
        try {
            val commandResponse = line.trim()
            val request = calibrationRequest
            if (request != null && commandResponse == request.expectedAck) {
                request.response.complete(true)
            } else if (commandResponse == "ERR;CAL:ALL") {
                request?.response?.complete(false)
            } else if (line.contains("TEL;")) {
                val cleanStr = line.substring(line.indexOf("TEL;"))
                parseTelemetry(cleanStr)
                _isConnected.value = true
            } else if (line.contains("EVENTO;")) {
                addLog("EVENTO: ${line.substring(line.indexOf("EVENTO;"))}")
            } else if (line.contains("ACK") || line.contains("OK") || line.contains("ERR")) {
                addLog("RISPOSTA: $line")
            }
        } catch (e: Exception) {
            addLog("Err Proc Chunk: ${e.message}")
        }
    }

    private fun parseTelemetry(line: String) {
        try {
            val map = mutableMapOf<String, String>()
            val mainTokens = line.removePrefix("TEL;").split(";")

            for (token in mainTokens) {
                if (token.contains("=") && (token.startsWith("G1") || token.startsWith("G2") || token.startsWith("G3"))) {
                    val groupPrefix = token.take(2)
                    val subTokens = token.substring(3).split("_")
                    for (sub in subTokens) {
                        val kv = sub.split("=")
                        if (kv.size == 2) {
                            map["${groupPrefix}_${kv[0].trim()}"] = kv[1].trim()
                        }
                    }
                } else {
                    val kv = token.split("=")
                    if (kv.size == 2) {
                        map[kv[0].trim()] = kv[1].trim()
                    }
                }
            }

            fun parseV(key: String, factor: Float): Float {
                val valRaw = map[key]?.toFloatOrNull() ?: 0f
                return if (valRaw > 0.5f) valRaw * factor else 0f
            }

            val usesMegaCalibration = (map["fw"]?.toIntOrNull() ?: 0) >= 9
            val v24Val = parseV("V24", if (usesMegaCalibration) 1f else legacyCalV24)

            val g1 = GroupData(
                id = 1,
                vLow = parseV("G1_Vb", if (usesMegaCalibration) 1f else legacyCalG1),
                bus24 = v24Val,
                prot = map["G1_pr"] ?: map["G1_prot"] ?: "OK",
                trig = map["G1_tr"] ?: map["G1_trig"] ?: map["G1_cause"] ?: "-",
                mos = map["G1_m"] ?: map["G1_mos"] ?: "ON"
            )

            val g2 = GroupData(
                id = 2,
                vLow = parseV("G2_Vb", if (usesMegaCalibration) 1f else legacyCalG2),
                bus24 = v24Val,
                prot = map["G2_pr"] ?: map["G2_prot"] ?: "OK",
                trig = map["G2_tr"] ?: map["G2_trig"] ?: map["G2_cause"] ?: "-",
                mos = map["G2_m"] ?: map["G2_mos"] ?: "ON"
            )

            val g3 = GroupData(
                id = 3,
                vLow = parseV("G3_Vb", if (usesMegaCalibration) 1f else legacyCalG3),
                bus24 = v24Val,
                prot = map["G3_pr"] ?: map["G3_prot"] ?: "OK",
                trig = map["G3_tr"] ?: map["G3_trig"] ?: map["G3_cause"] ?: "-",
                mos = map["G3_m"] ?: map["G3_mos"] ?: "ON"
            )

            _telemetry.value = TelemetryData(
                uptimeStr = map["uptime"] ?: "0d 0h 0m 0s",
                wifiRssi = map["rssi"]?.toIntOrNull() ?: 0,
                timestampMs = map["ms"]?.toLongOrNull() ?: 0L,
                state = map["stato"] ?: "SCONOSCIUTO",
                lastEvent = map["last_evt"] ?: "OK",
                v24Raw = v24Val,
                // Il firmware usa positivo=carica; la UI mostra positivo=scarica.
                iBattTotal = -(map["IbatTot"]?.toFloatOrNull() ?: 0f),
                iPv = map["IPv"]?.toFloatOrNull() ?: 0f,
                pPv = map["PFV"]?.toFloatOrNull() ?: 0f,
                pAc = map["PAC_stim"]?.toFloatOrNull() ?: 0f,
                pAcMem = map["PAC_mem"]?.toFloatOrNull() ?: 0f,
                eKWh = map["EkWh"]?.toFloatOrNull() ?: 0f,
                socPercent = map["SOC"]?.toIntOrNull()?.coerceIn(0, 100)
                    ?: _telemetry.value.socPercent,
                socWarning = map["SOCwarn"] == "1",
                lastCycleAh = if (map["AhCicloValido"] == "1") map["AhCiclo"]?.toFloatOrNull() else null,
                currentCycleAh = map["AhCicloCorrente"]?.toFloatOrNull(),
                capacityCycleInProgress = map["AhCicloInCorso"] == "1",
                simulationMode = map["sim"] == "1",
                releSpring = map["rele_spring"] ?: map["spring"] ?: "OFF",
                groups = listOf(g1, g2, g3),
                rawTel = line,
                loadControlMode = map["modo_carico"]
            )
            _megaCalibration.value = if (usesMegaCalibration) {
                MegaVoltageCalibration.parse(
                    map["calV24"], map["calG1"], map["calG2"], map["calG3"], fromTelemetry = true
                )
            } else {
                null
            }

        } catch (e: Exception) {
            addLog("Err Parsing: ${e.message}")
        }
    }

    fun addLog(msg: String) {
        val timeSec = (System.currentTimeMillis() % 100000) / 1000
        _logs.value = (listOf("${timeSec}s: $msg") + _logs.value).take(50)
    }
}

class MainViewModelFactory(private val context: Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return MainViewModel(context) as T
    }
}
