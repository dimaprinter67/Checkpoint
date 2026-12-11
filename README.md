# SuperOrienteer — Android prototype

## Features in this revision
- App name and custom compass-style launcher icon: SuperOrienteer.
- Russian, English and German UI language toggle (tap language code in top bar).
- GPS permissions and tracking removed.
- Course setup: choose 1–50 checkpoints and assign unique QR/NFC codes to START, CP01…CPnn and FINISH.
- Scan order: START is required first; scanning a checkpoint other than the next expected number adds a one-minute penalty. Repeated and unknown codes are rejected. FINISH is accepted after all checkpoints have been collected.
- Run summary notification updates while the app process is active and the screen/app lifecycle permits Compose timer updates.
- Import a raster map image (JPG/PNG).

## Important limitations to test
- Notification permission must be granted on Android 13+. This prototype currently creates and updates an ongoing notification while the app is running; it does not yet use a foreground service to guarantee updates after Android suspends or kills the app.
- NFC tag IDs can be used if the tag has no NDEF payload. For stable cross-device operation, write the same unique text codes to QR and NFC tags (START, CP01, …, FINISH).
- Current map import is a base-image viewer. Automatic conversion of satellite imagery/schematics into a reliable orienteering map is not implemented: paths, vegetation boundaries, fences and passability need verification and editing. This needs a dedicated map editor / image-processing stage.
- Checkpoint positions are not yet placed on the map in this build.
- The one-minute penalty is added for each out-of-order checkpoint scan. The next expected checkpoint remains the lowest uncollected number.
- QR scanning requires Google Play Services and the ML Kit Code Scanner module.

## Build
Use GitHub Actions workflow `.github/workflows/android-apk.yml`. Build output: `app/build/outputs/apk/debug/app-debug.apk`.


## SuperOrienteer 1.1 — обновления

- Убран ручной ввод тестового кода с главного экрана: отметки выполняются QR-сканером или NFC.
- При назначении метки окно настройки маршрута закрывается, поэтому сканер больше не оказывается за модальным окном.
- Исправлена проверка порядка: ожидается первая ещё не пройденная точка с наименьшим номером. Каждая отметка не по порядку добавляет одну минуту.
- История отметок, время старта, финиш и штрафы сохраняются локально и восстанавливаются после перезапуска.
- После финиша время фиксируется и больше не продолжает увеличиваться.
- Добавлено предупреждение о повторном назначении одной метки разным точкам.
- Обновлены тексты подсказок и оформление главного экрана.
- Добавлена новая иконка компаса на топографической карте.

Примечание: результаты хранятся локально на устройстве. Это не облачная синхронизация между телефонами.
