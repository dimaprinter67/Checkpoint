# SuperOrienteering 2.4.0 — Alpha 1

## Implemented in this first development increment
- Added Android Back navigation handling inside SO: closes the side menu, closes open setup/account/map surfaces, cancels checkpoint-tag assignment, and returns from secondary sections to Home instead of immediately leaving the app.
- Reworked the side drawer presentation to a narrower, rounded side panel.
- Added a persistent side-menu width setting (240–360 dp) under Settings → Navigation.
- Set the project version to `2.4.0-alpha01` (versionCode 9).
- Updated the GitHub Actions artifact label for this alpha build.

## Not yet implemented
The remaining items in the user's 19-point SO 2.4 brief are planned work: full theme redesign, side-menu positioning and further controls, account hub and combined account/achievements view, live-run interface, route/checkpoint editor and names, map editor, per-checkpoint penalties, expanded achievements and unlockable rewards, guided onboarding, floating scanner, functional action button, developer mode, and additional features.

## Validation
The ZIP archive structure was checked. A local Gradle build was not run because this environment has no Gradle executable and the source archive does not include `gradlew`. Run the included GitHub Actions workflow (`workflow_dispatch`) with `gradle assembleDebug`, then test the APK on a physical NFC-capable Android device. This is an alpha development snapshot, not a finished 2.4.0 release.
