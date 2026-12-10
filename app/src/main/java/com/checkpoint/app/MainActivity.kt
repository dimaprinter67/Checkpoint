package com.checkpoint.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.android.gms.code.scanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CheckpointRecord(val code: String, val source: String, val time: Long)

class MainActivity : ComponentActivity(), NfcAdapter.ReaderCallback {
    private var onNfcRead: ((String) -> Unit)? = null
    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Color(0xFF176B45),
                secondary = Color(0xFF75A98B),
                background = Color(0xFFF5F7F5)
            )) {
                CheckpointScreen(
                    activity = this,
                    setNfcListener = { onNfcRead = it }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        nfcAdapter?.enableReaderMode(
            this, this,
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V,
            Bundle()
        )
    }

    override fun onPause() {
        nfcAdapter?.disableReaderMode(this)
        super.onPause()
    }

    override fun onTagDiscovered(tag: Tag) {
        val value = try {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                val msg = ndef.ndefMessage
                ndef.close()
                msg?.records?.firstOrNull()?.payload?.let { payload ->
                    String(payload, Charsets.UTF_8).trim().trim('\u0000')
                        .substringAfterLast(':').takeIf { it.isNotBlank() }
                }
            } else null
        } catch (_: Exception) { null }
        val id = value ?: tag.id.joinToString("") { "%02X".format(it) }
        runOnUiThread { onNfcRead?.invoke(id) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckpointScreen(activity: MainActivity, setNfcListener: (((String) -> Unit)?) -> Unit) {
    val prefs = remember { activity.getSharedPreferences("checkpoint", Context.MODE_PRIVATE) }
    var records by remember {
        mutableStateOf(prefs.getString("records", "")!!.split("|").filter { it.isNotBlank() }
            .mapNotNull { row ->
                val p = row.split(";")
                if (p.size == 3) CheckpointRecord(p[0], p[1], p[2].toLongOrNull() ?: 0L) else null
            })
    }
    var mapUri by remember { mutableStateOf(prefs.getString("map_uri", null)) }
    var startedAt by remember { mutableLongStateOf(prefs.getLong("started_at", 0L)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastMessage by remember { mutableStateOf("Готово к старту") }
    var distanceMeters by remember { mutableFloatStateOf(0f) }
    var lastLocation by remember { mutableStateOf<Location?>(null) }
    var gpsText by remember { mutableStateOf("GPS не активирован") }
    var manualCode by remember { mutableStateOf("") }

    fun persist() {
        prefs.edit()
            .putString("records", records.joinToString("|") { "${it.code};${it.source};${it.time}" })
            .putString("map_uri", mapUri)
            .putLong("started_at", startedAt).apply()
    }

    fun addCheckpoint(raw: String, source: String) {
        val code = raw.trim().take(80)
        if (code.isBlank()) {
            lastMessage = "Метка не содержит кода"
        } else if (records.any { it.code.equals(code, true) }) {
            lastMessage = "Метка $code уже собрана"
        } else {
            if (startedAt == 0L) startedAt = System.currentTimeMillis()
            records = records + CheckpointRecord(code, source, System.currentTimeMillis())
            lastMessage = "Найдена точка: $code"
            persist()
        }
    }

    LaunchedEffect(Unit) {
        setNfcListener { code -> addCheckpoint(code, "NFC") }
    }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val mapPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { activity.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            mapUri = uri.toString()
            persist()
        }
    }

    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            startLocationTracking(activity) { loc ->
                lastLocation?.let { previous ->
                    distanceMeters += previous.distanceTo(loc)
                }
                lastLocation = loc
                gpsText = "GPS: %.5f, %.5f".format(loc.latitude, loc.longitude)
            }
        } else gpsText = "Нет разрешения на геолокацию"
    }

    val elapsed = if (startedAt == 0L) 0L else ((now - startedAt) / 1000).coerceAtLeast(0)
    val hours = elapsed / 3600
    val minutes = (elapsed % 3600) / 60
    val seconds = elapsed % 60
    val timeText = "%02d:%02d:%02d".format(hours, minutes, seconds)
    val distanceKm = distanceMeters / 1000f
    val avgSpeed = if (elapsed > 0) distanceKm / (elapsed / 3600f) else 0f

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Column { Text("CHECKPOINT", style = MaterialTheme.typography.titleLarge); Text("Спортивное ориентирование", style = MaterialTheme.typography.labelSmall) } },
                actions = { Icon(Icons.Default.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp)) }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE7F1EA))) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("ВРЕМЯ ПРОХОЖДЕНИЯ", style = MaterialTheme.typography.labelMedium, color = Color(0xFF426653))
                        Text(timeText, style = MaterialTheme.typography.displaySmall, color = Color(0xFF145C3A))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (startedAt == 0L) { startedAt = System.currentTimeMillis(); persist(); lastMessage = "Старт!" }
                            }) { Icon(Icons.Default.PlayArrow, null); Text("Старт") }
                            OutlinedButton(onClick = {
                                startedAt = 0L; records = emptyList(); distanceMeters = 0f; lastLocation = null; persist()
                                lastMessage = "Новое прохождение начато"
                            }) { Icon(Icons.Default.Refresh, null); Text("Сбросить") }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Метки", "${records.size}", Modifier.weight(1f))
                    StatCard("Расстояние", "%.2f км".format(distanceKm), Modifier.weight(1f))
                    StatCard("Скорость", "%.1f км/ч".format(avgSpeed), Modifier.weight(1f))
                }
            }
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Карта маршрута", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { mapPicker.launch(arrayOf("image/*")) }) {
                                Icon(Icons.Default.FileOpen, null); Text("Загрузить")
                            }
                        }
                        if (mapUri != null) {
                            AsyncImage(model = mapUri, contentDescription = "Карта маршрута", modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp))
                        } else {
                            Surface(color = Color(0xFFF0F3F0), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(150.dp)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Icon(Icons.Default.Map, null, tint = Color(0xFF62816D), modifier = Modifier.size(38.dp))
                                    Text("Загрузите карту в формате JPG или PNG", color = Color.Gray)
                                }
                            }
                        }
                        Text(gpsText, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        OutlinedButton(onClick = {
                            val fine = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            val coarse = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (fine || coarse) startLocationTracking(activity) { loc ->
                                lastLocation?.let { distanceMeters += it.distanceTo(loc) }
                                lastLocation = loc
                                gpsText = "GPS: %.5f, %.5f".format(loc.latitude, loc.longitude)
                            } else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.MyLocation, null); Text("Включить GPS") }
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Контрольные точки", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = {
                            val scanner = GmsBarcodeScanning.getClient(activity)
                            scanner.startScan()
                                .addOnSuccessListener { barcode ->
                                    barcode.rawValue?.let { addCheckpoint(it, "QR") } ?: run { lastMessage = "QR-код пустой" }
                                }
                                .addOnFailureListener { lastMessage = "Не удалось открыть сканер QR" }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text("Сканировать QR-код")
                        }
                        Surface(color = Color(0xFFF0F3F0), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Nfc, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text("NFC готов к чтению", style = MaterialTheme.typography.titleSmall)
                                    Text("Поднесите телефон к NFC-метке", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                                }
                            }
                        }
                        OutlinedTextField(value = manualCode, onValueChange = { manualCode = it }, label = { Text("Тестовый код метки") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedButton(onClick = { addCheckpoint(manualCode, "Тест"); manualCode = "" }, modifier = Modifier.fillMaxWidth()) { Text("Добавить тестовую метку") }
                        Text(lastMessage, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item { Text("История прохождения", style = MaterialTheme.typography.titleMedium) }
            if (records.isEmpty()) {
                item { Text("Пока нет собранных меток", color = Color.Gray) }
            } else {
                items(records.reversed()) { record ->
                    ListItem(
                        leadingContent = { Icon(if (record.source == "QR") Icons.Default.QrCode else Icons.Default.Nfc, null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text(record.code) },
                        supportingContent = { Text("${record.source} • ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(record.time))}") },
                        trailingContent = { Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF27804F)) }
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}

fun startLocationTracking(activity: ComponentActivity, onLocation: (Location) -> Unit) {
    val manager = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    try {
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) = onLocation(location)
        }
        val provider = if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        manager.requestLocationUpdates(provider, 3000L, 2f, listener, Looper.getMainLooper())
        manager.getLastKnownLocation(provider)?.let(onLocation)
    } catch (_: SecurityException) { }
}
