# Install WebCar2

English · [Català](install.ca.md)

## Requirements

- Android 15 or later (API 35+) on the phone, **or** a native Android Automotive unit
- An Android Auto head unit (or the Android Auto app on the phone) to see the car screen

## 1. Get the APK

Download the latest signed APK from the
[releases page](../../releases):

- `AABrowser-X.Y.Z.apk` — release build (small, minified, recommended)
- `AABrowser-X.Y.Z_debug.apk` — debug build (larger, for testing)

## 2. Enable unknown sources (Android Auto)

To run the app on the car display you must unlock the hidden Developer Settings of
Android Auto once:

1. **Open Android Auto settings** on your phone (search "Android Auto" in Settings)
2. **Unlock Developer Mode:** scroll to the bottom and **tap the "Version" section 10
   times**. Tap **OK** on the pop-up
3. **Open Developer Settings:** tap the **three-dot menu (⋮)** in the top-right corner →
   **Developer settings**
4. **Enable Unknown Sources:** turn on the **Unknown sources** checkbox

## 3. Install

Copy the APK to the phone (or download it there) and open it. Allow the system to install
from this source if asked ("Install unknown apps" → allow for your file manager or
browser). On Android 8+ this permission is per-app and is asked once.

Alternatively, with [adb](https://developer.android.com/tools/adb):

```
adb install AABrowser-X.Y.Z.apk
```

## 4. First run

On the first start the app offers a **permission guide**: a list of cards (microphone,
location, camera, notifications, draw-over-apps, Android Auto) that opens the exact
system screen to grant each one. Granting the microphone and location is recommended for
the WebCar plugin suite (voice commands, gas stations, weather).

## 5. Updates

The app checks for updates automatically once a day, or on demand from the menu
(☰ → 🔄 Check for updates now). When a newer version is found it downloads it and opens
the installer; you only need to confirm.

## Troubleshooting

**App not starting on the car display?**
If the app fails to launch on Android Auto, try opening a non-Google Maps navigation app
(such as **Waze**) first, then open WebCar2.

**The app does not appear in Android Auto?**
Check that Unknown sources is enabled (step 2) and that Android Auto has been restarted
(reconnect the phone or restart the head unit).

**"Install blocked" or "Play Protect" warning?**
This is normal for sideloaded apps. Choose "Install anyway" / "Install without scanning".