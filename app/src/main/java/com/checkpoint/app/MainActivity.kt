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
    val elapsed = if (startedAt == 0L) 0L else ((now - startedAt) / 1000).coerceAtLeast(0)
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
                        Text(tr("Чистое время: ${formatTime(elapsed)} • Штраф: +$penalty мин", "Actual: ${formatTime(elapsed)} • Penalty: +$penalty min", "Zeit: ${formatTime(elapsed)} • Strafe: +$penalty Min"))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showSetup = true }, enabled = startedAt == 0L) { Icon(Icons.Default.Settings, null); Text(tr("Маршрут", "Course", "Strecke")) }
                            OutlinedButton(onClick = {
                                startedAt = 0L; visits = emptyList(); finished = false; activity.clearRunNotification()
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
    Card(modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}
