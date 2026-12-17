package com.checkpoint.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.NdefRecord
import android.nfc.tech.Ndef
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

class MainActivity : ComponentActivity() {
    private var onNfcRead: ((String) -> Unit)? = null
    private var nfcAdapter: NfcAdapter? = null
    private var nfcPendingIntent: PendingIntent? = null
    private var nfcIntentFilters: Array<IntentFilter>? = null
    private var toneGenerator: ToneGenerator? = null

    fun playFeedback(vibrate: Boolean, sound: Boolean) {
        if (vibrate) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(VibratorManager::class.java).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                if (vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createOneShot(55, VibrationEffect.DEFAULT_AMPLITUDE))
            } catch (_: Exception) { }
        }
        if (sound) {
            try {
                if (toneGenerator == null) toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65)
                toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
            } catch (_: Exception) { }
        }
    }

    override fun onDestroy() {
        try { toneGenerator?.release() } catch (_: Exception) { }
        toneGenerator = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        val dispatchIntent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        nfcPendingIntent = PendingIntent.getActivity(this, 0, dispatchIntent, pendingFlags)
        nfcIntentFilters = arrayOf(
            IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED)
        )
        setContent {
            val themePref = getSharedPreferences("super_orienteer", Context.MODE_PRIVATE).getString("theme", "system") ?: "system"
            val useDark = themePref == "dark" || (themePref == "system" && (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
            val themeStyle = getSharedPreferences("super_orienteer", Context.MODE_PRIVATE).getString("theme_style", "forest") ?: "forest"
            val accent = when (themeStyle) {
                "ocean" -> Color(0xFF167D9A)
                "violet" -> Color(0xFF7652A5)
                "sunset" -> Color(0xFFB85D3B)
                "rose" -> Color(0xFFB84C78)
                "amber" -> Color(0xFF9A6A12)
                "midnight" -> Color(0xFF465D9A)
                "mint" -> Color(0xFF328879)
                "coral" -> Color(0xFFD05E54)
                "graphite" -> Color(0xFF59636E)
                else -> Forest
            }
            MaterialTheme(
                colorScheme = if (useDark) darkColorScheme(
                    primary = when (themeStyle) { "ocean" -> Color(0xFF72CDE0); "violet" -> Color(0xFFC5A6F0); "sunset" -> Color(0xFFFFB18D); "rose" -> Color(0xFFFFA9C9); "amber" -> Color(0xFFFFD27A); "midnight" -> Color(0xFFA9B9F5); "mint" -> Color(0xFF8FE0CE); "coral" -> Color(0xFFFFA69D); "graphite" -> Color(0xFFC1CAD3); else -> Color(0xFF75C99A) }, onPrimary = Color(0xFF092417),
                    secondary = Color(0xFF9BCDAE), background = Color(0xFF101A14),
                    surface = Color(0xFF1B2921), surfaceVariant = Color(0xFF293A30),
                    onSurface = Color(0xFFE7F0E9), error = Color(0xFFFFB4AB)
                ) else lightColorScheme(
                    primary = accent, onPrimary = Color.White, secondary = accent.copy(alpha = 0.72f),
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
        // Handle a tag if Android delivered it through foreground dispatch on launch.
        intent?.let(::handleNfcIntent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Статистика забега", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    fun updateRunNotification(elapsed: Long, collected: Int, total: Int, penalty: Int, next: Int?) {
        val nextText = next?.let { " • Следующий КП $it" } ?: " • Можно финишировать"
        val text = "Время ${formatTime(elapsed + penalty * 60L)} • КП $collected/$total$nextText • Штраф +$penalty мин"
        val openIntent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openFlags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val openPendingIntent = PendingIntent.getActivity(this, 42, openIntent, openFlags)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentIntent(openPendingIntent)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("SuperOrienteering — прохождение")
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
        val adapter = nfcAdapter ?: return
        if (!adapter.isEnabled) return
        try {
            // Foreground dispatch routes scanned tags directly back to this activity
            // instead of letting Android show its generic "tag scanned" notification.
            val pending = nfcPendingIntent ?: return
            adapter.enableForegroundDispatch(this, pending, nfcIntentFilters, null)
        } catch (_: Exception) {
            // NFC may be unavailable temporarily; the UI remains usable with QR scanning.
        }
    }

    override fun onPause() {
        try { nfcAdapter?.disableForegroundDispatch(this) } catch (_: Exception) { }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNfcIntent(intent)
    }

    private fun handleNfcIntent(intent: Intent?) {
        if (intent == null) return
        val tag: Tag? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG, Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(NfcAdapter.EXTRA_TAG)
        }
        if (tag != null) dispatchTag(tag)
    }

    private fun dispatchTag(tag: Tag) {
        val value = readNfcValue(tag)
        runOnUiThread {
            onNfcRead?.invoke(value)
        }
    }

    private fun readNfcValue(tag: Tag): String {
        try {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                try {
                    ndef.connect()
                    val records = ndef.ndefMessage?.records.orEmpty()
                    for (record in records) {
                        val decoded = decodeNdefRecord(record)
                        if (!decoded.isNullOrBlank()) return decoded.trim()
                    }
                } finally {
                    try { ndef.close() } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }

        // UID is a stable fallback for tags that do not contain an NDEF text record.
        return tag.id.joinToString("") { "%02X".format(it) }
    }

    private fun decodeNdefRecord(record: NdefRecord): String? {
        if (record.tnf == NdefRecord.TNF_WELL_KNOWN &&
            record.type.contentEquals(NdefRecord.RTD_TEXT)) {
            val payload = record.payload
            if (payload.isEmpty()) return null
            val status = payload[0].toInt() and 0xFF
            val languageLength = status and 0x3F
            val isUtf16 = (status and 0x80) != 0
            val charset = if (isUtf16) Charsets.UTF_16 else Charsets.UTF_8
            val textStart = 1 + languageLength
            if (textStart > payload.size) return null
            return String(payload, textStart, payload.size - textStart, charset)
        }
        // Also accept plain MIME/URI records containing UTF-8 text.
        return record.payload?.takeIf { it.isNotEmpty() }?.let {
            String(it, Charsets.UTF_8).trim().trim { it.code == 0 }
        }
    }
}

private fun formatTime(seconds: Long): String =
    "%02d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)

private fun routeKeys(count: Int): List<String> =
    listOf("START") + (1..count).map { "CP%02d".format(it) } + listOf("FINISH")

private fun displayPoint(key: String, language: String): String = when (key) {
    "START" -> when (language) { "en" -> "START"; "de" -> "START"; "es" -> "INICIO"; "fr" -> "DÉPART"; "it" -> "PARTENZA"; "nl" -> "START"; "pl" -> "START"; "pt" -> "INÍCIO"; else -> "СТАРТ" }
    "FINISH" -> when (language) { "en" -> "FINISH"; "de" -> "ZIEL"; "es" -> "META"; "fr" -> "ARRIVÉE"; "it" -> "ARRIVO"; "nl" -> "FINISH"; "pl" -> "META"; "pt" -> "CHEGADA"; else -> "ФИНИШ" }
    else -> key.removePrefix("CP").toIntOrNull()?.let { number -> when (language) { "en" -> "CP $number"; "de" -> "KP $number"; "es" -> "PC $number"; "fr" -> "PC $number"; "it" -> "PC $number"; "nl" -> "CP $number"; "pl" -> "PK $number"; "pt" -> "PC $number"; else -> "КП $number" } } ?: key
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
    fun tr(ru: String, en: String, de: String): String = when (language) {
        "ru" -> ru
        "de" -> de
        "es" -> when (ru) {
            "СТАРТ" -> "INICIO"; "ФИНИШ" -> "META"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "TIEMPO TOTAL"; "Карта маршрута" -> "Mapa del recorrido"
            "Последние отметки" -> "Registros recientes"; "Настройка маршрута" -> "Configurar recorrido"
            "Количество точек между стартом и финишем" -> "Puntos entre inicio y meta"
            "Готово" -> "Listo"; "Закрыть" -> "Cerrar"; "Отмена" -> "Cancelar"
            else -> en
        }
        "fr" -> when (ru) {
            "СТАРТ" -> "DÉPART"; "ФИНИШ" -> "ARRIVÉE"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "TEMPS TOTAL"; "Карта маршрута" -> "Carte du parcours"
            "Последние отметки" -> "Derniers pointages"; "Настройка маршрута" -> "Configurer le parcours"
            "Готово" -> "Terminé"; "Закрыть" -> "Fermer"; "Отмена" -> "Annuler"
            else -> en
        }
        "it" -> when (ru) {
            "СТАРТ" -> "PARTENZA"; "ФИНИШ" -> "ARRIVO"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "TEMPO TOTALE"; "Карта маршрута" -> "Mappa del percorso"
            "Последние отметки" -> "Registrazioni recenti"; "Настройка маршрута" -> "Configura percorso"
            "Готово" -> "Fatto"; "Закрыть" -> "Chiudi"; "Отмена" -> "Annulla"
            else -> en
        }
        "nl" -> when (ru) {
            "СТАРТ" -> "START"; "ФИНИШ" -> "FINISH"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "TOTALE TIJD"; "Карта маршрута" -> "Parcourskaart"
            "Последние отметки" -> "Recente registraties"; "Настройка маршрута" -> "Parcours instellen"
            "Готово" -> "Klaar"; "Закрыть" -> "Sluiten"; "Отмена" -> "Annuleren"
            else -> en
        }
        "pl" -> when (ru) {
            "СТАРТ" -> "START"; "ФИНИШ" -> "META"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "ŁĄCZNY CZAS"; "Карта маршрута" -> "Mapa trasy"
            "Последние отметки" -> "Ostatnie wpisy"; "Настройка маршрута" -> "Ustaw trasę"
            "Готово" -> "Gotowe"; "Закрыть" -> "Zamknij"; "Отмена" -> "Anuluj"
            else -> en
        }
        "pt" -> when (ru) {
            "СТАРТ" -> "INÍCIO"; "ФИНИШ" -> "CHEGADA"; "мин" -> "min"
            "ОБЩЕЕ ВРЕМЯ" -> "TEMPO TOTAL"; "Карта маршрута" -> "Mapa do percurso"
            "Последние отметки" -> "Registos recentes"; "Настройка маршрута" -> "Configurar percurso"
            "Готово" -> "Concluído"; "Закрыть" -> "Fechar"; "Отмена" -> "Cancelar"
            else -> en
        }
        else -> en
    }

    var mapUri by remember { mutableStateOf(prefs.getString("map_uri", null)) }
    var pointCount by remember { mutableIntStateOf(prefs.getInt("point_count", 8).coerceIn(1, 50)) }
    var pointCountInput by remember { mutableStateOf(pointCount.toString()) }
    var checkpointOrder by remember {
        mutableStateOf(prefs.getString("checkpoint_order", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.filter { it in 1..pointCount }.distinct().let { saved ->
            (saved + (1..pointCount).filterNot { it in saved }).toList()
        })
    }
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
    var penaltyPerMistake by remember { mutableIntStateOf(prefs.getInt("penalty_per_mistake", 1).coerceIn(0, 60)) }
    var actionButton by remember { mutableStateOf(prefs.getString("timer_action", "stats") ?: "stats") }
    var themeMode by remember { mutableStateOf(prefs.getString("theme", "system") ?: "system") }
    var selectedTab by remember { mutableStateOf("home") }
    var penaltyMode by remember { mutableStateOf(prefs.getString("penalty_mode", "time") ?: "time") }
    var fixedPenaltyMinutes by remember { mutableIntStateOf(prefs.getInt("fixed_penalty_minutes", 5).coerceIn(0, 180)) }
    var requireStartButton by remember { mutableStateOf(prefs.getBoolean("require_start_button", true)) }
    var startReady by remember { mutableStateOf(false) }
    var disqualified by remember { mutableStateOf(prefs.getBoolean("run_disqualified", false)) }
    var keepScreenOn by remember { mutableStateOf(prefs.getBoolean("keep_screen_on", true)) }
    var vibrationEnabled by remember { mutableStateOf(prefs.getBoolean("vibration_enabled", true)) }
    var soundEnabled by remember { mutableStateOf(prefs.getBoolean("sound_enabled", true)) }
    var confirmReset by remember { mutableStateOf(prefs.getBoolean("confirm_reset", true)) }
    var drawerGesture by remember { mutableStateOf(prefs.getString("drawer_open", "button") ?: "button") }
    var drawerWidthDp by remember { mutableIntStateOf(prefs.getInt("drawer_width_dp", 64).let { if (it > 80 || it < 56) 64 else it.coerceIn(56, 80) }) }
    var drawerPosition by remember { mutableStateOf(prefs.getString("drawer_position", "left") ?: "left") }
    var drawerOpen by remember { mutableStateOf(false) }
    var themeStyle by remember { mutableStateOf(prefs.getString("theme_style", "forest") ?: "forest") }
    val scope = rememberCoroutineScope()
    var showOnboarding by remember { mutableStateOf(!prefs.getBoolean("onboarding_done", false)) }
    var showAccount by remember { mutableStateOf(false) }
    var cloudAccount by remember { mutableStateOf(SupabaseRepository.currentAccount(activity)) }
    var achievementKeys by remember { mutableStateOf(prefs.getStringSet("achievements", emptySet())?.toSet() ?: emptySet()) }
    var completedRuns by remember { mutableIntStateOf(prefs.getInt("completed_runs", 0)) }
    var totalRunSeconds by remember { mutableLongStateOf(prefs.getLong("total_run_seconds", 0L)) }
    var totalCheckpoints by remember { mutableIntStateOf(prefs.getInt("total_checkpoints", 0)) }
    var bestRunSeconds by remember { mutableLongStateOf(prefs.getLong("best_run_seconds", 0L)) }
    var totalPenaltyMinutes by remember { mutableIntStateOf(prefs.getInt("total_penalty_minutes", 0)) }
    var cleanRuns by remember { mutableIntStateOf(prefs.getInt("clean_runs", 0)) }

    // SO navigation: Back closes the most local surface first, then returns to Home.
    BackHandler(enabled = drawerOpen || showSetup || showAccount || showMap || assignKey != null || selectedTab != "home") {
        when {
            drawerOpen -> drawerOpen = false
            showSetup -> showSetup = false
            showAccount -> showAccount = false
            showMap -> showMap = false
            assignKey != null -> assignKey = null
            selectedTab != "home" -> selectedTab = "home"
        }
    }

    fun persistSettings() {
        prefs.edit().putString("lang", language).putString("map_uri", mapUri)
            .putInt("point_count", pointCount).putInt("penalty_per_mistake", penaltyPerMistake)
            .putString("timer_action", actionButton).putString("theme", themeMode)
            .putString("penalty_mode", penaltyMode).putInt("fixed_penalty_minutes", fixedPenaltyMinutes)
            .putBoolean("require_start_button", requireStartButton).putBoolean("keep_screen_on", keepScreenOn)
            .putBoolean("vibration_enabled", vibrationEnabled).putBoolean("sound_enabled", soundEnabled)
            .putBoolean("confirm_reset", confirmReset).putString("drawer_open", drawerGesture)
            .putInt("drawer_width_dp", drawerWidthDp).putString("drawer_position", drawerPosition).putString("theme_style", themeStyle).putString("checkpoint_order", checkpointOrder.joinToString(","))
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
        activity.playFeedback(vibrationEnabled, soundEnabled)
        val nextUnassigned = routeKeys(pointCount).firstOrNull { codes[it].isNullOrBlank() }
        assignKey = nextUnassigned
        persistSettings()
        message = if (nextUnassigned != null)
            tr("Метка назначена: ${displayPoint(key, language)}. Следующая: ${displayPoint(nextUnassigned, language)}", "Tag assigned: ${key}. Next: ${nextUnassigned}", "Marke zugewiesen: ${key}. Nächste: ${nextUnassigned}")
        else tr("Все метки маршрута назначены.", "All course tags are assigned.", "Alle Streckenmarken sind zugewiesen.")
    }

    fun processCode(raw: String, source: String) {
        if (finished || disqualified) { message = tr("Забег уже завершён. Сбросьте его для нового старта.", "This course is finished. Reset to start again.", "Der Lauf ist beendet. Zum Neustart zurücksetzen."); return }
        val code = raw.trim()
        if (code.isBlank()) { message = tr("Пустая метка", "Empty tag", "Leere Marke"); return }
        val key = codes.entries.firstOrNull { it.value.equals(code, true) }?.key
        if (key == null) { message = tr("Метка не назначена этому маршруту", "This tag is not assigned to this course", "Diese Marke ist dieser Strecke nicht zugewiesen"); return }
        if (visits.any { it.point == key }) { message = tr("${displayPoint(key, language)} уже отмечена", "${key} has already been recorded", "${key} wurde bereits erfasst"); return }
        if (startedAt == 0L && key != "START") { message = tr("Сначала отметьте СТАРТ", "Record START first", "Zuerst START markieren"); return }
        if (key == "START") {
            if (requireStartButton && !startReady) { message = tr("Сначала нажмите «Начать забег»", "Press Start course first", "Drücke zuerst Lauf starten"); return }
            startedAt = System.currentTimeMillis()
            visits = visits + Visit("START", source, startedAt, 0)
            activity.playFeedback(vibrationEnabled, soundEnabled)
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
            activity.playFeedback(vibrationEnabled, soundEnabled)
            finished = true
            val runSeconds = ((finishedAt - startedAt) / 1000).coerceAtLeast(0)
            completedRuns += 1
            val scoredRunSeconds = runSeconds + visits.sumOf { it.penalty } * 60L
            totalRunSeconds += scoredRunSeconds
            if (bestRunSeconds == 0L || scoredRunSeconds < bestRunSeconds) bestRunSeconds = scoredRunSeconds
            totalPenaltyMinutes += visits.sumOf { it.penalty }
            totalCheckpoints += pointCount
            val clean = visits.sumOf { it.penalty } == 0
            if (clean) cleanRuns += 1
            val newAchievements = achievementKeys.toMutableSet()
            newAchievements.add("first_finish")
            if (completedRuns >= 5) newAchievements.add("five_courses")
            if (totalCheckpoints >= 50) newAchievements.add("fifty_points")
            if (totalCheckpoints >= 100) newAchievements.add("explorer")
            if (clean) newAchievements.add("clean_run")
            if (pointCount >= 10) newAchievements.add("ten_points")
            if (completedRuns >= 10) newAchievements.add("ten_courses")
            if (totalCheckpoints >= 100) newAchievements.add("hundred_points")
            if (cleanRuns >= 3) newAchievements.add("three_clean")
            if (pointCount >= 20) newAchievements.add("long_course")
            if (completedRuns >= 3) newAchievements.add("early_bird")
            if (totalPenaltyMinutes >= 10) newAchievements.add("penalty_veteran")
            achievementKeys = newAchievements
            prefs.edit().putInt("completed_runs", completedRuns).putLong("total_run_seconds", totalRunSeconds)
                .putLong("best_run_seconds", bestRunSeconds).putInt("total_penalty_minutes", totalPenaltyMinutes)
                .putInt("total_checkpoints", totalCheckpoints).putInt("clean_runs", cleanRuns)
                .putStringSet("achievements", achievementKeys).apply()
            persistRun()
            // Upload the completed course when signed in. Guest data remains local otherwise.
            if (cloudAccount != null) {
                val runId = java.util.UUID.randomUUID().toString()
                val runVisits = JSONArray().apply { visits.forEach { v -> put(JSONObject().put("point", v.point).put("source", v.source).put("at", v.at).put("penalty", v.penalty)) } }
                val runPayload = JSONObject().put("visits", runVisits).put("point_count", pointCount)
                    .put("checkpoint_order", JSONArray(checkpointOrder)).put("language", language)
                val elapsedMs = (finishedAt - startedAt).coerceAtLeast(0L)
                val penaltyMs = visits.sumOf { it.penalty }.toLong() * 60_000L
                val unlocked = achievementKeys.toSet()
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            SupabaseRepository.uploadRun(activity, runId, elapsedMs, penaltyMs,
                                visits.count { it.point.startsWith("CP") }, pointCount, "completed", runPayload, startedAt, finishedAt)
                            SupabaseRepository.uploadAchievements(activity, unlocked)
                        }
                    } catch (e: Exception) {
                        message = tr("Результат сохранён на устройстве. Облачная синхронизация не удалась: ${e.message}", "Result saved on device. Cloud sync failed: ${e.message}", "Ergebnis lokal gespeichert. Cloud-Synchronisierung fehlgeschlagen: ${e.message}")
                    }
                }
            }
            activity.clearRunNotification()
            message = tr("Финиш! Результат сохранён.", "Finished! Result saved.", "Ziel! Ergebnis gespeichert.")
            return
        }
        val number = key.removePrefix("CP").toIntOrNull()
        if (number == null || number !in 1..pointCount) { message = tr("КП не входит в текущий маршрут", "Checkpoint is not part of this course", "Kontrollpunkt gehört nicht zu dieser Strecke"); return }
        val visitedNumbers = visits.mapNotNull { visit ->
            if (visit.point.startsWith("CP")) visit.point.removePrefix("CP").toIntOrNull() else null
        }.toSet()
        val expected = checkpointOrder.firstOrNull { it !in visitedNumbers }
        val wrongOrder = number != expected
        if (wrongOrder && penaltyMode == "disqualify") {
            disqualified = true
            finished = true
            prefs.edit().putBoolean("run_disqualified", true).apply()
            message = tr("Дисквалификация: нарушен порядок КП.", "Disqualified: checkpoint order was violated.", "Disqualifiziert: falsche Kontrollpunktreihenfolge.")
            persistRun()
            activity.clearRunNotification()
            return
        }
        val penaltyMinutes = if (!wrongOrder || penaltyMode == "warning") 0 else if (penaltyMode == "fixed") fixedPenaltyMinutes else penaltyPerMistake
        val timestamp = System.currentTimeMillis()
        visits = visits + Visit(key, source, timestamp, penaltyMinutes)
        activity.playFeedback(vibrationEnabled, soundEnabled)
        persistRun()
        message = if (wrongOrder && penaltyMode == "warning") tr("Предупреждение: нарушен порядок КП.", "Warning: checkpoint order was violated.", "Warnung: falsche Kontrollpunktreihenfolge.") else if (penaltyMinutes > 0)
            tr("Неверный порядок КП. Добавлен штраф +$penaltyMinutes мин.", "Checkpoint out of order. +$penaltyMinutes minute penalty.", "Falsche Reihenfolge. +$penaltyMinutes Minuten Strafe.")
        else tr("${displayPoint(key, language)} отмечена", "${key} recorded", "${key} erfasst")
    }

    val latestNfcHandler by rememberUpdatedState(newValue = { value: String ->
        if (currentAssignKey != null) bindCode(value) else processCode(value, "NFC")
    })
    SideEffect {
        setNfcListener { value -> latestNfcHandler(value) }
        if (keepScreenOn && startedAt > 0L && !finished) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    LaunchedEffect(startedAt, finished, visits, pointCount) {
        while (true) {
            now = System.currentTimeMillis()
            if (startedAt > 0L && !finished) {
                val elapsedSeconds = ((now - startedAt) / 1000).coerceAtLeast(0)
                activity.updateRunNotification(elapsedSeconds, visits.count { it.point.startsWith("CP") }, pointCount, visits.sumOf { it.penalty }, checkpointOrder.firstOrNull { n -> visits.none { it.point == "CP%02d".format(n) } })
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
    val nextCheckpoint = checkpointOrder.firstOrNull { n -> visits.none { it.point == "CP%02d".format(n) } }

    val skillScore = (completedRuns * 8 + totalCheckpoints * 2 + cleanRuns * 5 + achievementKeys.size * 3).coerceIn(0, 100)
    val skillRank = when {
        skillScore >= 90 -> tr("Легенда леса 🌲", "Forest legend 🌲", "Waldlegende 🌲")
        skillScore >= 70 -> tr("Повелитель компаса 🧭", "Compass master 🧭", "Kompass-Meister 🧭")
        skillScore >= 45 -> tr("Следопыт с опытом 🦊", "Experienced tracker 🦊", "Erfahrener Fährtenleser 🦊")
        skillScore >= 20 -> tr("Уверенный грибник 🍄", "Confident mushroom hunter 🍄", "Sicherer Pilzsammler 🍄")
        else -> tr("Турист, который ищет старт 🚶", "Hiker still looking for START 🚶", "Wanderer sucht noch den START 🚶")
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { drawerOpen = !drawerOpen }) {
                        Icon(Icons.Default.Menu, contentDescription = tr("Открыть меню", "Open menu", "Menü öffnen"))
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("SuperOrienteering", fontWeight = FontWeight.Bold)
                        Text(tr("СПОРТИВНОЕ ОРИЕНТИРОВАНИЕ", "ORIENTEERING", "ORIENTIERUNGSLAUF"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        if (selectedTab == "home") {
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
                                IconButton(onClick = {
                                    when (actionButton) {
                                        "achievements" -> selectedTab = "achievements"
                                        "map" -> if (mapUri != null) showMap = true else message = tr("Сначала добавьте карту маршрута", "Add a course map first", "Füge zuerst eine Streckenkarte hinzu")
                                        "help" -> showOnboarding = true
                                        else -> selectedTab = "stats"
                                    }
                                }) {
                                    Icon(
                                        when (actionButton) { "achievements" -> Icons.Default.EmojiEvents; "map" -> Icons.Default.Map; "help" -> Icons.Default.HelpOutline; else -> Icons.Default.Insights },
                                        contentDescription = tr("Быстрое действие", "Quick action", "Schnellaktion"),
                                        tint = Color.White, modifier = Modifier.size(29.dp)
                                    )
                                }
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
                            OutlinedButton(onClick = { selectedTab = "route" }, enabled = startedAt == 0L, contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White), border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.55f))) {
                                Icon(Icons.Default.Route, null, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Маршрут", "Course", "Strecke"), style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(onClick = { if (confirmReset) showResetConfirm = true else { startedAt = 0L; finishedAt = 0L; visits = emptyList(); finished = false; disqualified = false; startReady = false; prefs.edit().putBoolean("run_disqualified", false).apply(); persistRun(); activity.clearRunNotification(); message = tr("Готово к новому забегу", "Ready for a new course", "Bereit für einen neuen Lauf") } }, border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)) {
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
                    StatTile(tr("Статус", "STATUS", "STATUS"), if (disqualified) tr("Снят", "Disqualified", "Disqualifiziert") else if (finished) tr("Финиш", "Done", "Fertig") else if (startedAt > 0L) tr("В пути", "Running", "Läuft") else tr("Готов", "Ready", "Bereit"), Icons.Default.Timeline, Modifier.weight(1f))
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
                                        disqualified -> tr("Дисквалификация", "Disqualified", "Disqualifiziert")
                                        finished -> tr("Забег завершён", "Course completed", "Lauf beendet")
                                        startedAt == 0L -> tr("Сначала отметьте старт", "Record START to begin", "Zuerst START erfassen")
                                        nextCheckpoint != null -> tr("Следующий по порядку: КП $nextCheckpoint", "Next in order: CP $nextCheckpoint", "Als Nächstes: KP $nextCheckpoint")
                                        else -> tr("Все КП пройдены — можно финишировать", "All checkpoints done — finish is available", "Alle Kontrollpunkte erfasst — Ziel möglich")
                                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(Icons.Default.Nfc, contentDescription = null, tint = Forest, modifier = Modifier.size(28.dp))
                        }
                        if (assignKey == null && allAssigned && startedAt == 0L && requireStartButton) {
                            Button(onClick = { startReady = true; message = tr("Готово! Теперь отметь метку СТАРТ.", "Ready! Now scan the START tag.", "Bereit! Scanne jetzt START.") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(15.dp)) {
                                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(tr("Начать забег", "Start course", "Lauf starten"), fontWeight = FontWeight.Bold)
                            }
                        }
                        Button(onClick = scanner, enabled = !finished && !disqualified && (assignKey != null || (allAssigned && (!requireStartButton || startReady || startedAt > 0L))), modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Default.QrCodeScanner, null); Spacer(Modifier.width(10.dp))
                            Text(if (assignKey != null) tr("Сканировать метку для ${displayPoint(assignKey!!, language)}", "Scan tag for ${assignKey!!}", "Marke scannen für ${assignKey!!}") else tr("СКАНИРОВАТЬ QR-МЕТКУ", "SCAN QR CODE", "QR-CODE SCANNEN"), fontWeight = FontWeight.Bold)
                        }
                        Text(tr("Также можно просто поднести телефон к NFC-метке. GPS не используется.", "You can also tap the phone on an NFC tag. GPS is not used.", "Du kannst das Telefon auch an einen NFC-Tag halten. GPS wird nicht verwendet."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!allAssigned && startedAt == 0L && assignKey == null) {
                            Text(tr("Назначьте все метки в настройке маршрута, чтобы начать.", "Assign all tags in course setup before starting.", "Weise vor dem Start alle Marken in den Streckeneinstellungen zu."), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                        }
                        if (assignKey != null) {
                            Text(tr("Режим назначения: после каждой метки автоматически выбирается следующий свободный пункт. Сканер запускается вручную.", "Assignment mode: the next unassigned point is selected automatically. Open the scanner manually.", "Zuweisungsmodus: Der nächste freie Punkt wird automatisch gewählt. Scanner manuell öffnen."), style = MaterialTheme.typography.bodySmall, color = Forest)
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
        } else if (selectedTab == "settings") {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item { Text(tr("Настройки", "Settings", "Einstellungen"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
                item {
                    SettingsSection(tr("Язык интерфейса", "App language", "App-Sprache")) {
                        val languages = listOf("ru" to "Русский", "en" to "English", "de" to "Deutsch", "es" to "Español", "fr" to "Français", "it" to "Italiano", "nl" to "Nederlands", "pl" to "Polski", "pt" to "Português")
                        languages.chunked(3).forEach { group -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { group.forEach { (code,label) -> FilterChip(selected = language == code, onClick = { language = code; persistSettings() }, label = { Text(label) }) } } }
                    }
                }
                item {
                    SettingsSection(tr("Оформление", "Appearance", "Darstellung")) {
                        listOf("system" to tr("Системная", "System", "System"), "light" to tr("Светлая", "Light", "Hell"), "dark" to tr("Тёмная", "Dark", "Dunkel")).forEach { (key,label) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { themeMode = key; persistSettings(); activity.recreate() }) { RadioButton(selected = themeMode == key, onClick = { themeMode = key; persistSettings(); activity.recreate() }); Text(label) }
                        }
                        Text(tr("Цветовой стиль", "Color style", "Farbstil"), fontWeight = FontWeight.SemiBold)
                        listOf(
                            "forest" to tr("Лесной", "Forest", "Wald"), "ocean" to tr("Океан", "Ocean", "Ozean"),
                            "violet" to tr("Фиолетовый", "Violet", "Violett"), "sunset" to tr("Закат", "Sunset", "Sonnenuntergang"),
                            "rose" to tr("Розовый", "Rose", "Rosa"), "amber" to tr("Янтарный", "Amber", "Bernstein"),
                            "midnight" to tr("Полночь", "Midnight", "Mitternacht"), "mint" to tr("Мята", "Mint", "Minze"),
                            "coral" to tr("Коралловый", "Coral", "Koralle"), "graphite" to tr("Графит", "Graphite", "Graphit")
                        ).forEach { (key,label) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { themeStyle = key; persistSettings(); activity.recreate() }) { RadioButton(selected = themeStyle == key, onClick = { themeStyle = key; persistSettings(); activity.recreate() }); Text(label) }
                        }
                    }
                }
                item {
                    SettingsSection(tr("Штрафы", "Penalties", "Strafen")) {
                        listOf("time" to tr("Добавлять минуты за ошибку", "Add minutes per mistake", "Minuten pro Fehler"), "fixed" to tr("Фиксированный штраф", "Fixed penalty", "Feste Strafe"), "warning" to tr("Только предупреждение", "Warning only", "Nur Warnung"), "disqualify" to tr("Снимать с дистанции", "Disqualify from course", "Disqualifizieren")).forEach { (key,label) ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { penaltyMode = key; persistSettings() }) { RadioButton(selected = penaltyMode == key, onClick = { penaltyMode = key; persistSettings() }); Text(label) }
                        }
                        if (penaltyMode == "time") PenaltyStepper(tr("Минут за ошибку", "Minutes per mistake", "Minuten pro Fehler"), penaltyPerMistake, { penaltyPerMistake = (penaltyPerMistake - 1).coerceAtLeast(0); persistSettings() }, { penaltyPerMistake = (penaltyPerMistake + 1).coerceAtMost(60); persistSettings() })
                        if (penaltyMode == "fixed") PenaltyStepper(tr("Фиксированный штраф, минут", "Fixed penalty, minutes", "Feste Strafe, Minuten"), fixedPenaltyMinutes, { fixedPenaltyMinutes = (fixedPenaltyMinutes - 1).coerceAtLeast(0); persistSettings() }, { fixedPenaltyMinutes = (fixedPenaltyMinutes + 1).coerceAtMost(180); persistSettings() })
                        Text(tr("При дисквалификации текущий забег завершается без зачёта результата. Для следующей попытки потребуется сброс.", "Disqualification ends the current run without a valid result. Reset to try again.", "Eine Disqualifikation beendet den Lauf ohne Wertung."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    SettingsSection(tr("Правила забега", "Course behavior", "Laufverhalten")) {
                        SettingSwitch(tr("Показывать кнопку «Начать забег» после назначения меток", "Show Start button after assigning tags", "Start-Schaltfläche nach Zuweisung anzeigen"), requireStartButton) { requireStartButton = it; persistSettings() }
                        SettingSwitch(tr("Не выключать экран во время забега", "Keep screen on during a run", "Bildschirm während des Laufs eingeschaltet lassen"), keepScreenOn) { keepScreenOn = it; persistSettings() }
                        SettingSwitch(tr("Подтверждать сброс забега", "Confirm run reset", "Zurücksetzen bestätigen"), confirmReset) { confirmReset = it; persistSettings() }
                    }
                }
                item {
                    SettingsSection(tr("Звуки и уведомления", "Sounds and notifications", "Töne und Benachrichtigungen")) {
                        SettingSwitch(tr("Звуковые сигналы", "Sound effects", "Töne"), soundEnabled) { soundEnabled = it; persistSettings() }
                        SettingSwitch(tr("Вибрация", "Vibration", "Vibration"), vibrationEnabled) { vibrationEnabled = it; persistSettings() }
                    }
                }
                item {
                    SettingsSection(tr("Навигация", "Navigation", "Navigation")) {
                        Text(tr("Толщина панели: ${drawerWidthDp} dp", "Panel thickness: ${drawerWidthDp} dp", "Panelbreite: ${drawerWidthDp} dp"), fontWeight = FontWeight.SemiBold)
                        Slider(value = drawerWidthDp.toFloat(), onValueChange = { drawerWidthDp = it.toInt() }, valueRange = 56f..80f, steps = 11, onValueChangeFinished = { persistSettings() })
                        Text(tr("Положение меню", "Menu position", "Menüposition"), fontWeight = FontWeight.SemiBold)
                        listOf("left" to tr("Слева", "Left", "Links"), "right" to tr("Справа", "Right", "Rechts"), "top" to tr("Сверху", "Top", "Oben"), "bottom" to tr("Снизу", "Bottom", "Unten")).forEach { (key, label) ->
                            Row(Modifier.fillMaxWidth().clickable { drawerPosition = key; persistSettings() }, verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = drawerPosition == key, onClick = { drawerPosition = key; persistSettings() }); Text(label) }
                        }
                        Text(tr("Действие круглой кнопки рядом с таймером", "Timer shortcut action", "Aktion der Timer-Taste"), fontWeight = FontWeight.SemiBold)
                        listOf("stats" to tr("Статистика", "Statistics", "Statistik"), "achievements" to tr("Достижения", "Achievements", "Erfolge"), "map" to tr("Карта", "Map", "Karte"), "help" to tr("Обучение", "Tutorial", "Anleitung")).forEach { (key,label) -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { actionButton = key; persistSettings() }) { RadioButton(selected = actionButton == key, onClick = { actionButton = key; persistSettings() }); Text(label) } }
                    }
                }
            }
        } else if (selectedTab == "route") {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text(tr("Маршрут", "Course", "Strecke"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
                item { Text(tr("Измени количество КП, назначь метки и переставляй пункты стрелками.", "Change checkpoint count, assign tags and reorder points with the arrows.", "Ändere die Anzahl, weise Tags zu und ordne Punkte mit den Pfeilen neu."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { Button(onClick = { showSetup = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Edit, null); Spacer(Modifier.width(8.dp)); Text(tr("Редактировать маршрут и метки", "Edit course and tags", "Strecke und Tags bearbeiten")) } }
                item { StatLine(tr("Количество КП", "Checkpoints", "Kontrollpunkte"), pointCount.toString()) }
                item { StatLine(tr("Назначено меток", "Assigned tags", "Zugewiesene Tags"), "${routeKeys(pointCount).count { !codes[it].isNullOrBlank() }}/${pointCount + 2}") }
                items(checkpointOrder, key = { it }) { number ->
                    Card(shape = RoundedCornerShape(14.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("$number", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(displayPoint("CP%02d".format(number), language), modifier = Modifier.weight(1f).padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                            IconButton(onClick = {
                                val index = checkpointOrder.indexOf(number)
                                if (index > 0) { val mutable = checkpointOrder.toMutableList(); mutable.removeAt(index); mutable.add(index - 1, number); checkpointOrder = mutable; persistSettings() }
                            }, enabled = checkpointOrder.indexOf(number) > 0) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = tr("Выше", "Move up", "Nach oben")) }
                            IconButton(onClick = {
                                val index = checkpointOrder.indexOf(number)
                                if (index < checkpointOrder.lastIndex) { val mutable = checkpointOrder.toMutableList(); mutable.removeAt(index); mutable.add(index + 1, number); checkpointOrder = mutable; persistSettings() }
                            }, enabled = checkpointOrder.indexOf(number) < checkpointOrder.lastIndex) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = tr("Ниже", "Move down", "Nach unten")) }
                        }
                    }
                }
                item { Text(tr("Порядок здесь влияет на проверку последовательности КП во время забега.", "This order controls checkpoint sequence validation during a run.", "Diese Reihenfolge bestimmt die Kontrollpunktprüfung während des Laufs."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        } else if (selectedTab == "map") {
            LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Text(tr("Карта", "Map", "Karte"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
                item { Button(onClick = { picker.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FileOpen, null); Spacer(Modifier.width(8.dp)); Text(tr("Выбрать файл карты", "Choose map file", "Kartendatei auswählen")) } }
                if (mapUri != null) item { AsyncImage(model = mapUri, contentDescription = tr("Карта", "Map", "Karte"), modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 600.dp).clip(RoundedCornerShape(18.dp)).clickable { showMap = true }) }
                else item { Text(tr("Карта ещё не добавлена.", "No map added yet.", "Noch keine Karte hinzugefügt."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                item { Text(tr("Редактор точек на карте пока не реализован; сейчас можно загрузить и просматривать карту.", "Map point editing is not implemented yet; you can currently load and view a map.", "Die Bearbeitung von Kartenpunkten ist noch nicht verfügbar; du kannst die Karte laden und ansehen."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        } else if (selectedTab == "stats") {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = ForestDark)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(tr("ТВОЙ УРОВЕНЬ В ОРИЕНТИРОВАНИИ", "YOUR ORIENTEERING LEVEL", "DEIN ORIENTIERUNGSLEVEL"), color = Color(0xFFC9DFD0), style = MaterialTheme.typography.labelMedium)
                            Text("$skillScore / 100", color = Color.White, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                            LinearProgressIndicator(progress = { skillScore / 100f }, modifier = Modifier.fillMaxWidth().height(9.dp), color = Color(0xFF9BD5AE), trackColor = Color.White.copy(alpha = 0.2f))
                            Text(skillRank, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item { Text(tr("Общая статистика", "Overall statistics", "Gesamtstatistik"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
                item { StatLine(tr("Завершено трасс", "Courses completed", "Abgeschlossene Strecken"), completedRuns.toString()) }
                item { StatLine(tr("Общее время", "Total time", "Gesamtzeit"), formatTime(totalRunSeconds)) }
                item { StatLine(tr("Пройдено КП", "Checkpoints visited", "Kontrollpunkte besucht"), totalCheckpoints.toString()) }
                item { StatLine(tr("Трасс без штрафов", "Penalty-free courses", "Strecken ohne Strafe"), cleanRuns.toString()) }
                item { StatLine(tr("Среднее время на трассу", "Average course time", "Durchschnittszeit"), if (completedRuns > 0) formatTime(totalRunSeconds / completedRuns) else "—") }
                item { StatLine(tr("Лучшее время", "Best time", "Bestzeit"), if (bestRunSeconds > 0) formatTime(bestRunSeconds) else "—") }
                item { StatLine(tr("Всего штрафных минут", "Total penalty minutes", "Gesamte Strafminuten"), totalPenaltyMinutes.toString()) }
                item { StatLine(tr("Достижения", "Achievements", "Erfolge"), "${achievementKeys.size}/12") }
                item {
                    Text(tr("Шкала шуточная — это не спортивный рейтинг. Баллы начисляются за завершённые трассы, пройденные КП, чистые прохождения и достижения.", "This playful score is not an official ranking. Points come from completed courses, checkpoints, clean runs and achievements.", "Diese Spaßwertung ist kein offizielles Ranking."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { Text(tr("Твои достижения", "Your achievements", "Deine Erfolge"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                val all = listOf(
                    Triple("first_finish", tr("Первый финиш", "First finish", "Erstes Ziel"), tr("Заверши первую трассу. +3 к шкале.", "Complete your first course. +5 score.", "Schließe deine erste Strecke ab. +5 Punkte.")),
                    Triple("five_courses", tr("Пять трасс", "Five courses", "Fünf Strecken"), tr("Заверши 5 трасс. +3 к шкале.", "Complete 5 courses. +8 score.", "Schließe 5 Strecken ab. +8 Punkte.")),
                    Triple("fifty_points", tr("Полсотни КП", "Fifty checkpoints", "Fünfzig Kontrollpunkte"), tr("Отметь 50 КП. +3 к шкале.", "Record 50 checkpoints. +5 score.", "Erfasse 50 Kontrollpunkte. +5 Punkte.")),
                    Triple("clean_run", tr("Без штрафов", "No penalties", "Ohne Strafe"), tr("Заверши трассу без штрафов. +7 к шкале.", "Finish a course without penalties. +7 score.", "Schließe eine Strecke ohne Strafen ab. +7 Punkte.")),
                    Triple("ten_points", tr("Длинная дистанция", "Long course", "Lange Strecke"), tr("Пройди трассу с 10+ КП. +3 к шкале.", "Complete a course with 10+ checkpoints. +5 score.", "Schließe eine Strecke mit 10+ Punkten ab. +5 Punkte.")),
                    Triple("explorer", tr("Исследователь", "Explorer", "Entdecker"), tr("Отметь 100 КП суммарно. +3 к шкале.", "Record 100 checkpoints total. +10 score.", "Erfasse insgesamt 100 Kontrollpunkte. +10 Punkte.")),
                    Triple("ten_courses", tr("Постоянство", "Regular", "Regelmäßig"), tr("Заверши 10 трасс. +3 к шкале.", "Complete 10 courses. +3 score.", "Schließe 10 Strecken ab. +3 Punkte.")),
                    Triple("hundred_points", tr("Сотня КП", "Century", "Hundert"), tr("Отметь 100 КП. +3 к шкале.", "Record 100 checkpoints. +3 score.", "Erfasse 100 Kontrollpunkte. +3 Punkte.")),
                    Triple("three_clean", tr("Безупречная серия", "Clean streak", "Saubere Serie"), tr("Заверши 3 трассы без штрафов. +3 к шкале.", "Finish 3 courses without penalties. +3 score.", "Schließe 3 Strecken ohne Strafen ab. +3 Punkte.")),
                    Triple("long_course", tr("Марафонец", "Marathoner", "Marathonläufer"), tr("Пройди трассу с 20+ КП. +3 к шкале.", "Complete a course with 20+ checkpoints. +3 score.", "Schließe eine Strecke mit 20+ Punkten ab. +3 Punkte.")),
                    Triple("early_bird", tr("На старте", "Ready to go", "Startklar"), tr("Заверши 3 трассы. +3 к шкале.", "Complete 3 courses. +3 score.", "Schließe 3 Strecken ab. +3 Punkte.")),
                    Triple("penalty_veteran", tr("Штрафной эксперт", "Penalty expert", "Strafexperte"), tr("Получи суммарно 10 штрафных минут. +3 к шкале.", "Accumulate 10 penalty minutes. +3 score.", "Sammle 10 Strafminuten. +3 Punkte."))
                )
                items(all, key = { it.first }) { (key, title, description) ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (achievementKeys.contains(key)) Icons.Default.EmojiEvents else Icons.Default.Lock, null, tint = if (achievementKeys.contains(key)) Forest else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(title, fontWeight = FontWeight.SemiBold)
                                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (achievementKeys.contains(key)) tr("Получено ✓", "Unlocked ✓", "Freigeschaltet ✓") else tr("Пока не получено", "Not unlocked yet", "Noch nicht freigeschaltet"), style = MaterialTheme.typography.labelSmall, color = if (achievementKeys.contains(key)) Forest else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSetup) {
        Dialog(onDismissRequest = { showSetup = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxWidth(0.96f).heightIn(max = 780.dp), shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Настройка маршрута", "Course setup", "Strecke einrichten"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(tr("Назначьте метку каждому пункту", "Assign a tag to every point", "Weise jedem Punkt eine Marke zu"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { showSetup = false }) { Icon(Icons.Default.Close, null) }
                    }
                    OutlinedTextField(
                        value = pointCountInput,
                        onValueChange = { value ->
                            pointCountInput = value.filter { it.isDigit() }.take(2)
                            val parsed = pointCountInput.toIntOrNull()
                            if (parsed != null && parsed in 1..50) {
                                if (parsed < pointCount) codes = codes.filterKeys { it == "START" || it == "FINISH" || (it.startsWith("CP") && (it.removePrefix("CP").toIntOrNull() ?: 0) <= parsed) }
                                pointCount = parsed
                                checkpointOrder = (checkpointOrder.filter { it <= parsed } + (1..parsed).filterNot { it in checkpointOrder })
                                persistSettings()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Количество КП (1–50)", "Number of checkpoints (1–50)", "Anzahl der Kontrollpunkte (1–50)")) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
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
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(15.dp)) {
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
                                    TextButton(onClick = { assignKey = key; showSetup = false; message = tr("Теперь нажмите «Сканировать» или поднесите NFC-метку для ${displayPoint(key, language)}", "Now tap Scan or hold an NFC tag for ${displayPoint(key, language)}", "Tippe auf Scannen oder halte einen NFC-Tag an ${displayPoint(key, language)}") }) {
                                        Text(if (assigned) tr("Заменить", "Change", "Ändern") else tr("Назначить", "Assign", "Zuweisen"))
                                    }
                                    if (assigned) IconButton(onClick = { codes = codes - key; persistSettings() }, modifier = Modifier.size(34.dp)) { Icon(Icons.Default.DeleteOutline, tr("Удалить метку", "Remove tag", "Marke entfernen"), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(19.dp)) }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showSetup = false; pointCountInput = pointCount.toString() }, modifier = Modifier.weight(1f)) { Text(tr("Закрыть", "Close", "Schließen")) }
                        Button(onClick = { showSetup = false; setupSearch = ""; pointCountInput = pointCount.toString(); persistSettings() }, modifier = Modifier.weight(1f)) { Text(tr("Готово", "Done", "Fertig")) }
                    }
                }
            }
        }
    }



    if (showAccount) {
        AccountDialog(
            context = activity,
            currentAccount = cloudAccount,
            onAccountChanged = { cloudAccount = it },
            onDismiss = { showAccount = false },
            onImportGuest = {
                val summary = JSONObject()
                    .put("completed_runs", completedRuns)
                    .put("total_run_seconds", totalRunSeconds)
                    .put("best_run_seconds", bestRunSeconds)
                    .put("total_checkpoints", totalCheckpoints)
                    .put("total_penalty_minutes", totalPenaltyMinutes)
                    .put("clean_runs", cleanRuns)
                    .put("achievements", JSONArray(achievementKeys.toList()))
                val settings = JSONObject().put("language", language).put("theme", themeMode)
                    .put("theme_style", themeStyle).put("point_count", pointCount)
                    .put("checkpoint_order", JSONArray(checkpointOrder))
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            SupabaseRepository.importGuestSummary(activity, summary)
                            SupabaseRepository.uploadAchievements(activity, achievementKeys)
                            SupabaseRepository.uploadSettings(activity, settings)
                        }
                        message = tr("Гостевая статистика перенесена в аккаунт.", "Guest statistics transferred to your account.", "Gaststatistik wurde ins Konto übertragen.")
                    } catch (e: Exception) {
                        message = tr("Аккаунт создан, но перенос не завершён: ${e.message}", "Account is ready, but import failed: ${e.message}", "Konto erstellt, Import fehlgeschlagen: ${e.message}")
                    }
                }
            }
        )
    }

    if (showOnboarding) {
        AlertDialog(
            onDismissRequest = { showOnboarding = false; prefs.edit().putBoolean("onboarding_done", true).apply(); if (!allAssigned && startedAt == 0L) showSetup = true },
            icon = { Icon(Icons.Default.Explore, null, tint = Forest) },
            title = { Text(tr("Добро пожаловать в SuperOrienteering!", "Welcome to SuperOrienteering!", "Willkommen bei SuperOrienteering!"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("1. Открой «Маршрут» и назначь уникальные QR- или NFC-метки для старта, КП и финиша.", "1. Open Course and assign unique QR or NFC tags to START, checkpoints and FINISH.", "1. Öffne Strecke und weise START, Kontrollpunkten und ZIEL eindeutige QR- oder NFC-Tags zu."))
                    Text(tr("2. Нажми «Сканировать» или поднеси телефон к NFC-метке. Назначение меток и отметка на трассе — разные действия.", "2. Tap Scan or hold your phone near an NFC tag. Tag setup and course recording are separate actions.", "2. Tippe auf Scannen oder halte das Telefon an einen NFC-Tag. Zuweisung und Erfassung sind getrennt."))
                    Text(tr("3. Отметь СТАРТ, пройди КП по порядку и отметь ФИНИШ. За ошибки начисляется штраф.", "3. Record START, visit checkpoints in order and record FINISH. Out-of-order visits add a penalty.", "3. Erfasse START, besuche die Kontrollpunkte der Reihe nach und erfasse ZIEL. Fehler verursachen Strafzeit."))
                    Text(tr("4. В статистике смотри результаты и достижения. GPS не используется.", "4. Review your results and achievements in Statistics. GPS is not used.", "4. Sieh deine Ergebnisse und Erfolge in der Statistik. GPS wird nicht verwendet."))
                }
            },
            confirmButton = { TextButton(onClick = { showOnboarding = false; prefs.edit().putBoolean("onboarding_done", true).apply(); if (!allAssigned && startedAt == 0L) showSetup = true }) { Text(tr("Начать", "Let's go", "Los geht's")) } }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            icon = { Icon(Icons.Default.RestartAlt, null, tint = Forest) },
            title = { Text(tr("Начать новый забег?", "Start a new course?", "Neuen Lauf starten?")) },
            text = { Text(tr("Текущее время, штрафы и история отметок будут очищены. Назначенные метки маршрута сохранятся.", "Current time, penalties and record history will be cleared. Assigned course tags will remain.", "Zeit, Strafen und Verlauf werden gelöscht. Zugewiesene Streckenmarken bleiben erhalten.")) },
            confirmButton = { TextButton(onClick = {
                startedAt = 0L; finishedAt = 0L; visits = emptyList(); finished = false; disqualified = false; startReady = false; prefs.edit().putBoolean("run_disqualified", false).apply(); assignKey = null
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

    if (drawerOpen) {
        val horizontal = drawerPosition == "top" || drawerPosition == "bottom"
        val menuItems = listOf(
            "account" to (Icons.Default.AccountCircle to tr("Аккаунт", "Account", "Konto")),
            "home" to (Icons.Default.Home to tr("Главная", "Home", "Startseite")),
            "route" to (Icons.Default.Route to tr("Маршрут", "Course", "Strecke")),
            "map" to (Icons.Default.Map to tr("Карта", "Map", "Karte")),
            "stats" to (Icons.Default.Insights to tr("Статистика", "Statistics", "Statistik")),
            "achievements" to (Icons.Default.EmojiEvents to tr("Достижения", "Achievements", "Erfolge")),
            "settings" to (Icons.Default.Settings to tr("Настройки", "Settings", "Einstellungen"))
        )
        Surface(
            modifier = Modifier
                .align(when (drawerPosition) {
                    "right" -> Alignment.CenterEnd
                    "top" -> Alignment.TopCenter
                    "bottom" -> Alignment.BottomCenter
                    else -> Alignment.CenterStart
                })
                .then(if (horizontal) Modifier.fillMaxWidth().height(drawerWidthDp.dp) else Modifier.width(drawerWidthDp.dp).fillMaxHeight()),
            shape = RoundedCornerShape(0.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 0.dp,
            tonalElevation = 1.dp
        ) {
            if (horizontal) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    menuItems.forEach { (key, pair) ->
                        val selected = if (key == "account") showAccount else selectedTab == key
                        IconButton(
                            onClick = {
                                if (key == "account") showAccount = true else { selectedTab = key; showSetup = false }
                                drawerOpen = false
                            },
                            modifier = Modifier.size((if (horizontal) 44 else drawerWidthDp - 12).coerceIn(44, 68).dp).clip(RoundedCornerShape(14.dp)).background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        ) { Icon(pair.first, contentDescription = pair.second, tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface) }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    menuItems.forEach { (key, pair) ->
                        val selected = if (key == "account") showAccount else selectedTab == key
                        IconButton(
                            onClick = {
                                if (key == "account") showAccount = true else { selectedTab = key; showSetup = false }
                                drawerOpen = false
                            },
                            modifier = Modifier.size((if (horizontal) 44 else drawerWidthDp - 12).coerceIn(44, 68).dp).clip(RoundedCornerShape(14.dp)).background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        ) { Icon(pair.first, contentDescription = pair.second, tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface) }
                    }
                }
            }
        }
    }
    }
}


@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp), content = {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        })
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PenaltyStepper(label: String, value: Int, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        IconButton(onClick = onMinus) { Icon(Icons.Default.Remove, null) }
        Text(value.toString(), fontWeight = FontWeight.Bold)
        IconButton(onClick = onPlus) { Icon(Icons.Default.Add, null) }
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatTile(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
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
    Card(shape = RoundedCornerShape(15.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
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
                Text("+${visit.penalty} ${if (language in listOf("en", "es", "fr", "it", "nl", "pl", "pt")) "min" else if (language == "de") "Min" else "мин"}", modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = Color(0xFFAD2E22), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            } else Icon(Icons.Default.CheckCircle, null, tint = Forest, modifier = Modifier.size(19.dp))
        }
    }
}


@Composable
private fun AccountDialog(
    context: Context,
    currentAccount: SupabaseRepository.Account?,
    onAccountChanged: (SupabaseRepository.Account?) -> Unit,
    onDismiss: () -> Unit,
    onImportGuest: () -> Unit
) {
    var isSignUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf(currentAccount?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (currentAccount != null) "Аккаунт SO" else if (isSignUp) "Создать аккаунт" else "Вход в SO") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (currentAccount != null) {
                    Text("Выполнен вход: ${currentAccount.email}")
                    Text("Гостевые достижения и общая статистика могут быть перенесены в аккаунт. Новые завершённые забеги будут отправляться в облако.", style = MaterialTheme.typography.bodySmall)
                } else {
                    if (isSignUp) OutlinedTextField(value = displayName, onValueChange = { displayName = it }, label = { Text("Имя участника") }, singleLine = true)
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Электронная почта") }, singleLine = true)
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Пароль (минимум 8 символов)") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    TextButton(onClick = { isSignUp = !isSignUp; info = "" }) { Text(if (isSignUp) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться") }
                }
                if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (currentAccount != null) {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        withContext(Dispatchers.IO) { SupabaseRepository.signOut(context) }
                        onAccountChanged(null); busy = false; info = "Вы вышли из аккаунта. Гостевые данные остались на устройстве."
                    }
                }) { Text("Выйти") }
            } else {
                TextButton(enabled = !busy && email.contains("@") && password.length >= 8, onClick = {
                    busy = true; info = ""
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                if (isSignUp) SupabaseRepository.signUp(context, email.trim(), password, displayName.trim())
                                else SupabaseRepository.signIn(context, email.trim(), password)
                            }
                            val account = SupabaseRepository.currentAccount(context)
                            onAccountChanged(account)
                            info = result
                            if (account != null) onImportGuest()
                        } catch (e: Exception) { info = e.message ?: "Не удалось выполнить запрос" }
                        busy = false
                    }
                }) { Text(if (isSignUp) "Создать" else "Войти") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
