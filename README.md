# SuperOrienteer

Android app prototype for QR/NFC orienteering, without GPS.

## Included in this update
- Refreshed green/orange visual theme and a new compass/topographic launcher icon.
- Russian, English and German language switch.
- Course setup for 1–50 checkpoints and QR/NFC tag assignment.
- START / checkpoint / FINISH flow with one-minute out-of-order penalties.
- Run progress is saved locally (checkpoints, timestamps, penalties and finish state) and restored after the app process is restarted.
- Finished runs keep their final elapsed time instead of continuing to count.
- Raster map image import (JPG/PNG).

## Current limitations
- The map is still an image viewer; checkpoint markers cannot yet be placed on the map.
- Automatic conversion of satellite imagery into a reliable orienteering map is not implemented.
- The ongoing notification updates while the app process and timer are active; this revision does not add a dedicated foreground service.
- NFC reads NDEF text when present, otherwise the physical tag ID. For reliable cross-device use, write matching text codes to QR and NFC tags.

## Build
GitHub Actions workflow: `.github/workflows/android-apk.yml`.
Artifact: `SuperOrienteer-debug-apk`.
