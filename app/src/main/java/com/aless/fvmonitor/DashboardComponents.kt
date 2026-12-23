package com.aless.fvmonitor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(viewModel: MainViewModel) {
    val telemetry by viewModel.telemetry.collectAsState()
    val isConnected by viewModel.isConnected.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val currentHost by viewModel.host.collectAsState()
    val currentPort by viewModel.port.collectAsState()

    val megaCalibration by viewModel.megaCalibration.collectAsState()
    val calibrationSaveMessage by viewModel.calibrationSaveMessage.collectAsState()
    val isSavingCalibration by viewModel.isSavingCalibration.collectAsState()
    val otaStatus by viewModel.otaStatus.collectAsState()
    val otaProgress by viewModel.otaProgress.collectAsState()
    val isUploading by viewModel.isUploading.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingFirmware by remember { mutableStateOf<String?>(null) }
    var fileError by remember { mutableStateOf<String?>(null) }
    val firmwarePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                pendingFirmware = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.US_ASCII)?.use { it.readText() }
                        ?: error("Non riesco a leggere il file selezionato.")
                }
                fileError = null
            } catch (e: Exception) {
                fileError = e.message ?: "Impossibile aprire il file."
            }
        }
    }

    var showSettingsDialog by remember { mutableStateOf(false) }

    if (showSettingsDialog) {
        SettingsDialog(
            initialHost = currentHost,
            initialPort = currentPort,
            megaCalibration = megaCalibration,
            calibrationSaveMessage = calibrationSaveMessage,
            isSavingCalibration = isSavingCalibration,
            canSaveCalibration = isConnected && !isUploading && megaCalibration != null,
            onDismiss = { showSettingsDialog = false },
            onSave = viewModel::saveMegaCalibration,
            onConnect = { host, port ->
                viewModel.updateConnectionSettings(host, port)
                showSettingsDialog = false
            }
        )
    }

    if (pendingFirmware != null) {
        AlertDialog(
            onDismissRequest = { if (!isUploading) pendingFirmware = null },
            title = { Text("Aggiornare il firmware?") },
            text = { Text("L'app invierà il file HEX alla scheda tramite il DT06. Durante la scrittura non interrompere l'alimentazione né la connessione. Seleziona il file .ino.mega.hex dello sketch, senza bootloader incluso.") },
            confirmButton = {
                TextButton(onClick = {
                    val hex = pendingFirmware
                    pendingFirmware = null
                    if (hex != null) viewModel.uploadFirmware(hex)
                }) { Text("Avvia aggiornamento") }
            },
            dismissButton = { TextButton(onClick = { pendingFirmware = null }) { Text("Annulla") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("FV Monitor", fontWeight = FontWeight.Bold) },
                actions = {
                    if (isConnected && telemetry.wifiRssi != 0) {
                        val rssiColor = when {
                            telemetry.wifiRssi > -70 -> Color(0xFF4CAF50)
                            telemetry.wifiRssi > -85 -> Color(0xFFFFC107)
                            else -> Color(0xFFF44336)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wifi,
                                contentDescription = "Segnale Wi-Fi",
                                tint = rssiColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "${telemetry.wifiRssi} dBm",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = rssiColor
                            )
                        }
                    }

                    Text(
                        text = if (isConnected) "ONLINE" else "OFFLINE",
                        color = if (isConnected) Color(0xFF4CAF50) else Color(0xFFF44336),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    IconButton(onClick = {
                        viewModel.clearCalibrationSaveMessage()
                        showSettingsDialog = true
                    }) {
                        Icon(Icons.Default.Settings, contentDescription = "Impostazioni")
                    }
                    IconButton(onClick = { viewModel.connect() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Riconnetti")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LastEventBanner(
                lastEvent = telemetry.lastEvent,
                isConnected = isConnected,
                onClearClick = { viewModel.sendCommand("CLEAR_EVT") }
            )

            StateHeaderCard(telemetry)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Bus 24V", "%.2f V".format(telemetry.v24Effective), Modifier.weight(1f), Color(0xFF2196F3))
                MetricCard("Solare FV", "%.1f W".format(telemetry.pPv), Modifier.weight(1f), Color(0xFFFFC107), "%.1f A".format(telemetry.iPv))
                MetricCard("Carico AC", "%.1f W".format(telemetry.pAc), Modifier.weight(1f), Color(0xFFFF5722), "Mem: %.0fW".format(telemetry.pAcMem))
            }

            BatteryTotalCard(
                iBattTotal = telemetry.iBattTotal,
                socPercent = telemetry.socPercent,
                socWarning = telemetry.socWarning,
                ocvVoltage = telemetry.estimatedOcv,
                lastCycleAh = telemetry.lastCycleAh,
                currentCycleAh = telemetry.currentCycleAh,
                capacityCycleInProgress = telemetry.capacityCycleInProgress
            )

            RawTelemetryCard(telemetry.rawTel, telemetry.iBattTotal)

            Text("Controllo Carico e Comandi", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            CommandControlCard(
                releSpringState = telemetry.releSpring,
                loadControlMode = telemetry.loadControlMode,
                isConnected = isConnected,
                onSendCommand = { cmd -> viewModel.sendCommand(cmd) }
            )

            Text("Gruppi Batterie (Dettaglio Bassa/Alta)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                telemetry.groups.forEach { group ->
                    GroupCard(group, modifier = Modifier.weight(1f))
                }
            }

            Text("Registro Eventi ($currentHost:$currentPort)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Gray)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Black)
            ) {
                LazyColumn(modifier = Modifier.padding(8.dp)) {
                    itemsIndexed(logs, key = { index, _ -> index }) { _, log ->
                        Text(
                            text = log,
                            color = getLogColor(log),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp
                        )
                    }
                }
            }

            SimulationControlCard(
                simulationMode = telemetry.simulationMode,
                isConnected = isConnected,
                onStart = { v24, iBatt, iPv ->
                    viewModel.sendCommand("SIM:ON;V24=$v24;IBAT=$iBatt;IPV=$iPv")
                },
                onApply = { v24, iBatt, iPv ->
                    viewModel.sendCommand("SIM:SET;V24=$v24;IBAT=$iBatt;IPV=$iPv")
                },
                onStop = { viewModel.sendCommand("SIM:OFF") }
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Aggiornamento firmware remoto", fontWeight = FontWeight.Bold)
                    Text("Invio tramite DT06 e bootloader su Serial3. Scegli il file HEX dello sketch.", fontSize = 12.sp, color = Color.Gray)
                    OutlinedButton(onClick = { firmwarePicker.launch(arrayOf("*/*")) }, enabled = !isUploading) {
                        Text("Scegli file HEX…")
                    }
                    if (fileError != null) Text(fileError!!, color = Color(0xFFF44336), fontSize = 12.sp)
                    if (otaStatus.isNotBlank()) {
                        if (otaProgress in 0..100 && isUploading) LinearProgressIndicator(
                            progress = otaProgress / 100f, modifier = Modifier.fillMaxWidth()
                        )
                        Text(otaStatus, fontSize = 12.sp, color = if (otaProgress < 0) Color(0xFFF44336) else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

private fun getLogColor(log: String): Color {
    return when {
        log.contains("PARSE OK") || log.contains("CONNESSO") -> Color(0xFF4CAF50)
        log.contains("EVENTO") -> Color(0xFFFFEB3B)
        log.contains("TX CMD") -> Color(0xFF64B5F6)
        log.contains("WARN") || log.contains("Err") || log.contains("Timeout") -> Color(0xFFF44336)
        else -> Color.White
    }
}

@Composable
fun SettingsDialog(
    initialHost: String,
    initialPort: Int,
    megaCalibration: MegaVoltageCalibration?,
    calibrationSaveMessage: String,
    isSavingCalibration: Boolean,
    canSaveCalibration: Boolean,
    onDismiss: () -> Unit,
    onSave: (MegaVoltageCalibration) -> Unit,
    onConnect: (String, Int) -> Unit
) {
    var hostText by remember { mutableStateOf(initialHost) }
    var portText by remember { mutableStateOf(initialPort.toString()) }
    var v24Edit by remember { mutableStateOf<String?>(null) }
    var g1Edit by remember { mutableStateOf<String?>(null) }
    var g2Edit by remember { mutableStateOf<String?>(null) }
    var g3Edit by remember { mutableStateOf<String?>(null) }
    val currentFields = megaCalibration?.wireValues()?.split(';').orEmpty()
    val v24Text = v24Edit ?: currentFields.getOrNull(0).orEmpty()
    val g1Text = g1Edit ?: currentFields.getOrNull(1).orEmpty()
    val g2Text = g2Edit ?: currentFields.getOrNull(2).orEmpty()
    val g3Text = g3Edit ?: currentFields.getOrNull(3).orEmpty()
    val values = MegaVoltageCalibration.parse(v24Text, g1Text, g2Text, g3Text)
    val port = portText.toIntOrNull()?.takeIf { it in 1..65535 }
    val editable = canSaveCalibration && !isSavingCalibration

    AlertDialog(
        onDismissRequest = { if (!isSavingCalibration) onDismiss() },
        title = { Text("Configurazione e taratura") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = hostText,
                    onValueChange = { hostText = it },
                    label = { Text("Indirizzo IP / Host") },
                    singleLine = true,
                    enabled = !isSavingCalibration
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it },
                    label = { Text("Porta TCP") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    enabled = !isSavingCalibration
                )
                TextButton(
                    onClick = { port?.let { onConnect(hostText.trim(), it) } },
                    enabled = !isSavingCalibration && hostText.isNotBlank() && port != null
                ) {
                    Text("Salva connessione")
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text("Coefficienti salvati nel Mega", fontWeight = FontWeight.Bold)
                if (megaCalibration == null) {
                    Text("Collega il Mega con firmware v9 o successivo per leggere e salvare la taratura.")
                }
                OutlinedTextField(
                    value = v24Text,
                    onValueChange = { v24Edit = it },
                    label = { Text("Coeff. Bus V24") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    enabled = editable
                )
                OutlinedTextField(
                    value = g1Text,
                    onValueChange = { g1Edit = it },
                    label = { Text("Coeff. G1 VLow") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    enabled = editable
                )
                OutlinedTextField(
                    value = g2Text,
                    onValueChange = { g2Edit = it },
                    label = { Text("Coeff. G2 VLow") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    enabled = editable
                )
                OutlinedTextField(
                    value = g3Text,
                    onValueChange = { g3Edit = it },
                    label = { Text("Coeff. G3 VLow") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    enabled = editable
                )
                if (editable && values == null) {
                    Text("Inserisci quattro coefficienti tra 0,50001 e 1,49999.")
                }
                if (calibrationSaveMessage.isNotEmpty()) Text(calibrationSaveMessage)
                CommandLegend()
            }
        },
        confirmButton = {
            Button(
                onClick = { values?.let(onSave) },
                enabled = editable && values != null
            ) {
                Text("Salva taratura")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSavingCalibration) {
                Text("Chiudi")
            }
        }
    )
}

@Composable
fun LastEventBanner(
    lastEvent: String,
    isConnected: Boolean,
    onClearClick: () -> Unit
) {
    val isFault = remember(lastEvent) {
        lastEvent.contains("ALLARME") || lastEvent.contains("PROTEZIONE") || lastEvent.contains("STACCO")
    }
    val bannerColor = if (isFault) Color(0xFFB71C1C) else Color(0xFF2E7D32)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bannerColor)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isFault) "⚠️ ANOMALIA REGISTRATA:" else "ℹ️ ULTIMO EVENTO:",
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.9f)
                )
                Text(
                    text = lastEvent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = Color.White
                )
            }

            if (isFault || lastEvent != "OK") {
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onClearClick,
                    enabled = isConnected,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.4f)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("CANCELLA", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SimulationControlCard(
    simulationMode: Boolean,
    isConnected: Boolean,
    onStart: (String, String, String) -> Unit,
    onApply: (String, String, String) -> Unit,
    onStop: () -> Unit
) {
    var v24 by remember { mutableStateOf("26.0") }
    var iBatt by remember { mutableStateOf("0.0") }
    var iPv by remember { mutableStateOf("0.0") }

    fun normalized(value: String): String? {
        val cleaned = value.trim().replace(',', '.')
        return if (cleaned.toFloatOrNull() != null) cleaned else null
    }

    val values = listOf(normalized(v24), normalized(iBatt), normalized(iPv))
    val valid = values.all { it != null }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (simulationMode) Color(0xFFE8F5E9) else Color(0xFFF1F3F4)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                if (simulationMode) "SIMULAZIONE ATTIVA" else "Simulazione firmware",
                fontWeight = FontWeight.Bold,
                color = if (simulationMode) Color(0xFF1B5E20) else Color(0xFF202124)
            )
            Text(
                "I batterie: positiva in carica, negativa in scarica. In simulazione i relè restano OFF; uscendo riprende il controllo normale.",
                fontSize = 12.sp,
                color = Color(0xFF30343B)
            )
            OutlinedTextField(
                value = v24,
                onValueChange = { v24 = it },
                label = { Text("V24 (V)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFF161616), unfocusedTextColor = Color(0xFF161616),
                    focusedLabelColor = Color(0xFF1565C0), unfocusedLabelColor = Color(0xFF424242),
                    focusedBorderColor = Color(0xFF1565C0), unfocusedBorderColor = Color(0xFF616161),
                    focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = iBatt,
                        onValueChange = { iBatt = it },
                        label = { Text("I batterie (A)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF161616), unfocusedTextColor = Color(0xFF161616),
                            focusedLabelColor = Color(0xFF1565C0), unfocusedLabelColor = Color(0xFF424242),
                            focusedBorderColor = Color(0xFF1565C0), unfocusedBorderColor = Color(0xFF616161),
                            focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = {
                        val value = normalized(iBatt)?.toFloatOrNull()
                        if (value != null && value != 0f) iBatt = (-value).toString()
                    }) { Text("± inverti segno", color = Color(0xFF0D47A1)) }
                }
                Column(modifier = Modifier.weight(1f)) {
                    OutlinedTextField(
                        value = iPv,
                        onValueChange = { iPv = it },
                        label = { Text("I FV (A)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF161616), unfocusedTextColor = Color(0xFF161616),
                            focusedLabelColor = Color(0xFF1565C0), unfocusedLabelColor = Color(0xFF424242),
                            focusedBorderColor = Color(0xFF1565C0), unfocusedBorderColor = Color(0xFF616161),
                            focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = {
                        val value = normalized(iPv)?.toFloatOrNull()
                        if (value != null && value != 0f) iPv = (-value).toString()
                    }) { Text("± inverti segno", color = Color(0xFF0D47A1)) }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (!simulationMode) {
                    Button(
                        onClick = {
                            onStart(values[0]!!, values[1]!!, values[2]!!)
                        },
                        enabled = isConnected && valid,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Avvia simulazione")
                    }
                } else {
                    Button(
                        onClick = {
                            onApply(values[0]!!, values[1]!!, values[2]!!)
                        },
                        enabled = isConnected && valid,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Aggiorna valori")
                    }
                    OutlinedButton(
                        onClick = onStop,
                        enabled = isConnected,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Esci")
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandLegend() {
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Nascondi legenda" else "Legenda comandi Mega")
    }
    if (expanded) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Taratura salvata nel Mega dal firmware v8", fontWeight = FontWeight.SemiBold)
            Text("Invia un comando per volta. Sostituisci il numero con il coefficiente che vuoi impostare.", fontSize = 12.sp)
            Text("CAL:V24=0.97653   Bus 24 V", fontSize = 12.sp)
            Text("CAL:G1=0.95407   Gruppo 1", fontSize = 12.sp)
            Text("CAL:G2=0.94806   Gruppo 2", fontSize = 12.sp)
            Text("CAL:G3=0.95674   Gruppo 3", fontSize = 12.sp)
            Text("TEL mostra i coefficienti in uso sul Mega.", fontSize = 12.sp)
            Text("REBOOT   Riavvia il Mega", fontSize = 12.sp)
            Text("CLEAR_EVT   Cancella l’ultimo evento", fontSize = 12.sp)
            Text("LOAD:ON / LOAD:OFF / LOAD:AUTO   Imposta il relè Spring", fontSize = 12.sp)
            Text("RESET_PROT   Riarma le protezioni batterie", fontSize = 12.sp)
            Text("SIM:ON / SIM:OFF   Attiva o termina la simulazione", fontSize = 12.sp)
            Text("SIM:SET;V24=26;IBAT=0;IPV=0   Imposta i valori simulati", fontSize = 12.sp)
            Text("RSSI=-60   Imposta il valore del segnale riportato in TEL", fontSize = 12.sp)
        }
    }
}

@Composable
fun CommandControlCard(
    releSpringState: String,
    loadControlMode: String?,
    isConnected: Boolean,
    onSendCommand: (String) -> Unit
) {
    var customCmdText by remember { mutableStateOf("") }
    val modeLabel = when (loadControlMode?.uppercase()) {
        "AUTO" -> "AUTO"
        "MAN_ON", "MAN_OFF" -> "MANUALE"
        else -> null
    }
    val springStatus = modeLabel?.let { "$it $releSpringState" } ?: releSpringState

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Relè Spring / Carico:", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    text = springStatus,
                    fontWeight = FontWeight.Bold,
                    color = if (releSpringState.contains("ON")) Color(0xFF4CAF50) else Color(0xFFF44336),
                    fontSize = 14.sp
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = { onSendCommand("LOAD:ON") },
                    enabled = isConnected,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF388E3C))
                ) {
                    Text("FORCE ON", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onSendCommand("LOAD:OFF") },
                    enabled = isConnected,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                ) {
                    Text("FORCE OFF", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onSendCommand("LOAD:AUTO") },
                    enabled = isConnected,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1976D2))
                ) {
                    Text("AUTO", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customCmdText,
                    onValueChange = { customCmdText = it },
                    label = { Text("Comando Mega") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        if (customCmdText.isNotBlank()) {
                            onSendCommand(customCmdText.trim())
                            customCmdText = ""
                        }
                    },
                    enabled = isConnected && customCmdText.isNotBlank()
                ) {
                    Text("Invia")
                }
            }
            CommandLegend()
        }
    }
}

@Composable
fun StateHeaderCard(t: TelemetryData) {
    val (formattedState, stateColor) = remember(t.state, t.pPv, t.iBattTotal, t.v24Effective) {
        val raw = t.state.trim().uppercase()
        val pBattScarica = if (t.iBattTotal > 0.2f) t.v24Effective * t.iBattTotal else 0f
        val pTotaleFornita = t.pPv + pBattScarica
        val quotaSolare = if (pTotaleFornita > 10f) (t.pPv / pTotaleFornita) else 0f

        val isMixedState = raw.contains("FV") && raw.contains("CARICO") && (raw.contains("BAT") || raw.contains("BATT"))
        val isInsufficientSolar = t.pPv < 20f || quotaSolare < 0.15f

        val label = when {
            isMixedState && isInsufficientSolar -> "SOLO BATTERIE"
            isMixedState -> "SOLARE + BATTERIE"
            raw.contains("SOLO_FV") -> "SOLO SOLARE"
            raw.contains("CARICA_BATTERIE") || raw.contains("CARICA_BATERIE") -> "CARICA BATTERIE"
            raw.contains("CARICO") && (raw.contains("BAT") || raw.contains("BATT")) -> "SOLO BATTERIE"
            raw.contains("RETE") -> "RETE ELETTRICA"
            raw.contains("STANDBY") -> "STANDBY"
            else -> t.state
        }

        val color = when {
            isMixedState && isInsufficientSolar -> Color(0xFF7B1FA2)
            isMixedState -> Color(0xFF0288D1)
            raw.contains("SOLO_FV") -> Color(0xFF4CAF50)
            raw.contains("CARICA_BATTERIE") || raw.contains("CARICA_BATERIE") -> Color(0xFFFF9800)
            raw.contains("CARICO") && (raw.contains("BAT") || raw.contains("BATT")) -> Color(0xFF7B1FA2)
            else -> Color(0xFF424242)
        }

        Pair(label, color)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = stateColor)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("STATO OPERATIVO", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                if (t.wifiRssi != 0) {
                    Text(
                        text = "Wi-Fi: ${t.wifiRssi} dBm",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.9f)
                    )
                }
            }
            Text(formattedState, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Relè Spring: ${t.releSpring}", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Uptime: ${t.uptimeStr}", color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun BatteryTotalCard(iBattTotal: Float, socPercent: Int, socWarning: Boolean, ocvVoltage: Float, lastCycleAh: Float?, currentCycleAh: Float?, capacityCycleInProgress: Boolean) {
    val absCurrent = abs(iBattTotal)
    val (statusLabel, statusColor) = remember(iBattTotal) {
        when {
            iBattTotal > 0.2f -> Pair("⬇️ Scarica", Color(0xFFFF5722))
            iBattTotal < -0.2f -> Pair("⬆️ Carica", Color(0xFF4CAF50))
            else -> Pair("⏸ Riposo", Color.Gray)
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Batterie Totale (LiFePO4)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    text = "$socPercent%",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        socPercent <= 20 -> Color(0xFFF44336)
                        socWarning -> Color(0xFFFF9800)
                        else -> Color(0xFF4CAF50)
                    }
                )
            }
            if (socWarning) {
                Text(
                    "RISERVA: interrompi la ricarica dell'auto",
                    color = Color(0xFFB71C1C),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            Text(
                text = if (capacityCycleInProgress) {
                    "Ah ciclo corrente: ${currentCycleAh?.let { "%.1f Ah".format(it) } ?: "—"}"
                } else {
                    "Ah ciclo corrente: non attivo"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = lastCycleAh?.let { "Ah ultimo ciclo completato: %.1f Ah · valido".format(it) }
                    ?: "Ah ultimo ciclo completato: non disponibile · non valido",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (lastCycleAh != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { socPercent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .padding(vertical = 4.dp),
                color = Color(0xFF4CAF50),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "%.2f A".format(absCurrent),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = statusLabel,
                        fontSize = 12.sp,
                        color = statusColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Tensione a vuoto stimata (OCV): %.2f V".format(ocvVoltage), fontSize = 11.sp, color = Color.Gray)
                }
            }
        }
    }
}

@Composable
fun MetricCard(title: String, value: String, modifier: Modifier = Modifier, accentColor: Color, subValue: String? = null) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp)) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(accentColor, shape = RoundedCornerShape(4.dp))
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(title, fontSize = 12.sp, color = Color.Gray)
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (subValue != null) {
                Text(subValue, fontSize = 12.sp, color = Color.Gray)
            }
        }
    }
}

@Composable
fun GroupCard(g: GroupData, modifier: Modifier = Modifier) {
    val isFault = g.prot != "OK"
    val cardBg = if (isFault) Color(0xFF3E2723) else MaterialTheme.colorScheme.surfaceVariant

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = cardBg)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("G${g.id}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    text = g.mos,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (g.mos == "ON") Color(0xFF4CAF50) else Color(0xFFF44336)
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text("Inf:  %.2fV".format(g.vLow), fontSize = 12.sp)
            Text("Sup:  %.2fV".format(g.vHighReal), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF64B5F6))

            if (isFault) {
                Spacer(modifier = Modifier.height(4.dp))
                Text("PROT: ${g.prot}", color = Color(0xFFF44336), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text("TRIG: ${g.trig}", color = Color(0xFFF44336), fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun RawTelemetryCard(rawTel: String, displayedIbatTotal: Float) {
    var expanded by remember { mutableStateOf(false) }
    val originalIbat = remember(rawTel) {
        rawTel.split(';').firstOrNull { it.startsWith("IbatTot=") }
            ?.substringAfter('=')?.toFloatOrNull()
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Diagnostica telemetria TEL", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Nascondi" else "Mostra TEL")
                }
            }
            if (expanded) {
                Text(
                    text = originalIbat?.let { "IbatTot originale Arduino: %+.2f A".format(it) }
                        ?: "IbatTot originale Arduino: non presente",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
                Text(
                    text = "Corrente interpretata dall'app (segno invertito): %+.2f A".format(displayedIbatTotal),
                    fontSize = 12.sp
                )
                Text(
                    text = rawTel.ifBlank { "In attesa della prima riga TEL…" },
                    modifier = Modifier.fillMaxWidth(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    softWrap = true,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
