package com.checkpoint.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

private const val CHANNEL_ID = "super_orienteer_live"
private const val NOTIFICATION_ID = 42

data class Visit(val point: String, val source: String, val at: Long, val penalty: Int)

class MainActivity : ComponentActivity(), NfcAdapter.ReaderCallback {
    private var onNfcRead: ((String) -> Unit)? = null
    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Color(0xFF126B3A), secondary = Color(0xFFFF7A1A),
                tertiary = Color(0xFF8BC34A), background = Color(0xFFF3F7F2),
                surface = Color(0xFFFFFFFF)
            )) { SuperOrienteerScreen(this) { onNfcRead = it } }
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Статистика забега", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun updateRunNotification(elapsed: Long, collected: Int, total: Int, penalty: Int) {
        val text = "Время ${formatTime(elapsed + penalty * 60L)} • Точки $collected/$total • Штраф +${penalty} мин"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("SuperOrienteer — забег идёт")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .build()
        ContextCompat.getSystemService(this, NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
    }

    fun clearRunNotification() {
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    override fun onResume() {
        super.onResume()
        nfcAdapter?.enableReaderMode(this, this,
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, Bundle())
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
                val payload = ndef.ndefMessage?.records?.firstOrNull()?.payload
                ndef.close()
                payload?.let { String(it, Charsets.UTF_8).trim().trim('\u0000') }
            } else null
        } catch (_: Exception) { null }
        val id = value?.takeIf { it.isNotBlank() } ?: tag.id.joinToString("") { "%02X".format(it) }
        runOnUiThread { onNfcRead?.invoke(id) }
    }
}

