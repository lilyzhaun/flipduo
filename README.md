# FlipDuo

[简体中文](README.zh-CN.md)

FlipDuo is an LSPosed module and companion settings app for the cover screens of Xiaomi MIX Flip devices.

This repository contains the public production source and build files for **0.7.71 (239)**. The app's existing interface text is preserved in its original language.

## Features

- Configurable cover-screen navigation controls, status indicators, and notification/activity displays.
- Three- or four-column stock cover app list, an optional compact layout without app names, local app search, and optional double-tap on blank space to lock.
- Configurable tap actions for the status indicator and clock, and independent formats for both clock lines.
- Black or live blurred backgrounds beside supported apps.
- Set the cover display mode and content size by package under **Cover app display** (外屏应用显示). The list includes system and user apps without launcher icons. Search by package to distinguish apps with the same name, or enter the full package name to configure an unlisted app.
- With landscape adaptation enabled, the recents button opens FlipHome's own task view from a landscape app, using the launcher's orientation and wallpaper blur. With card long press enabled, a single-app card in the vertical recents layout links directly to its display settings.
- **Hide cover-screen state:** choose the regular layout for supported Xiaomi apps, including Calendar, Contacts and Dialer, Clock, Messaging, Recorder, Calculator, and compatible Gallery versions. All choices are off by default.
- Adjust an app's cover-screen content size from 70% to 110% while keeping its system window layout. The default is 100%; fullscreen scaling is saved separately.
- Optional full-width notifications, native long-press menus in the unlocked cover notification shade, optional cover fingerprint and face verification prompts on HyperOS 4, and framed cover-screen screenshots.
- Native cover Control Center actions and camera-safe detail panels for volume and brightness. An independent option corrects card placement after rotating back to portrait.
- Optional smart device cards in the cover Control Center. Expanded controls stay clear of the cameras, and the device list leaves room for the side controls and background.
- Named local appearance presets and an option to keep app-side rounding in portrait only.
- Keep the inner-screen keyboard when folding or choose a cover keyboard per user. Optional camera clearance and independent scale controls are stored per input service for both portrait orientations. Doubao 1.5.11 also keeps its pinyin and candidate rows inside the scaled candidate area after typing or rotating.
- Correct upside-down headings in Xiaomi Compass and remove the white arc under the camera on the default light Sogou keyboard.
- Selectable quick restart for Screenshot, Sogou Input Method for Xiaomi, FlipHome, and System UI, using root access only after confirmation.
- Repository access and a choice of Lanzou Cloud or the latest GitHub Release from the About page.

Features depend on the device's firmware and the enabled module scopes. Fullscreen content can extend behind the physical cameras.

## Compatibility

FlipDuo targets both MIX Flip (`ruyi`) and MIX Flip 2 (`bixi`) on HyperOS 3 and 4. Firmware checks cover all four combinations. On-device behavior may vary by firmware and system app version.

**Smart device cards** are off by default. Under **Settings → Cover screen behavior → System shortcuts**, enable the smart device option. Tap the row below it and grant **Interconnectivity** (`com.milink.service`) in LSPosed for camera clearance on expanded cards and the device list. Xiaomi's device selection and lock-screen permissions still apply.

**Upgrading from 0.7.69:** Keep your existing Interconnectivity grant and reload only the Interconnectivity UI process (`com.milink.service:ui`). This update keeps the blurred background full-width when switching devices and moves the phone controls clear of the cameras. If upgrading from 0.7.67, also reload System UI and FlipHome.

**Restore cover long-press menus** is off by default under **Settings → Cover screen behavior → System shortcuts**. Enable it to long-press notifications in the expanded, unlocked cover shade or the volume and brightness sliders in Control Center. With **Full-width notifications** enabled, the card expands while the menu buttons keep their camera clearance. Reload System UI if it has not loaded the updated module.

For regular app layouts, select an app under **Settings → Hide cover-screen state**, grant its LSPosed scope, and reopen the app. The separate Rust Gallery experiment uses package metadata and the available framework interfaces rather than a list of device or Gallery versions. It is off by default, preserves window size and scaling, and does not guarantee access to the full native Gallery home screen. Java Gallery keeps its app-level scope. The Rust experiment and follow-system scaling require the updated module to load in System Framework after a manual device restart.

Under **Settings → Cover screen behavior**, the optional portrait rotation fix is off by default; it does not require landscape adaptation. The landscape status-icon and clear-button positions were confirmed on MIX Flip 2 / HyperOS 4. Both HyperOS 3 targets have separate ROM-based checks, not device acceptance for these changes. Reload System UI after updating to use the panel fixes, and FlipHome for the search changes.

On the first-generation MIX Flip running HyperOS 3, you can dismiss the notification list opened from the cover-screen bell and use the side controls again without opening a notification. Reload System UI after updating to load this fix.

The 0.7.4 Search and Edit button appearance has user acceptance. The newer search gestures and haptics have host and firmware checks; on-device behavior may vary. Live blur remains experimental and can vary by video content and firmware.

Cover detail panels keep their native actions and scrolling, use the display's camera-safe area, and restore the main panel's opacity after returning. Reload System UI to load these changes. The cover-app eligibility switch now bypasses stale interception-cache entries while enabled; this correction has ROM and logic verification, with affected apps on other firmware still awaiting device verification. Its system-framework hooks load after a manual device restart.

Live blur uses one region across the rounded app corners and the side area while the app is settled. During page changes, recent-task gestures, and notification shade animations, blur is confined to the side area. The clear app edge preserves different corner radii where per-corner transactions are available and uses the existing fallback otherwise. Reload FlipHome and System UI after updating so both hosts load the matching module version.

