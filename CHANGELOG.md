# Changelog

## 0.7.71

Changes since 0.7.69:

- Keep the **Ring** and **Home screen** controls on expanded phone cards clear of the cover cameras when reopening a card or switching devices.
- Fix gaps on both sides of the blurred background when phone and smart light cards load or update.

## 0.7.69

Changes since 0.7.67:

- **Cover Control Center:** optionally show Xiaomi's smart device cards using the system's device list and lock-screen permissions. The feature is off by default.
- **Expanded cards and device details:** grant Xiaomi Interconnectivity access in LSPosed to keep controls clear of the cameras. The device list leaves room for the cover controls and the selected side background.

## 0.7.67

Changes since 0.7.64:

- **Doubao Input Method 1.5.11:** keep the pinyin row, candidate words, selected-candidate highlight and expand arrow inside the cover candidate area after typing and rotating the phone.

- **Cover keyboard settings:** store camera-clearance scales independently for each input service, while retaining the existing keyboard selection and LSPosed scope flow.

## 0.7.66

Changes since 0.7.65:

- **Cover keyboard settings:** separate keyboard selection from camera clearance, authorization and effectiveness status. Each enabled keyboard has its own two portrait scale controls and a per-keyboard reset action.

## 0.7.65

Changes since 0.7.64:

- **Doubao Input Method 1.5.11:** add a cover-screen layout adapter for the keyboard and candidate area, with camera-safe space for the full-width portrait orientation.

- **Third-party keyboards:** improve the full-width camera-overlap check after a keyboard stops refreshing its window.

## 0.7.64

Changes since 0.7.63:

- **Xiaomi Compass:** The 180° cover-screen correction now applies to compatible 16.x and 17.x releases. If Compass already has LSPosed access, fully close and reopen it after updating FlipDuo.

## 0.7.63

Changes since 0.7.56:

- **Xiaomi Compass:** On the cover screen, turning the phone upside down now adjusts the dial, heading and direction label together, including when app scaling is enabled. Supports Compass 16.2.7.1 and 17.1.7.1.
- **Sogou Input Method for Xiaomi:** Fixed the white arc under the camera on the default light keyboard after a Sogou hot update. Key positions and touch targets are unchanged.

Update in place to keep your settings. Grant Xiaomi Compass access under **Settings → Compatibility → Cover compass direction fix**, then fully close and reopen Compass. For Sogou, enable its LSPosed scope and restart just the keyboard using **Home → Quick restart**.

## 0.7.56

Changes since 0.7.55:

- **Expand "Hide cover screen state" to confirmed cover-UI apps:** adds Weather (`com.miui.weather2`), Mi Home (`com.xiaomi.smarthome`), NetEase Cloud Music (`com.netease.cloudmusic`, including the player screen), Xiaomi Music (`com.miui.player`, including the player screen), Weibo (`com.sina.weibo`), Meitu (`com.mt.mtxx.mtxx`), and Tencent News (`com.tencent.news`) alongside the seven original stock apps. Keeps a concise curated list and only shows the added apps when installed (or already selected).
- **Complete cover-state and entry interception:** covers `FlipHome`'s `miui.fliphome.default` second-entry redirect for Mi Home, NetEase Cloud Music, Weibo, Meitu, and Tencent News; adds per-app system-framework overrides for cover `Configuration.screenType` (including native runtime Weather), `SettingsProvider` (`device_posture` and `current_device_state`), and `DeviceStateManagerService` (sync queries and async callbacks); and completes app-process readers for `MiuiMultiDisplayTypeInfo` and both `persist.sys.multi_display_type` and `persist.sys.muiltdisplay_type`.

Restart the phone once after updating from 0.7.55 to load the updated system-framework and FlipHome hooks, then grant the requested scopes and reopen selected apps. Accepted by the user on MIX Flip 2 / HyperOS 4. The corresponding `PerformLaunchAction`, `DeviceStateManagerService`, `ContentProvider$Transport`, `Configuration.screenType`, and `MiuiMultiDisplayTypeInfo` contracts were checked against MIX Flip / HyperOS 3 and MIX Flip 2 / HyperOS 3 ROMs; those two HyperOS 3 variants have not been tested on devices for this update.

## 0.7.55

Changes since 0.7.54:

- **Stop repeated background wakeups:** System UI and FlipHome no longer push cover radio status into FlipDuo's `RuntimeProvider` in the background. Live preview radio state is now requested on demand only while the manager preview is active in the foreground, and System UI skips redundant status broadcasts when no displayed battery, Wi-Fi, or cellular field has changed.

Reload FlipHome and System UI after updating from 0.7.54. The 0.7.55 fix was accepted by the user on MIX Flip 2 / HyperOS 4. The on-demand request path uses standard ordered broadcasts and existing permissions; the MIX Flip / HyperOS 3 and MIX Flip 2 / HyperOS 3 targets have not been tested on devices for this update.

