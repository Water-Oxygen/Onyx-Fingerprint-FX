# Fingerprint FX — LSPosed module (experimental)

Target baseline: Android 11 / API 30, ARM64, LSPosed.

## What this build does
- Builds a debug APK with GitHub Actions.
- Loads only in `com.android.systemui`.
- Observes selected biometric callback methods and draws a visual overlay.
- Does **not** change authentication results, unlock state, fingerprint templates, or fingerprint HAL behavior.

## Important compatibility warning
This is an experimental starter, not a verified device-compatible release. The hook names, callback signatures, context lookup, and overlay window type may differ on customized ROMs. A successful APK build only confirms compilation; it does not confirm that the effect will appear or that the module is safe on every ROM.

## Build
Push to `main` or manually run **Build Fingerprint FX APK** from the Actions tab. The workflow uploads the debug APK as an artifact.

## Install and test
1. Download the artifact from a successful Actions run.
2. Install the APK.
3. Enable Fingerprint FX in LSPosed and select only System UI (`com.android.systemui`).
4. Reboot and inspect LSPosed logs for `FingerprintFX`.
5. Test cautiously. If System UI becomes unstable, disable the module in LSPosed safe mode.

## Current limitations
No settings screen, persistent preferences, configurable positioning, particle effects, or complete overlay lifecycle cleanup yet.
