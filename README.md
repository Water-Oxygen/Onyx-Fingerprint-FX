# Water 1.2Dev — Modern libxposed API 102

Experimental Android visual-effects module. Build baseline: Android 11 / API 30+, LSPosed modern API 102. Cloud compile SDK: Android API 36; libxposed 102.0.0 AAR metadata check is narrowly skipped because its published minCompileSdk metadata is newer than the public API surface used by this module.

## Modern module architecture
- Java entry: `META-INF/xposed/java_init.list`
- Module metadata: `META-INF/xposed/module.prop`
- Static scopes: `META-INF/xposed/scope.list`
- Modern hook API: `io.github.libxposed:api:102.0.0`
- Settings-to-hook preference bridge: `io.github.libxposed:service:102.0.0`
- Scopes: `com.android.systemui` and `com.android.launcher3`

## Current implementation status
- SystemUI fingerprint success/failure overlay hooks are migrated to the modern interceptor API.
- Settings are synchronized to framework Remote Preferences through the libxposed service.
- Each configured scope reports its entry and installed-hook count separately to the Water settings app. These are diagnostic reports, not security attestations.
- Launcher3 watches the most recent fingerprint-success timestamp and animates Launcher3 icon views from the lower-center origin with staggered timing and selectable easing styles. ROM-specific icon class names still require on-device verification.
- SystemUI tracks keyguard visibility and shows a configurable bottom-center breathing fingerprint indicator while the lock screen is visible; it fades out when the keyguard is dismissed.
- Bottom indicator size/opacity and desktop animation style/duration/distance/stagger controls are connected to libxposed Remote Preferences.

## Safety and compatibility
Water is visual-only. It does not change biometric authentication results, bypass lock-screen authentication, or access fingerprint templates/HAL data. SystemUI and Launcher3 are high-impact processes; test with the module disabled first and keep LSPosed recovery available. API 102 modules do not use legacy XposedBridge APIs.

A successful build verifies compilation and packaged metadata only. It does not prove device compatibility or that every ROM-specific hook will work.

## Build
Push to `modern-libxposed-api102` or manually run the **Build Water Modern API 102 APK** workflow. The workflow checks module metadata, declared scopes, APK entries, and dex output before uploading the APK artifact.