## 0.7.54

Changes since 0.7.50:

- **Allow cover fingerprint and face prompts** (Settings → Cover behavior → System entries, off by default): on HyperOS 4, allows the native system biometric and device-credential dialog to appear on the unlocked cover screen instead of showing the "Continue on the inner screen" toast and cancelling the request. Covers side fingerprint, face, and credential prompts without changing system authentication verification or biometric strength levels. Prompts requiring sensors unavailable on the cover still keep the stock prompt.
- **Cover notification scrolling:** when the unlocked cover notification shade has scrolled down, dragging downward scrolls back toward the top instead of being captured as a single-notification pull gesture. Once at the top, pulling down still expands a notification.
- **Camera-edge glass controls:** pressed cover buttons beside the camera region shift slightly into the safe area with their icons so the lifted glass silhouette is not clipped at the control-strip edge.

Reload FlipHome and System UI after updating from 0.7.50. The 0.7.54 release was accepted by the user on MIX Flip 2 / HyperOS 4. The corresponding interfaces were checked separately against the MIX Flip / HyperOS 3 and MIX Flip 2 / HyperOS 3 ROMs; those two HyperOS 3 variants have not been tested on devices for this update.

## 0.7.50

Changes since 0.7.44:

- Cover controls use a softer glass finish. Round buttons and shared capsules expand under your finger, bend toward the touch, and spring back when released. A recognized long press gives an extra pulse; dragging off a key keeps the glass lifted without activating another key.
- Desktop controls pick up the wallpaper tone. The tint and local blur move with the glass on press and release, including near the screen edge.

Reload FlipHome after updating from 0.7.44. The updated interaction was accepted by the user; the wallpaper and touch interfaces were checked separately against the MIX Flip / HyperOS 3 and MIX Flip 2 / HyperOS 3 and 4 ROMs. The two HyperOS 3 variants have not been tested on devices for this update.

## 0.7.44

Changes since 0.7.33:

- **Cover app display** applies per-app content size to more Xiaomi system apps, including apps that previously ignored the setting. Resized apps receive the correct layout area when they reopen or relayout.
- **Cover desktop** adds an optional mode that hides app names and reduces spacing between rows in both the three- and four-column layouts. Search, editing, and reordering remain available.
- **Restore cover long-press menus** also enables the native volume and brightness details in the unlocked cover Control Center. Both panels fit clear of the cameras. The volume slider expands into the available channels, with visible tracks at low volume and native timer controls, then returns to its original position on dismissal.

The desktop label and long-press options are off by default; saved choices are retained. When upgrading from 0.7.33, restart the phone once to load the updated system-framework scaling policy and reopen the affected apps. The volume fix was accepted on MIX Flip 2 / HyperOS 4. The relevant interfaces were checked separately on MIX Flip / HyperOS 3 and MIX Flip 2 / HyperOS 3; those devices have not been tested for this release.

## 0.7.33

Changes since 0.7.30:

- **Cover app display** lists installed system and user apps for the current user, including packages without a launcher icon. Apps with the same name show their package names and keep separate scale settings. You can also enter an exact package name if an app is missing from the list.
- With landscape adaptation enabled, the recents button opens the cover launcher's own task view from either landscape orientation, including from games. The launcher controls the card layout, orientation and background blur; selecting a card returns to the app in its own orientation.
- Long-press actions follow the displayed task card and stay clear of the landscape control strip. Buttons no longer overlap at the screen edge, and rotating the display closes the old menu.
- Fix the cover keyboard opening with the wrong layout until the phone is rotated. WeType now updates its keys as soon as its input view is ready.

When upgrading from 0.7.30, reload FlipHome for recents and restart any keyboard using cover adaptation for the first-open fix. These changes do not require a phone restart. The recents paths were checked against all three target ROMs; the two HyperOS 3 targets have not been device-tested for these changes.

## 0.7.30

Changes since 0.7.21:

- Keep using the inner-screen keyboard when folding the phone. You can also keep Xiaomi's default behavior or select a specific enabled keyboard for the cover screen.
- Turn on camera clearance for individual third-party keyboards. In portrait with the cameras at the top, the keyboard tries to fit full-width below them; if it does not fit, or if the cameras are at the bottom, it uses the space beside them. The two orientations have separate scale controls. The keyboard remembers a working full-width scale between openings and waits for rotation to settle before adjusting it.
- WeType uses its own keyboard layout when FlipDuo recognizes the installed version's layout code. An update or downgrade triggers a new lookup, so a renamed class alone no longer disables the adapter. If the layout cannot be recognized, WeType uses the general keyboard adaptation. Its saved keyboard height is preserved.
- Turn off landscape app-side rounding without disabling portrait rounding.
- Per-app cover display modes and content sizes can be reapplied after updating FlipDuo. **Refresh** resends saved settings if needed.