private fun formatTime(seconds: Long): String =
    "%02d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperOrienteerScreen(activity: MainActivity, setNfcListener: (((String) -> Unit)?) -> Unit) {
    val prefs = remember { activity.getSharedPreferences("super_orienteer", Context.MODE_PRIVATE) }
    var language by remember { mutableStateOf(prefs.getString("lang", "ru") ?: "ru") }
    fun tr(ru: String, en: String, de: String) = when (language) { "en" -> en; "de" -> de; else -> ru }
    var mapUri by remember { mutableStateOf(prefs.getString("map_uri", null)) }
    var pointCount by remember { mutableIntStateOf(prefs.getInt("point_count", 8)) }
    var codes by remember { mutableStateOf(prefs.getString("codes", "")!!.split("|").filter { it.contains("=") }.associate { it.substringBefore("=") to it.substringAfter("=") }) }
    // Restore the active or completed run after process death / app restart.
    val savedVisits = remember {
        runCatching {
            val array = JSONArray(prefs.getString("run_visits", "[]") ?: "[]")
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                Visit(item.getString("point"), item.optString("source", "—"),
                    item.getLong("at"), item.optInt("penalty", 0))
            }
        }.getOrDefault(emptyList())
    }
    var visits by remember { mutableStateOf(savedVisits) }
    var startedAt by remember { mutableLongStateOf(prefs.getLong("run_started_at", 0L)) }
    var finished by remember { mutableStateOf(prefs.getBoolean("run_finished", false)) }
    var finishedAt by remember { mutableLongStateOf(prefs.getLong("run_finished_at", 0L)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var message by remember { mutableStateOf(tr("Настройте маршрут перед стартом", "Set up the course before starting", "Richte zuerst die Strecke ein")) }
    var manualCode by remember { mutableStateOf("") }
    var assignKey by remember { mutableStateOf<String?>(null) }
    var showSetup by remember { mutableStateOf(false) }
    var showMapTools by remember { mutableStateOf(false) }
    var mapFilter by remember { mutableStateOf("normal") }

    fun persist() {
        prefs.edit().putString("lang", language).putString("map_uri", mapUri)
            .putInt("point_count", pointCount)
            .putString("codes", codes.entries.joinToString("|") { "${it.key}=${it.value}" }).apply()
    }
    // Persist every checkpoint immediately so Android closing the process
    // does not erase the participant's progress.
    LaunchedEffect(visits, startedAt, finished, finishedAt) {
        val array = JSONArray()
        visits.forEach { visit ->
            array.put(JSONObject().put("point", visit.point).put("source", visit.source)
                .put("at", visit.at).put("penalty", visit.penalty))
        }
        prefs.edit()
            .putString("run_visits", array.toString())
            .putLong("run_started_at", startedAt)
            .putBoolean("run_finished", finished)
            .putLong("run_finished_at", finishedAt)
            .apply()
    }

    fun bindCode(raw: String) {
        val key = assignKey ?: return
        val code = raw.trim()
        if (code.isBlank()) { message = tr("Пустой код", "Empty code", "Leerer Code"); return }
        codes = codes + (key to code)
        assignKey = null
        persist()
        message = tr("Метка назначена: $key", "Tag assigned: $key", "Marke zugewiesen: $key")
    }
    fun processCode(raw: String, source: String) {
        val code = raw.trim()
        val key = codes.entries.firstOrNull { it.value.equals(code, true) }?.key
        if (key == null) { message = tr("Неизвестная метка: $code", "Unknown tag: $code", "Unbekannte Marke: $code"); return }
        if (visits.any { it.point == key }) { message = tr("Эта точка уже пройдена", "This point was already visited", "Dieser Punkt wurde bereits besucht"); return }
        if (startedAt == 0L && key != "START") { message = tr("Сначала отсканируйте СТАРТ", "Scan START first", "Zuerst START scannen"); return }
        if (key == "START") {
            if (startedAt != 0L) { message = tr("Старт уже был", "Start already recorded", "Start wurde bereits erfasst"); return }
            startedAt = System.currentTimeMillis()
            visits = visits + Visit("START", source, startedAt, 0)
            message = tr("Старт! Удачи!", "Started! Good luck!", "Start! Viel Erfolg!")
            return
        }
        if (key == "FINISH") {
            if (visits.size < pointCount + 1) { message = tr("Не все контрольные точки пройдены", "Not all checkpoints visited", "Noch nicht alle Kontrollpunkte besucht"); return }
            finishedAt = System.currentTimeMillis()
            visits = visits + Visit("FINISH", source, finishedAt, 0)
            finished = true
            message = tr("Финиш! Маршрут завершён", "Finish! Course completed", "Ziel! Strecke beendet")
            activity.clearRunNotification()
            return
        }
        val number = key.removePrefix("CP").toIntOrNull()
        if (number == null || number !in 1..pointCount) { message = tr("Неверный номер точки", "Invalid checkpoint number", "Ungültige Kontrollpunktnummer"); return }
        val next = visits.count { it.point.startsWith("CP") } + 1
        val penalty = if (number != next) 1 else 0
        visits = visits + Visit(key, source, System.currentTimeMillis(), penalty)
        message = if (penalty > 0) tr("Неверный порядок! Штраф +1 минута", "Wrong order! +1 minute penalty", "Falsche Reihenfolge! +1 Minute") else tr("Точка $number найдена", "Checkpoint $number found", "Kontrollpunkt $number gefunden")
    }

    // Keep the NFC callback connected to the latest Compose state and functions.
    val latestNfcHandler by rememberUpdatedState(
        newValue = { value: String ->
            if (assignKey != null) bindCode(value) else processCode(value, "NFC")
        }
    )
    LaunchedEffect(Unit) {
        setNfcListener { value -> latestNfcHandler(value) }
    }
    LaunchedEffect(startedAt, finished, visits, pointCount) {
        while (true) {
            now = System.currentTimeMillis()
            if (startedAt > 0L && !finished) {
                val elapsed = (now - startedAt) / 1000
                activity.updateRunNotification(elapsed, visits.count { it.point.startsWith("CP") }, pointCount, visits.sumOf { it.penalty })
            }
            delay(1000)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { activity.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            mapUri = uri.toString(); persist()
        }
    }
    val runEnd = if (finished && finishedAt > 0L) finishedAt else now
    val elapsed = if (startedAt == 0L) 0L else ((runEnd - startedAt) / 1000).coerceAtLeast(0)
    val penalty = visits.sumOf { it.penalty }
    val effective = elapsed + penalty * 60L
    val collected = visits.count { it.point.startsWith("CP") }
    val total = pointCount
    // Cache the translated error before entering the asynchronous callback.
    val qrErrorText = tr("Ошибка QR-сканера", "QR scanner error", "QR-Scannerfehler")
    val scanner: () -> Unit = {
        GmsBarcodeScanning.getClient(activity).startScan()
            .addOnSuccessListener { barcode ->
                val value = barcode.rawValue.orEmpty()
                if (assignKey != null) bindCode(value) else processCode(value, "QR")
            }
            .addOnFailureListener {
                message = qrErrorText
            }
        Unit
    }

    Scaffold(topBar = {
        TopAppBar(title = { Column {
            Text("SuperOrienteer", style = MaterialTheme.typography.titleLarge)
            Text(tr("Спортивное ориентирование", "Orienteering", "Orientierungslauf"), style = MaterialTheme.typography.labelSmall)
        } }, actions = {
            TextButton(onClick = { language = when(language) { "ru" -> "en"; "en" -> "de"; else -> "ru" }; persist() }) { Text(language.uppercase()) }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFE6F2E8))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("ОБЩЕЕ ВРЕМЯ С УЧЁТОМ ШТРАФОВ", "TOTAL TIME INCLUDING PENALTIES", "GESAMTZEIT MIT STRAFEN"), style = MaterialTheme.typography.labelSmall)
                        Text(formatTime(effective), style = MaterialTheme.typography.displaySmall, color = Color(0xFF105C32))
                        Text(tr("Чистое время: ${formatTime(elapsed)} • Штраф: +$penalty мин", "Actual: ${formatTime(elapsed)} • Penalty: +$penalty min", "Zeit: ${formatTime(elapsed)} • Strafe: +$penalty Min"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showSetup = true }, enabled = startedAt == 0L) { Icon(Icons.Default.Settings, null); Text(tr("Маршрут", "Course", "Strecke")) }
                            OutlinedButton(onClick = {
                                startedAt = 0L; visits = emptyList(); finished = false; finishedAt = 0L; activity.clearRunNotification()
                                message = tr("Прохождение сброшено", "Run reset", "Lauf zurückgesetzt")
                            }) { Icon(Icons.Default.Refresh, null); Text(tr("Сброс", "Reset", "Zurücksetzen")) }
                        }
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard(tr("Точки", "Points", "Punkte"), "$collected/$total", Modifier.weight(1f))
                    StatCard(tr("Штраф", "Penalty", "Strafe"), "+$penalty мин", Modifier.weight(1f))
                    StatCard(tr("Статус", "Status", "Status"), if (finished) tr("Финиш", "Finished", "Fertig") else if (startedAt > 0) tr("В пути", "Running", "Unterwegs") else tr("Готов", "Ready", "Bereit"), Modifier.weight(1f))
                }
            }
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Карта", "Map", "Karte"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Icon(Icons.Default.FileOpen, null); Text(tr("Загрузить", "Load", "Laden")) }
                        }
                        if (mapUri != null) AsyncImage(model = mapUri, contentDescription = "Map", modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 300.dp))
                        else Surface(color = Color(0xFFF0F3F0), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().height(130.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Icon(Icons.Default.Map, null, modifier = Modifier.size(36.dp)); Text(tr("Загрузите карту маршрута", "Load a course map", "Streckenkarte laden"))
                            }
                        }
                        TextButton(onClick = { showMapTools = !showMapTools }) { Text(tr("Инструменты подготовки карты", "Map preparation tools", "Kartenwerkzeuge")) }
                        if (showMapTools) Text(tr("Пока доступна загрузка готового изображения. Автоматическое превращение спутникового снимка или схемы в точную спортивную карту требует отдельного редактора и проверки объектов; оно не должно автоматически создавать ложные проходы и ориентиры.", "Currently you can import an existing image. Automatically converting satellite imagery or a diagram into an accurate orienteering map requires a separate editor and human verification.", "Derzeit kann ein vorhandenes Bild importiert werden. Die automatische Umwandlung von Satellitenbildern oder Plänen in eine genaue Orientierungskarte benötigt einen separaten Editor und manuelle Prüfung."), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Сканирование", "Scanning", "Scannen"), style = MaterialTheme.typography.titleMedium)
                        Button(onClick = scanner, modifier = Modifier.fillMaxWidth(), enabled = !finished) { Icon(Icons.Default.QrCodeScanner, null); Spacer(Modifier.width(8.dp)); Text(if (assignKey != null) tr("Сканировать и назначить метку", "Scan and assign tag", "Scannen und zuweisen") else tr("Сканировать QR", "Scan QR", "QR scannen")) }
                        Text(tr("NFC включён: поднесите телефон к метке", "NFC ready: tap phone on a tag", "NFC bereit: Telefon an Tag halten"), style = MaterialTheme.typography.bodySmall)
                        if (assignKey != null) Text(tr("Ожидается метка для: $assignKey", "Waiting to assign: $assignKey", "Warte auf Zuweisung: $assignKey"), color = MaterialTheme.colorScheme.primary)
                        OutlinedTextField(manualCode, { manualCode = it }, label = { Text(tr("Тестовый код", "Test code", "Testcode")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedButton(onClick = { if (assignKey != null) bindCode(manualCode) else processCode(manualCode, "TEST"); manualCode = "" }, modifier = Modifier.fillMaxWidth()) { Text(tr("Применить код", "Use code", "Code verwenden")) }
                        Text(message, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item { Text(tr("История", "History", "Verlauf"), style = MaterialTheme.typography.titleMedium) }
            items(visits) { v ->
                ListItem(
                    headlineContent = { Text(v.point) },
                    supportingContent = { Text("${v.source} • ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(v.at))} • ${if(v.penalty > 0) "+1 min" else "0 min"}") },
                    leadingContent = { Icon(if(v.point == "START") Icons.Default.Flag else if(v.point == "FINISH") Icons.Default.SportsScore else Icons.Default.Place, null) }
                )
                HorizontalDivider()
            }
        }
    }

    if (showSetup) AlertDialog(
        onDismissRequest = { showSetup = false },
        title = { Text(tr("Настройка маршрута", "Course setup", "Streckeneinrichtung")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Количество контрольных точек", "Number of checkpoints", "Anzahl der Kontrollpunkte"))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pointCount = (pointCount - 1).coerceAtLeast(1); persist() }) { Icon(Icons.Default.Remove, null) }
                    Text("$pointCount", style = MaterialTheme.typography.headlineMedium)
                    IconButton(onClick = { pointCount = (pointCount + 1).coerceAtMost(50); persist() }) { Icon(Icons.Default.Add, null) }
                }
                Text(tr("Назначьте уникальную QR/NFC-метку каждому пункту. Выберите пункт, затем отсканируйте его метку.", "Assign a unique QR/NFC tag to each point. Select a point, then scan its tag.", "Weisen Sie jedem Punkt einen eindeutigen QR/NFC-Tag zu."), style = MaterialTheme.typography.bodySmall)
                val keys = listOf("START") + (1..pointCount).map { "CP%02d".format(it) } + listOf("FINISH")
                keys.forEach { key ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if(key=="START") tr("СТАРТ", "START", "START") else if(key=="FINISH") tr("ФИНИШ", "FINISH", "ZIEL") else "№${key.removePrefix("CP").toInt()}", modifier = Modifier.weight(1f))
                        Text(codes[key]?.take(14) ?: tr("Не назначена", "Not assigned", "Nicht zugewiesen"), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { assignKey = key }) { Text(tr("Назначить", "Assign", "Zuweisen")) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showSetup = false; persist() }) { Text(tr("Готово", "Done", "Fertig")) } }
    )
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}
