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
                primary = Color(0xFF176B45), secondary = Color(0xFF75A98B),
                background = Color(0xFFF3F6F2), surface = Color(0xFFFFFFFF),
                surfaceVariant = Color(0xFFE8EFE8)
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
    fun loadVisits(): List<Visit> = prefs.getString("run_visits", "").orEmpty()
        .split(";").filter { it.isNotBlank() }.mapNotNull { row ->
            val parts = row.split("~")
            if (parts.size != 4) null else Visit(
                point = parts[0], source = parts[1],
                at = parts[2].toLongOrNull() ?: return@mapNotNull null,
                penalty = parts[3].toIntOrNull() ?: 0
            )
        }
    var visits by remember { mutableStateOf(loadVisits()) }
    var startedAt by remember { mutableLongStateOf(prefs.getLong("run_started", 0L)) }
    var finished by remember { mutableStateOf(prefs.getBoolean("run_finished", false)) }
    var finishedAt by remember { mutableLongStateOf(prefs.getLong("run_finished_at", 0L)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var message by remember { mutableStateOf(tr("Настройте маршрут перед стартом", "Set up the course before starting", "Richte zuerst die Strecke ein")) }
    var assignKey by remember { mutableStateOf<String?>(null) }
    var showSetup by remember { mutableStateOf(false) }
    var showMapTools by remember { mutableStateOf(false) }
    var mapFilter by remember { mutableStateOf("normal") }

    fun persist() {
        prefs.edit().putString("lang", language).putString("map_uri", mapUri)
            .putInt("point_count", pointCount)
            .putString("codes", codes.entries.joinToString("|") { "${it.key}=${it.value}" }).apply()
    }
    fun persistRun() {
        prefs.edit()
            .putString("run_visits", visits.joinToString(";") { "${it.point}~${it.source}~${it.at}~${it.penalty}" })
            .putLong("run_started", startedAt)
            .putBoolean("run_finished", finished)
            .putLong("run_finished_at", finishedAt)
            .apply()
    }

    fun bindCode(raw: String) {
        val key = assignKey ?: return
        val code = raw.trim()
        if (code.isBlank()) { message = tr("Пустой код", "Empty code", "Leerer Code"); return }
        val alreadyUsed = codes.entries.firstOrNull { it.key != key && it.value.equals(code, true) }
        if (alreadyUsed != null) {
            message = tr("Эта метка уже назначена: ${alreadyUsed.key}", "This tag is already assigned to ${alreadyUsed.key}", "Diese Marke ist bereits ${alreadyUsed.key} zugewiesen")
            return
        }
        codes = codes + (key to code)
        assignKey = null
        persist()
        message = tr("Метка назначена: $key", "Tag assigned: $key", "Marke zugewiesen: $key")
    }
    fun processCode(raw: String, source: String) {
        val code = raw.trim()
        if (code.isBlank()) {
            message = tr("Пустая метка", "Empty tag", "Leere Marke")
            return
        }
        val key = codes.entries.firstOrNull { it.value.equals(code, true) }?.key
        if (key == null) {
            message = tr("Метка не назначена маршруту", "This tag is not assigned to the course", "Diese Marke ist der Strecke nicht zugewiesen")
            return
        }
        if (visits.any { it.point == key }) {
            message = tr("Эта точка уже отмечена", "This point has already been recorded", "Dieser Punkt wurde bereits erfasst")
            return
        }
        if (startedAt == 0L && key != "START") {
            message = tr("Сначала отметьте СТАРТ", "Record START first", "Zuerst START markieren")
            return
        }
        if (key == "START") {
            if (startedAt != 0L) {
                message = tr("Старт уже отмечен", "START has already been recorded", "START wurde bereits markiert")
                return
            }
            startedAt = System.currentTimeMillis()
            visits = visits + Visit("START", source, startedAt, 0)
            persistRun()
            message = tr("Старт! Удачного ориентирования!", "Started! Have a great course!", "Start! Viel Erfolg!")
            return
        }
        if (key == "FINISH") {
            val visitedCount = visits.count { it.point.startsWith("CP") }
            if (visitedCount < pointCount) {
                val remaining = pointCount - visitedCount
                message = tr("Осталось контрольных точек: $remaining", "Checkpoints remaining: $remaining", "Verbleibende Kontrollpunkte: $remaining")
                return
            }
            finishedAt = System.currentTimeMillis()
            visits = visits + Visit("FINISH", source, finishedAt, 0)
            finished = true
            persistRun()
            message = tr("Финиш! Результат сохранён", "Finished! Result saved", "Ziel! Ergebnis gespeichert")
            activity.clearRunNotification()
            return
        }

        val number = key.removePrefix("CP").toIntOrNull()
        if (number == null || number !in 1..pointCount) {
            message = tr("Точка не входит в маршрут", "Checkpoint is not part of this course", "Kontrollpunkt gehört nicht zur Strecke")
            return
        }
        val visitedNumbers = visits.mapNotNull {
            if (it.point.startsWith("CP")) it.point.removePrefix("CP").toIntOrNull() else null
        }.toSet()
        val expectedNumber = (1..pointCount).firstOrNull { it !in visitedNumbers }
        val penaltyMinutes = if (number == expectedNumber) 0 else 1
        val timestamp = System.currentTimeMillis()
        visits = visits + Visit(key, source, timestamp, penaltyMinutes)
        persistRun()
        message = if (penaltyMinutes > 0) {
            tr("Не по порядку: +1 минута штрафа", "Out of order: +1 minute penalty", "Falsche Reihenfolge: +1 Minute Strafe")
        } else {
            tr("Контрольная точка $number отмечена", "Checkpoint $number recorded", "Kontrollpunkt $number erfasst")
        }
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
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFE7F1EA))) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("ОБЩЕЕ ВРЕМЯ С УЧЁТОМ ШТРАФОВ", "TOTAL TIME INCLUDING PENALTIES", "GESAMTZEIT MIT STRAFEN"), style = MaterialTheme.typography.labelSmall)
                        Text(formatTime(effective), style = MaterialTheme.typography.displaySmall, color = Color(0xFF145C3A))
                        Text(tr("Чистое время ${formatTime(elapsed)}", "Course time ${formatTime(elapsed)}", "Laufzeit ${formatTime(elapsed)}"))
                        Text(tr("Штрафы: +${penalty} мин", "Penalties: +${penalty} min", "Strafen: +${penalty} Min"), color = if (penalty > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showSetup = true }, enabled = startedAt == 0L) { Icon(Icons.Default.Settings, null); Text(tr("Маршрут", "Course", "Strecke")) }
                            OutlinedButton(onClick = {
                                startedAt = 0L; finishedAt = 0L; visits = emptyList(); finished = false
                                persistRun()
                                activity.clearRunNotification()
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
                        Text(tr("Отметка доступна через QR-сканер или NFC. GPS не используется.", "Record checkpoints with QR or NFC. GPS is not used.", "Kontrollpunkte per QR oder NFC erfassen. GPS wird nicht verwendet."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (assignKey != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("Поднесите метку для: $assignKey", "Scan tag for: $assignKey", "Marke scannen für: $assignKey"), color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                TextButton(onClick = { assignKey = null }) { Text(tr("Отмена", "Cancel", "Abbrechen")) }
                            }
                        }
                        Text(message, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item { Text(tr("История", "History", "Verlauf"), style = MaterialTheme.typography.titleMedium) }
            if (visits.isEmpty()) {
                item {
                    Text(
                        tr("Пока нет отметок. Нажмите «Маршрут», назначьте метки и отсканируйте СТАРТ.",
                           "No records yet. Set up the course and scan START.",
                           "Noch keine Markierungen. Strecke einrichten und START scannen."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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
                Text(tr("Маршрут проходится по порядку: 1, 2, 3 и так далее. За каждую отметку не по порядку добавляется 1 минута.", "Visit checkpoints in order: 1, 2, 3, and so on. Each out-of-order visit adds 1 minute.", "Kontrollpunkte der Reihe nach besuchen. Jede falsche Reihenfolge kostet 1 Minute."), style = MaterialTheme.typography.bodySmall)
                Text(tr("Назначенные метки: ${codes.size} из ${pointCount + 2}", "Assigned tags: ${codes.size} of ${pointCount + 2}", "Zugewiesene Marken: ${codes.size} von ${pointCount + 2}"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                val keys = listOf("START") + (1..pointCount).map { "CP%02d".format(it) } + listOf("FINISH")
                keys.forEach { key ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if(key=="START") tr("СТАРТ", "START", "START") else if(key=="FINISH") tr("ФИНИШ", "FINISH", "ZIEL") else "№${key.removePrefix("CP").toInt()}", modifier = Modifier.weight(1f))
                        Text(codes[key]?.take(14) ?: tr("Не назначена", "Not assigned", "Nicht zugewiesen"), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { assignKey = key; showSetup = false }) { Text(tr("Назначить", "Assign", "Zuweisen")) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showSetup = false; persist() }) { Text(tr("Готово", "Done", "Fertig")) } }
    )
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}