Framed screenshots support the verified Screenshot 1.6.3.44 and 1.6.3.47 pipelines while retaining the older modern and legacy paths. Unknown future Screenshot builds may require additional compatibility work. Quick restart sends process termination requests; the system restarts hosts as needed, and a sent request does not by itself confirm that the module has loaded.

Quick-restart result reporting uses a file-reading API available at the app's minimum Android API level (35). The status screen distinguishes a host that failed to load, is reloading, or still needs a reload after an update.

Under **Cover keyboard** (外屏输入法), choose the system keyboard, the current inner-screen keyboard, or a fixed enabled service. Enable adaptation and grant the LSPosed scope for each keyboard that needs camera clearance. The full-width and side sliders are independent per input service. Existing enabled services inherit the previous values when upgrading from the older global sliders; new services start at the defaults. WeType uses its own layout when recognized, with the general adapter as a fallback. Doubao 1.5.11 additionally refreshes its pinyin, candidate, highlight and expand-arrow rows after typing and rotation. When upgrading from 0.7.21, restart the phone once for the new framework policy. With the policy from 0.7.26 or later already loaded, restarting the affected keyboard process is sufficient for this adapter update.

Running the module requires a compatible rooted device and an LSPosed implementation supporting libxposed API 101 or newer. The companion app uses libxposed service API 102, with capability checks for features that require newer framework support.

## Build

Requirements:

- JDK 17 or a later version supported by the bundled Gradle version.
- Android SDK Platform 37 (Android 17), Android SDK Command-line Tools, and the build tools required by the Android Gradle plugin.
- Access to Google Maven, Maven Central, and the Gradle distribution server for the first build.

Set `ANDROID_HOME` to your Android SDK directory, or create an untracked `local.properties` containing `sdk.dir=<your-sdk-directory>`.

The Gradle wrapper pins Gradle 9.6.1 and verifies its distribution checksum. Dependency versions are defined in the Gradle build files.

`lint.xml` narrowly exempts intentional non-SDK reflection in the listed LSPosed host integration classes from `BlockedPrivateApi`; other lint checks remain enabled.

```sh
./gradlew :app:assembleRelease --no-daemon --max-workers=1
```

Output:

```text
app/build/outputs/apk/release/app-release-unsigned.apk
```

The release build uses R8 to shrink the APK while keeping the LSPosed entry point and reflected settings fields. This local build is unsigned; sign it with your own key before installation. To update an installation from GitHub in place, use the publisher-signed APK from [Releases](https://github.com/lilyzhaun/flipduo/releases).

For a locally debug-signed development APK:

```sh
./gradlew :app:assembleDebug --no-daemon --max-workers=1
```

The public source distribution does not include private signing material, test suites, device dumps, or development logs. They are not required to build the application.

## Source layout

| Path | Contents |
| --- | --- |
| `app/src/main/` | Companion app, Android resources, manifest, and bundled license notices |
| `native-hook/src/` | Java module implementation and shared runtime code |
| `native-hook/resources/` | Module entry points and scope declarations |
| `gradle/wrapper/` | Official Gradle wrapper and pinned distribution configuration |
| `licenses/` | Additional license texts |

## Source releases

**0.7.71 (239)**: [complete source](https://github.com/lilyzhaun/flipduo/tree/v0.7.71) · [changes since 0.7.69](CHANGELOG.md#0771) · [signed APK](https://github.com/lilyzhaun/flipduo/releases/tag/v0.7.71).

The direction fix applies to compatible Xiaomi Compass 16.x and 17.x releases when the cover screen is rotated 180° and FlipDuo is enabled. Grant the Compass scope under **Settings → Compatibility → Cover compass direction fix** (设置 → 兼容设置 → 外屏指南针方向修复) if needed, then fully close and reopen Compass.

The stock versions checked were 16.2.7.1 and 17.1.7.1. If a newer build already compensates for rotation and the heading is reversed, remove Xiaomi Compass from FlipDuo's LSPosed scope and reopen Compass.

For Sogou, make sure **Sogou Input Method for Xiaomi** is enabled in FlipDuo's LSPosed scope. In **Home → Quick restart**, select only that keyboard and confirm. The white arc fix was confirmed on MIX Flip 2 with HyperOS 4. Both HyperOS 3 targets were checked against their ROMs; their stock light keyboards already have a transparent cutout.

For the older 0.7.9 (177) APK, use [`v0.7.9-full`](https://github.com/lilyzhaun/flipduo/releases/tag/v0.7.9-full). The earlier `v0.7.9` tag contains only the notification fix on top of 0.7.4.

Update in place to retain app settings. For ADB installation, explicitly use the non-incremental path:

```sh
adb install --no-incremental -r flipduo-0.7.71.apk
```

The public build configuration omits private instrumentation-test dependencies and local SDK paths. It contains the complete production sources needed to build this version, rather than a byte-for-byte reproduction of a publisher-signed APK.

## License and attribution

FlipDuo contains GPL-3.0-only code and AGPL-3.0-only adaptations from [parallelcc/MixFlipMod](https://github.com/parallelcc/MixFlipMod) and [HyperCeiler](https://github.com/ReChronoRain/HyperCeiler). The GPL and AGPL portions retain their respective licenses; their combination is permitted under section 13 of each license. See [LICENSE](LICENSE), [AGPL-3.0-only](licenses/AGPL-3.0-only.txt), and [NOTICE.md](NOTICE.md) for details and upstream attribution.

Redistribution of covered binaries must satisfy the applicable corresponding-source and notice requirements. This includes the modified application, not only links to its upstream projects.