Keyboard adaptation is off by default. Enable it and grant the LSPosed scope for each keyboard you want to adapt. When updating from 0.7.21, restart the phone once to load the new framework policy. If the policy from 0.7.26 or later is already loaded, only the affected keyboard process needs to restart for the adapter update. WeType 4.0.1 and 4.0.2 layout discovery was checked against their DEX files; visual layout and key hit targets in 4.0.2 have not been verified on a device.

## 0.7.21

Changes since 0.7.19:

- Long-press a card in the vertical cover-screen recents layout to open that app's display mode and content size settings. Enable the recent-task long-press option under **Settings → Cover screen behavior**. The shortcut is available for single-app cards belonging to the current user; horizontal cards still open system app info.
- The full-featured release APK is now 3.85 MB, down from 25.93 MB, and uses the same signing key for in-place updates.
- Restore the thumbnail to its normal size after a long press. Dismissing the menu, choosing an action, or pressing the next card no longer leaves a thumbnail shrunk.
- Keep the recent-task menu open when an unrelated setting changes, such as a camera-ring color.
- Show failed, reloading, or stale hosts accurately in the module status screen. Quick-restart results can also be read on Android versions before API 36.1.

After updating from 0.7.19, reload FlipHome for the recents changes and System UI for the settings refresh changes. The recents touch paths were checked against all three target ROMs; neither HyperOS 3 target has on-device verification for this fix.

## 0.7.19

Changes since 0.7.17:

- Use one continuous live-blur region across the app's rounded corners and the cover side area to smooth the seam. During recent-task gestures, app transitions, or notification shade animations, the blur stays in the side area until the transition settles.
- Make the long-pressed notification card follow **Full-width notifications**. The native menu actions keep their camera clearance.

Reload FlipHome and System UI after updating so both hosts use the same version. The relevant paths were checked against the MIX Flip HyperOS 3 and MIX Flip 2 HyperOS 3 and 4 ROMs; the HyperOS 3 variants have not been tested on devices for these changes.

## 0.7.17

Changes since 0.7.14:

- Add an optional native long-press menu for notifications in the expanded, unlocked cover-screen notification shade. The switch is off by default under Settings → Cover screen behavior → System shortcuts.
- Rename the Fullscreen apps page to Cover app display (外屏应用显示). Each app keeps its saved display mode and content size, including custom sizes in Follow system mode.
- Open Settings directly from Home and load settings rows as they scroll into view. The cover-screen preview is now in Layout.

Reload System UI after updating to load the notification menu option. Its dispatch paths were checked against the MIX Flip HyperOS 3 and MIX Flip 2 HyperOS 3 and 4 ROMs; on-device menu behavior remains unverified.

## 0.7.14

Changes since the complete 0.7.9 release (`v0.7.9-full`):

- Add an optional fix for Control Center cards staying offset after rotating the cover screen back to portrait. It is off by default and works independently of landscape adaptation.
- With landscape adaptation enabled, the notification shade and Control Center stay open during layout updates. With the cameras at the top, the status icons stay above the brightness and volume sliders instead of jumping onto them. With the cameras at the bottom, the clear-notifications button sits beside them, aligned with their center and clear of the cards.
- The cover launcher Search button now provides tap feedback when haptics are enabled. Swipe left to leave search; vertical scrolling and text editing keep their normal behavior.
- The opt-in Rust Gallery regular-layout experiment no longer requires an exact device, firmware, Gallery version, or split-package configuration. The Java Gallery path is unchanged. Full access to the native Gallery home screen still needs device confirmation.

The landscape status-icon and clear-button changes were confirmed on MIX Flip 2 / HyperOS 4. Layout and rotation checks also used the separate MIX Flip and MIX Flip 2 HyperOS 3 ROMs; the new behavior has not been verified on either HyperOS 3 device.

## 0.7.9

Changes since 0.7.4:

- Choose the regular layout on the cover screen for supported Xiaomi apps: Calendar, Contacts and Dialer, Clock, Messaging, Recorder, Calculator, and compatible Gallery versions. This is off by default and can be enabled per app.
- A separate experimental Gallery switch targets MIX Flip 2 on `OS4.0.4.0.XOHCNXM` with Rust Gallery `5.4.3.12-1116-cn`. It preserves the actual window size and scaling; access to the full Gallery home screen still needs device confirmation.
- Set cover-screen content size per app from 70% to 110% in Follow system mode. Restore 100% for the system default without changing the app's fullscreen scale.
- The clock preview follows seconds and time-zone changes, and long clock formats stay within their lines. App search now shows the right icons when rows are reused.
- Control Center detail panels keep a stable top margin when the cover status bar is hidden. If a host component cannot start, other status and event controls can still load.
- On the first-generation MIX Flip running HyperOS 3, closing the notification list opened from the cover-screen bell now restores access to the side controls. There is no need to open a notification first.

