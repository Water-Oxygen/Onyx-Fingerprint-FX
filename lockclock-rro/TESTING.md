# Lock Clock RRO validation checklist

1. Confirm the Magisk ZIP contains `module.prop` and `system/product/overlay/OxygenHyperOSLockClock.apk`.
2. Confirm the overlay APK package is `com.water.oxygen.lockclock.hyperos` and its target package is `com.android.systemui`.
3. On Android 11, install the Magisk module and reboot once.
4. Confirm Android Overlay Manager lists the overlay as enabled.
5. Select the built-in **Fluid** lock-screen clock face.
6. Check that the time, seconds, weekday, date, and year all render and update.
7. Confirm lockscreen notifications, fingerprint unlock, and AOD transitions still work.
8. Remove the Magisk module and reboot to restore the original Fluid clock layout.

A successful CI build validates APK packaging only. Device-side activation and rendering must be tested on the target ROM.
