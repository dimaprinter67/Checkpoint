package com.checkpoint.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val CHANNEL_ID = "super_orienteer_live"
private const val NOTIFICATION_ID = 42
private val Forest = Color(0xFF176B45)
private val ForestDark = Color(0xFF104B32)
private val Mint = Color(0xFFE7F2EA)
private val Canvas = Color(0xFFF4F7F4)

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
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Forest, onPrimary = Color.White, secondary = Color(0xFF6D9D7F),
                    background = Canvas, surface = Color.White, surfaceVariant = Color(0xFFEAF0EA),
                    error = Color(0xFFB3261E)
                ),
                shapes = Shapes(
                    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
                    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp),
                    extraLarge = RoundedCornerShape(28.dp)
                )
            ) { SuperOrienteerScreen(this) { onNfcRead = it } }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Статистика забега", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    fun updateRunNotification(elapsed: Long, collected: Int, total: Int, penalty: Int) {
        val text = "Время ${formatTime(elapsed + penalty * 60L)} • КП $collected/$total • Штраф +$penalty мин"
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("SuperOrienteer — прохождение")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH).build()
        ContextCompat.getSystemService(this, NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
    }

    fun clearRunNotification() {
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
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

private fun routeKeys(count: Int): List<String> =
    listOf("START") + (1..count).map { "CP%02d".format(it) } + listOf("FINISH")

private fun displayPoint(key: String, language: String): String = when (key) {
    "START" -> when (language) { "en" -> "START"; "de" -> "START"; else -> "СТАРТ" }
    "FINISH" -> when (language) { "en" -> "FINISH"; "de" -> "ZIEL"; else -> "ФИНИШ" }
    else -> key.removePrefix("CP").toIntOrNull()?.let { number -> when (language) { "en" -> "CP $number"; "de" -> "KP $number"; else -> "КП $number" } } ?: key
}

private fun loadVisitData(prefs: android.content.SharedPreferences): List<Visit> {
    val json = prefs.getString("run_visits_json", null)
    if (!json.isNullOrBlank()) {
        return try {
            val array = JSONArray(json)
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val point = item.optString("point")
                if (point.isBlank()) null else Visit(point, item.optString("source", "?"), item.optLong("at"), item.optInt("penalty"))
            }
        } catch (_: Exception) { emptyList() }
    }
    // Read the previous version's compact format once, then migrate on next save.
    return prefs.getString("run_visits", "").orEmpty().split(";").filter { it.isNotBlank() }.mapNotNull { row ->
        val parts = row.split("~")
        if (parts.size != 4) null else Visit(parts[0], parts[1], parts[2].toLongOrNull() ?: return@mapNotNull null, parts[3].toIntOrNull() ?: 0)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperOrienteerScreen(activity: MainActivity, setNfcListener: (((String) -> Unit)?) -> Unit) {
    val prefs = remember { activity.getSharedPreferences("super_orienteer", Context.MODE_PRIVATE) }
    var language by remember { mutableStateOf(prefs.getString("lang", "ru") ?: "ru") }
    fun tr(ru: String, en: String, de: String) = when (language) { "en" -> en; "de" -> de; else -> ru }

    var mapUri by remember { mutableStateOf(prefs.getString("map_uri", null)) }
    var pointCount by remember { mutableIntStateOf(prefs.getInt("point_count", 8).coerceIn(1, 50)) }
    var codes by remember {
        mutableStateOf(prefs.getString("codes", "").orEmpty().split("|").filter { it.contains("=") }
            .associate { it.substringBefore("=") to it.substringAfter("=") })
    }
    var visits by remember { mutableStateOf(loadVisitData(prefs)) }
    var startedAt by remember { mutableLongStateOf(prefs.getLong("run_started", 0L)) }
    var finished by remember { mutableStateOf(prefs.getBoolean("run_finished", false)) }
    var finishedAt by remember { mutableLongStateOf(prefs.getLong("run_finished_at", 0L)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var message by remember { mutableStateOf(tr("Сначала настройте маршрут", "Set up your course first", "Richte zuerst deine Strecke ein")) }
    var assignKey by remember { mutableStateOf<String?>(null) }
    val currentAssignKey by rememberUpdatedState(assignKey)
    var showSetup by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showMap by remember { mutableStateOf(false) }
    var setupSearch by remember { mutableStateOf("") }

    fun persistSettings() {
        prefs.edit().putString("lang", language).putString("map_uri", mapUri)
            .putInt("point_count", pointCount)
            .putString("codes", codes.entries.joinToString("|") { "${it.key}=${it.value}" }).apply()
    }
    fun persistRun() {
        val array = JSONArray()
        visits.forEach { visit ->
            array.put(JSONObject().put("point", visit.point).put("source", visit.source)
                .put("at", visit.at).put("penalty", visit.penalty))
        }
        prefs.edit().putString("run_visits_json", array.toString())
            .putLong("run_started", startedAt).putBoolean("run_finished", finished)
            .putLong("run_finished_at", finishedAt).apply()
    }

    fun bindCode(raw: String) {
        val key = currentAssignKey ?: return
        val code = raw.trim()
        if (code.isBlank()) { message = tr("Пустая метка. Попробуйте ещё раз.", "Empty tag. Try again.", "Leere Marke. Bitte erneut versuchen."); return }
        val duplicate = codes.entries.firstOrNull { it.key != key && it.value.equals(code, true) }
        if (duplicate != null) {
            message = tr("Эта метка уже назначена: ${displayPoint(duplicate.key, language)}", "This tag is already assigned: ${duplicate.key}", "Diese Marke ist bereits zugewiesen: ${duplicate.key}")
            return
        }
        codes = codes + (key to code)
        assignKey = null
        persistSettings()
        message = tr("Метка назначена: ${displayPoint(key, language)}", "Tag assigned: ${key}", "Marke zugewiesen: ${key}")
    }

    fun processCode(raw: String, source: String) {
        if (finished) { message = tr("Забег уже завершён. Сбросьте его для нового старта.", "This course is finished. Reset to start again.", "Der Lauf ist beendet. Zum Neustart zurücksetzen."); return }
        val code = raw.trim()
        if (code.isBlank()) { message = tr("Пустая метка", "Empty tag", "Leere Marke"); return }
        val key = codes.entries.firstOrNull { it.value.equals(code, true) }?.key
        if (key == null) { message = tr("Метка не назначена этому маршруту", "This tag is not assigned to this course", "Diese Marke ist dieser Strecke nicht zugewiesen"); return }
        if (visits.any { it.point == key }) { message = tr("${displayPoint(key, language)} уже отмечена", "${key} has already been recorded", "${key} wurde bereits erfasst"); return }
        if (startedAt == 0L && key != "START") { message = tr("Сначала отметьте СТАРТ", "Record START first", "Zuerst START markieren"); return }
        if (key == "START") {
            startedAt = System.currentTimeMillis()
            visits = visits + Visit("START", source, startedAt, 0)
            persistRun()
            message = tr("Старт зафиксирован. Удачного ориентирования!", "Start recorded. Have a great course!", "Start erfasst. Viel Erfolg!")
            return
        }
        if (key == "FINISH") {
            val visitedCount = visits.count { it.point.startsWith("CP") }
            if (visitedCount < pointCount) {
                message = tr("Не все КП пройдены. Осталось: ${pointCount - visitedCount}", "Course incomplete. Remaining: ${pointCount - visitedCount}", "Strecke unvollständig. Verbleibend: ${pointCount - visitedCount}")
                return
            }
            finishedAt = System.currentTimeMillis()
            visits = visits + Visit("FINISH", source, finishedAt, 0)
            finished = true
            persistRun()
            activity.clearRunNotification()
            message = tr("Финиш! Результат сохранён.", "Finished! Result saved.", "Ziel! Ergebnis gespeichert.")
            return
        }
        val number = key.removePrefix("CP").toIntOrNull()
        if (number == null || number !in 1..pointCount) { message = tr("КП не входит в текущий маршрут", "Checkpoint is not part of this course", "Kontrollpunkt gehört nicht zu dieser Strecke"); return }
        val visitedNumbers = visits.mapNotNull { visit ->
            if (visit.point.startsWith("CP")) visit.point.removePrefix("CP").toIntOrNull() else null
        }.toSet()
        val expected = (1..pointCount).firstOrNull { it !in visitedNumbers }
        val penaltyMinutes = if (number == expected) 0 else 1
        val timestamp = System.currentTimeMillis()
        visits = visits + Visit(key, source, timestamp, penaltyMinutes)
        persistRun()
        message = if (penaltyMinutes > 0)
            tr("Неверный порядок КП. Добавлен штраф +1 мин.", "Checkpoint out of order. +1 minute penalty.", "Falsche Reihenfolge. +1 Minute Strafe.")
        else tr("${displayPoint(key, language)} отмечена", "${key} recorded", "${key} erfasst")
    }

    val latestNfcHandler by rememberUpdatedState(newValue = { value: String ->
        if (currentAssignKey != null) bindCode(value) else processCode(value, "NFC")
    })
    LaunchedEffect(Unit) { setNfcListener { value -> latestNfcHandler(value) } }
    LaunchedEffect(startedAt, finished, visits, pointCount) {
        while (true) {
            now = System.currentTimeMillis()
            if (startedAt > 0L && !finished) {
                val elapsedSeconds = ((now - startedAt) / 1000).coerceAtLeast(0)
                activity.updateRunNotification(elapsedSeconds, visits.count { it.point.startsWith("CP") }, pointCount, visits.sumOf { it.penalty })
            }
            delay(1000)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { activity.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            mapUri = uri.toString()
            persistSettings()
        }
    }
    val scannerError = tr("Не удалось открыть QR-сканер", "Could not open QR scanner", "QR-Scanner konnte nicht geöffnet werden")
    val scanner: () -> Unit = {
        try {
            GmsBarcodeScanning.getClient(activity).startScan()
                .addOnSuccessListener { barcode ->
                    val value = barcode.rawValue.orEmpty()
                    if (currentAssignKey != null) bindCode(value) else processCode(value, "QR")
                }
                .addOnFailureListener { message = scannerError }
        } catch (_: Exception) { message = scannerError }
    }

    val endTime = if (finished && finishedAt > 0L) finishedAt else now
    val elapsed = if (startedAt == 0L) 0L else ((endTime - startedAt) / 1000).coerceAtLeast(0)
    val penalty = visits.sumOf { it.penalty }
    val totalTime = elapsed + penalty * 60L
    val collected = visits.count { it.point.startsWith("CP") }
    val allAssigned = routeKeys(pointCount).all { !codes[it].isNullOrBlank() }
    val nextCheckpoint = (1..pointCount).firstOrNull { n -> visits.none { it.point == "CP%02d".format(n) } }

    Scaffold(
        containerColor = Canvas,
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("SuperOrienteer", fontWeight = FontWeight.Bold)
                        Text(tr("СПОРТИВНОЕ ОРИЕНТИРОВАНИЕ", "ORIENTEERING", "ORIENTIERUNGSLAUF"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    TextButton(onClick = { language = when (language) { "ru" -> "en"; "en" -> "de"; else -> "ru" }; persistSettings() }) { Text(language.uppercase(), fontWeight = FontWeight.Bold) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Canvas)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = ForestDark), shape = RoundedCornerShape(26.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tr("ОБЩЕЕ ВРЕМЯ", "TOTAL TIME", "GESAMTZEIT"), style = MaterialTheme.typography.labelMedium, color = Color(0xFFC9DFD0), fontWeight = FontWeight.SemiBold)
                                Text(formatTime(totalTime), style = MaterialTheme.typography.displaySmall, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.size(54.dp).clip(CircleShape).background(Color(0xFF2C7954)), contentAlignment = Alignment.Center) {
                                Icon(if (finished) Icons.Default.EmojiEvents else if (startedAt > 0L) Icons.Default.DirectionsRun else Icons.Default.Explore, null, tint = Color.White, modifier = Modifier.size(29.dp))
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.18f))
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(tr("ЧИСТОЕ ВРЕМЯ", "COURSE TIME", "LAUFZEIT"), style = MaterialTheme.typography.labelSmall, color = Color(0xFFC9DFD0))
                                Text(formatTime(elapsed), color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(tr("ШТРАФ", "PENALTY", "STRAFE"), style = MaterialTheme.typography.labelSmall, color = Color(0xFFC9DFD0))
                                Text("+$penalty ${tr("мин", "min", "Min")}", color = if (penalty > 0) Color(0xFFFFC1B8) else Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showSetup = true }, enabled = startedAt == 0L, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = ForestDark), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Route, null); Spacer(Modifier.width(6.dp)); Text(tr("Маршрут", "Course", "Strecke"))
                            }
                            OutlinedButton(onClick = { showResetConfirm = true }, border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
                                Icon(Icons.Default.Refresh, null); Spacer(Modifier.width(4.dp)); Text(tr("Сброс", "Reset", "Reset"))
                            }
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile(tr("КП пройдено", "CHECKPOINTS", "KONTROLLPUNKTE"), "$collected/$pointCount", Icons.Default.Flag, Modifier.weight(1f))
                    StatTile(tr("Осталось", "REMAINING", "ÜBRIG"), "${(pointCount - collected).coerceAtLeast(0)}", Icons.Default.Tour, Modifier.weight(1f))
                    StatTile(tr("Статус", "STATUS", "STATUS"), if (finished) tr("Финиш", "Done", "Fertig") else if (startedAt > 0L) tr("В пути", "Running", "Läuft") else tr("Готов", "Ready", "Bereit"), Icons.Default.Timeline, Modifier.weight(1f))
                }
            }

            item {
                Card(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tr("Отметка контрольного пункта", "Record a checkpoint", "Kontrollpunkt erfassen"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    when {
                                        finished -> tr("Забег завершён", "Course completed", "Lauf beendet")
                                        startedAt == 0L -> tr("Сначала отметьте старт", "Record START to begin", "Zuerst START erfassen")
                                        nextCheckpoint != null -> tr("Следующий по порядку: КП $nextCheckpoint", "Next in order: CP $nextCheckpoint", "Als Nächstes: KP $nextCheckpoint")
                                        else -> tr("Все КП пройдены — можно финишировать", "All checkpoints done — finish is available", "Alle Kontrollpunkte erfasst — Ziel möglich")
                                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(Icons.Default.Nfc, contentDescription = null, tint = Forest, modifier = Modifier.size(28.dp))
                        }
                        Button(onClick = scanner, enabled = !finished && (assignKey != null || allAssigned), modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Default.QrCodeScanner, null); Spacer(Modifier.width(10.dp))
                            Text(if (assignKey != null) tr("Сканировать метку для ${displayPoint(assignKey!!, language)}", "Scan tag for ${assignKey!!}", "Marke scannen für ${assignKey!!}") else tr("СКАНИРОВАТЬ QR-МЕТКУ", "SCAN QR CODE", "QR-CODE SCANNEN"), fontWeight = FontWeight.Bold)
                        }
                        Text(tr("Также можно просто поднести телефон к NFC-метке. GPS не используется.", "You can also tap the phone on an NFC tag. GPS is not used.", "Du kannst das Telefon auch an einen NFC-Tag halten. GPS wird nicht verwendet."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!allAssigned && startedAt == 0L && assignKey == null) {
                            Text(tr("Назначьте все метки в настройке маршрута, чтобы начать.", "Assign all tags in course setup before starting.", "Weise vor dem Start alle Marken in den Streckeneinstellungen zu."), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                        }
                        if (assignKey != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("Ожидается метка: ${displayPoint(assignKey!!, language)}", "Waiting for tag: ${assignKey!!}", "Warte auf Marke: ${assignKey!!}"), modifier = Modifier.weight(1f), color = Forest, fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { assignKey = null }) { Text(tr("Отмена", "Cancel", "Abbrechen")) }
                            }
                        }
                        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            item {
                Card(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Карта маршрута", "Course map", "Streckenkarte"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Icon(Icons.Default.FileOpen, null); Spacer(Modifier.width(4.dp)); Text(tr("Выбрать", "Choose", "Wählen")) }
                        }
                        if (mapUri != null) {
                            AsyncImage(model = mapUri, contentDescription = tr("Карта маршрута", "Course map", "Streckenkarte"), modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 270.dp).clip(RoundedCornerShape(14.dp)).clickable { showMap = true })
                            Text(tr("Нажмите на карту, чтобы открыть её крупнее.", "Tap the map to view it larger.", "Tippe auf die Karte, um sie zu vergrößern."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Surface(color = Mint, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(112.dp).clickable { picker.launch(arrayOf("image/*")) }) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Icon(Icons.Default.Map, null, tint = Forest, modifier = Modifier.size(30.dp))
                                    Text(tr("Добавить карту", "Add a map", "Karte hinzufügen"), color = Forest, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Последние отметки", "Recent records", "Letzte Markierungen"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("${visits.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (visits.isNotEmpty() && !finished) TextButton(onClick = {
                        val last = visits.last()
                        if (last.point != "START") {
                            visits = visits.dropLast(1)
                            persistRun()
                            message = tr("Последняя отметка отменена", "Last record undone", "Letzte Markierung rückgängig")
                        }
                    }) { Icon(Icons.Default.Undo, null); Text(tr("Отменить", "Undo", "Rückgängig")) }
                }
            }
            if (visits.isEmpty()) {
                item { Text(tr("Здесь появятся отметки СТАРТ, КП и ФИНИШ.", "START, checkpoints and FINISH will appear here.", "START, Kontrollpunkte und ZIEL erscheinen hier."), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            } else {
                items(visits.asReversed(), key = { "${it.point}_${it.at}" }) { visit ->
                    VisitRow(visit, language)
                }
            }
        }
    }

    if (showSetup) {
        Dialog(onDismissRequest = { showSetup = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxWidth(0.96f).heightIn(max = 780.dp), shape = RoundedCornerShape(26.dp), color = Canvas) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Настройка маршрута", "Course setup", "Strecke einrichten"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(tr("Назначьте метку каждому пункту", "Assign a tag to every point", "Weise jedem Punkt eine Marke zu"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { showSetup = false }) { Icon(Icons.Default.Close, null) }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tr("Контрольные пункты", "Checkpoints", "Kontrollpunkte"), fontWeight = FontWeight.SemiBold)
                                Text(tr("Количество точек между стартом и финишем", "Number of points between START and FINISH", "Anzahl der Punkte zwischen START und ZIEL"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { if (pointCount > 1) { pointCount--; codes = codes.filterKeys { it == "START" || it == "FINISH" || (it.startsWith("CP") && (it.removePrefix("CP").toIntOrNull() ?: 0) <= pointCount) }; persistSettings() } }) { Icon(Icons.Default.Remove, null) }
                            Text("$pointCount", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { if (pointCount < 50) { pointCount++; persistSettings() } }) { Icon(Icons.Default.Add, null) }
                        }
                    }
                    val assignedCount = routeKeys(pointCount).count { !codes[it].isNullOrBlank() }
                    val progress = assignedCount.toFloat() / (pointCount + 2).toFloat()
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Готовность маршрута", "Course readiness", "Streckenstatus"), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            Text("$assignedCount/${pointCount + 2}", color = Forest, fontWeight = FontWeight.Bold)
                        }
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape), color = Forest, trackColor = Color(0xFFDCE6DD))
                    }
                    OutlinedTextField(
                        value = setupSearch, onValueChange = { setupSearch = it }, modifier = Modifier.fillMaxWidth(),
                        singleLine = true, placeholder = { Text(tr("Найти КП…", "Find a checkpoint…", "Kontrollpunkt suchen…")) },
                        leadingIcon = { Icon(Icons.Default.Search, null) }, trailingIcon = { if (setupSearch.isNotEmpty()) IconButton(onClick = { setupSearch = "" }) { Icon(Icons.Default.Close, null) } },
                        shape = RoundedCornerShape(14.dp)
                    )
                    LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(min = 160.dp, max = 440.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        val filtered = routeKeys(pointCount).filter { key ->
                            val title = displayPoint(key, language)
                            setupSearch.isBlank() || title.contains(setupSearch, true) || key.contains(setupSearch, true) || codes[key].orEmpty().contains(setupSearch, true)
                        }
                        items(filtered, key = { it }) { key ->
                            val isSpecial = key == "START" || key == "FINISH"
                            val assigned = !codes[key].isNullOrBlank()
                            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(15.dp)) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (isSpecial) Mint else Color(0xFFF0F3F0)), contentAlignment = Alignment.Center) {
                                        Icon(if (key == "START") Icons.Default.Flag else if (key == "FINISH") Icons.Default.SportsScore else Icons.Default.Place, null, tint = Forest)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(displayPoint(key, language), fontWeight = FontWeight.SemiBold)
                                        Text(if (assigned) codes[key].orEmpty().take(22) else tr("Метка не назначена", "Tag not assigned", "Keine Marke zugewiesen"), style = MaterialTheme.typography.labelSmall, color = if (assigned) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (assigned) Icon(Icons.Default.CheckCircle, null, tint = Forest, modifier = Modifier.size(18.dp))
                                    TextButton(onClick = { assignKey = key; showSetup = false; message = tr("Отсканируйте метку для ${displayPoint(key, language)}", "Scan the tag for ${displayPoint(key, language)}", "Scanne die Marke für ${displayPoint(key, language)}"); scanner() }) {
                                        Text(if (assigned) tr("Заменить", "Change", "Ändern") else tr("Назначить", "Assign", "Zuweisen"))
                                    }
                                    if (assigned) IconButton(onClick = { codes = codes - key; persistSettings() }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.DeleteOutline, tr("Удалить метку", "Remove tag", "Marke entfernen"), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(19.dp)) }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showSetup = false }, modifier = Modifier.weight(1f)) { Text(tr("Закрыть", "Close", "Schließen")) }
                        Button(onClick = { showSetup = false; setupSearch = ""; persistSettings() }, modifier = Modifier.weight(1f)) { Text(tr("Готово", "Done", "Fertig")) }
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            icon = { Icon(Icons.Default.RestartAlt, null, tint = Forest) },
            title = { Text(tr("Начать новый забег?", "Start a new course?", "Neuen Lauf starten?")) },
            text = { Text(tr("Текущее время, штрафы и история отметок будут очищены. Назначенные метки маршрута сохранятся.", "Current time, penalties and record history will be cleared. Assigned course tags will remain.", "Zeit, Strafen und Verlauf werden gelöscht. Zugewiesene Streckenmarken bleiben erhalten.")) },
            confirmButton = { TextButton(onClick = {
                startedAt = 0L; finishedAt = 0L; visits = emptyList(); finished = false; assignKey = null
                persistRun(); activity.clearRunNotification(); message = tr("Готово к новому забегу", "Ready for a new course", "Bereit für einen neuen Lauf")
                showResetConfirm = false
            }) { Text(tr("Сбросить", "Reset", "Zurücksetzen"), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { showResetConfirm = false }) { Text(tr("Отмена", "Cancel", "Abbrechen")) } }
        )
    }

    if (showMap && mapUri != null) {
        Dialog(onDismissRequest = { showMap = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(0.88f), shape = RoundedCornerShape(20.dp), color = Color.Black) {
                Box {
                    AsyncImage(model = mapUri, contentDescription = "Course map", modifier = Modifier.fillMaxSize())
                    IconButton(onClick = { showMap = false }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)) { Icon(Icons.Default.Close, null, tint = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(icon, null, tint = Forest, modifier = Modifier.size(19.dp))
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun VisitRow(visit: Visit, language: String) {
    val title = displayPoint(visit.point, language)
    val time = remember(visit.at) { SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(visit.at)) }
    Card(shape = RoundedCornerShape(15.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Mint), contentAlignment = Alignment.Center) {
                Icon(if (visit.point == "START") Icons.Default.Flag else if (visit.point == "FINISH") Icons.Default.SportsScore else Icons.Default.Place, null, tint = Forest, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text("${visit.source} • $time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (visit.penalty > 0) Surface(color = Color(0xFFFFE7E3), shape = RoundedCornerShape(20.dp)) {
                Text("+${visit.penalty} ${if (language == "en") "min" else if (language == "de") "Min" else "мин"}", modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = Color(0xFFAD2E22), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            } else Icon(Icons.Default.CheckCircle, null, tint = Forest, modifier = Modifier.size(19.dp))
        }
    }
}