## 0.7.4

Changes since 0.6.150:

- Choose three or four columns in FlipHome's native cover app list. Scrolling, editing and drag-to-reorder remain available.
- Search installed, launchable apps by name or package and open a result on the cover screen. The optional Search button matches the stock Edit button's size and rounded ends. Searches stay on the device and have no history.
- Optionally double-tap a blank part of the cover app list to lock the screen (off by default).
- Choose separate tap actions for the status indicator and the clock under Control Area Actions. They open Wi-Fi settings and Clock by default; Calendar is also available. Existing navigation long-press settings are retained.
- Customize the clock's two lines independently, with a format preview and optional seconds.

## 0.6.150

Cumulative changes since 0.6.147:

- Restore native long-press actions for cover-screen control-center buttons.
- Make native detail panels more compact and keep their content outside the camera cutout, while preserving scrolling and usable touch targets.
- Restore the control center's normal opacity and scale after returning from a long-press detail panel.
- Prevent stale app-interception decisions from overriding the cover-app eligibility switch, including previously blocked system apps. Temporary allow decisions no longer persist in this cache after disabling the option.

The control-center changes are user-accepted on MIX Flip 2 / HyperOS 4. The eligibility-cache correction has ROM and logic verification; affected apps on other target firmware still require device verification. Reload System UI for the control-center changes. The eligibility correction also requires the updated system-framework hooks, which load after a manual device restart.

## 0.6.147

Cumulative fixes since 0.6.144:

- Fix app-edge blur overlap during page transitions and recent-task gestures.
- Match corner fill colors to the side backdrop while preserving the existing corner radii.
- Fix the transient app-edge white strip when returning from the notification shade.
- Restore framed PNG screenshots with system Screenshot 1.6.3.47, retaining the verified 1.6.3.44 and older capture paths.

These fixes are user-accepted on MIX Flip 2 / HyperOS 4. Other target environments retain the verification limits described in the README. Reload FlipHome and System UI after updating so both hosts use the new module code.

## 0.6.144

- Fix the reported white-strip flash at the app edge when pulling down the notification shade or switching pages with live blur fill enabled.
- Preserve asymmetric corners with continuous app-edge restoration on firmware supporting per-corner transactions, while retaining the existing compatibility path elsewhere.

## 0.6.143

- Add the FlipDuo GitHub repository link to the About page.
- Let users choose Lanzou Cloud or the latest GitHub Release when getting updates. The Lanzou password is shown in the channel picker; links open only after selecting a channel.

## 0.6.142

Cumulative changes since 0.6.138:

- Add a home-screen quick-restart dialog for Screenshot, Sogou Input Method for Xiaomi, FlipHome, and System UI. Select individual scopes or all four and confirm to send restart requests for the current Android user. Root access is required; per-scope results distinguish sent requests, inactive processes, and failures.
- Use native miuix dialog buttons and a lightweight multi-select list, with select-all above the list and fixed bottom actions.
- Consolidate MixFlipMod attribution under Open-source licenses and include HyperCeiler attribution for the quick-restart flow.
- Restore framed cover-screen screenshots with system Screenshot 1.6.3.44, including the native hardware-to-software bitmap conversion. Retain the older modern and legacy screenshot paths, the original preview/editing images, and PNG transparency for framed exports.

The screenshot correction is user-accepted on MIX Flip 2 / HyperOS 4. Other target environments retain the verification limits described in the README.

## 0.6.138

Cumulative changes since the previous public source version, 0.6.118:

- Add names and renaming for the three local appearance presets, with clearer primary and secondary actions throughout settings.
- Add per-user cover-screen keyboard selection from enabled input methods, preserving the system's fold/unfold behavior and other modules' policy when no keyboard is selected. WeType is excluded from the picker.
- Share the live blurred backdrop with cover controls and retain readable control backgrounds while the source is unavailable. Pause live fill when system blur is unavailable, and improve transition and surface-release coordination.
- Extend the bottom-overlay option to application bottom compatibility insets on firmware providing the native exemption API. Restart affected apps after changing this option; first-generation HyperOS 3 retains overlay-only behavior.
- Correct recent-task long-press menu initialization and improve framed screenshot integration with the supported legacy capture pipeline.

Live blur remains firmware- and content-dependent. Compatibility targets are not universal device verification; see the README.

## 0.6.118

- Correct inverted application-side corners on the first-generation MIX Flip by applying its panel installation orientation to its own corner radii. The shared correction also covers recent-task transitions, previews, and framed screenshots.

## 0.6.117

- Publish the initial production-source distribution of FlipDuo.
- Correct full-width cover notifications when the firmware reconstructs the physical camera cutout.

See the matching version tag for the source corresponding to this release.
