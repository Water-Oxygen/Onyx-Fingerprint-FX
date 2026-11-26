# Oxygen HyperOS Lock Clock — RRO Preview

This is a systemless Magisk module containing a static Android Runtime Resource Overlay (RRO).

## What it changes

- Targets `com.android.systemui`.
- Replaces only the existing `digital_clock_fluid` layout.
- Preserves the built-in Fluid clock controller's five view IDs: `time_clock`, `seconds_clock`, `clock_day`, `clock_date`, and `clock_year`.
- Uses the SystemUI clock controller for wallpaper-aware text colors and time updates.
- Does not add Java code, Xposed hooks, or modify notification shade / quick settings behavior.

## Activation

Select the built-in **Fluid** lock-screen clock face in the ROM's lock-screen clock picker. This overlay changes the Fluid face only.

Install the ZIP through Magisk and reboot once so Android's Overlay Manager can load the static RRO. Remove the module in Magisk to restore the original SystemUI layout.

## Compatibility note

The overlay is built against the previously supplied Android 11 SystemUI resource set. A successful APK build does not prove the overlay is accepted by the installed ROM or that the clock renders correctly on-device. Verify the overlay is listed by Android's Overlay Manager and inspect the lock screen before treating it as validated.
