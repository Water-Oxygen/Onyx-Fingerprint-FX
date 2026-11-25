# Fingerprint FX 1.4-dev — LSPosed module (experimental)

Target baseline: Android 11 / API 30, ARM64, LSPosed.

## 1.4-dev fixes
- Defers Handler creation until SystemUI Application.attach to avoid early Looper initialization failure.
- Adds explicit diagnostics for entry, Application.attach, and each hooked method.
- Uses a boot marker fallback when BOOT_COUNT is unavailable.
- Verifies the activation broadcast sender UID.
- Avoids dropping a successful fingerprint effect solely because keyguard dismissal happened before the posted UI task.
- Adds manifest/Xposed-entry/APK structure checks and keeps a stable cloud debug signing key across builds.

## 1.3-dev changes
- Adds optional SystemUI rapid-restart protection. When enabled, three SystemUI starts within two minutes are treated as a suspected restart loop and the visual hooks are disabled.
- Adds selectable success and failure styles: classic halo, expanding pulse, double halo, and starburst/warning ripple.
- Keeps the original visual-only behavior; it does not change authentication results, unlock state, fingerprint templates, or fingerprint HAL behavior.

## Important compatibility warning
This is an experimental build, not a verified device-compatible release. The protection detects rapid process restarts; it cannot prove that each restart was caused by a crash. Keep the protection opt-in to avoid false positives from repeated manual SystemUI restarts. A successful APK build only confirms compilation, not device compatibility.

## Build
Push to `main` or manually run **Build Fingerprint FX APK** from the Actions tab. The workflow uploads the debug APK as an artifact.

## Install and test
1. Download the artifact from a successful Actions run.
2. Install the APK.
3. Enable Fingerprint FX in LSPosed and select only System UI (`com.android.systemui`).
4. Enable SystemUI crash protection in module settings if desired.
5. Test cautiously. If System UI becomes unstable, disable the module in LSPosed safe mode.

## Protection behavior
The app cannot uncheck the LSPosed scope on your behalf. Auto-disable turns off Fingerprint FX visual hooks using the module preference; it does not alter LSPosed manager configuration. Android is responsible for restarting SystemUI after a process crash, so the module does not force-kill SystemUI again when protection triggers.
