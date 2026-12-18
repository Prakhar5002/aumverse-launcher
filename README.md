<div align="center">

# AumVerse Launcher

**A calm, fast Android home screen with two personalities: a distraction-free _Minimal_ UI and a faithful _iOS-style_ UI.**

Plus a StandBy-style Focus mode, One UI-style widgets, and private hidden apps, with no ads, no trackers and no third-party libraries.

![Android](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.x-7F52FF?logo=kotlin&logoColor=white)
![Dependencies](https://img.shields.io/badge/dependencies-none-success)
![Tests](https://img.shields.io/badge/unit%20tests-82-blue)

</div>

---

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/welcome.png" width="220" alt="First run: choose Minimal or iOS over a live preview"><br><sub>First run: pick a style, live</sub></td>
    <td align="center"><img src="docs/screenshots/minimal-home.png" width="220" alt="Minimal home with flip clock and favourite apps"><br><sub>Minimal home</sub></td>
    <td align="center"><img src="docs/screenshots/ios-home.png" width="220" alt="iOS-style home screen with dock"><br><sub>iOS home</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/edit-mode.png" width="220" alt="Edit mode with outlines around the clock and apps"><br><sub>Edit mode: drag the clock and apps</sub></td>
    <td align="center"><img src="docs/screenshots/clock-style.png" width="220" alt="Clock style sheet with size, thickness, width and colour"><br><sub>Clock styles, thickness, width, colour</sub></td>
    <td align="center"><img src="docs/screenshots/app-library.png" width="220" alt="App Library with automatic folders"><br><sub>App Library</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/today-view.png" width="220" alt="Today View with date, battery and clock widgets"><br><sub>Today View widgets</sub></td>
    <td align="center"><img src="docs/screenshots/widget-picker.png" width="220" alt="Widget picker with large previews"><br><sub>Widget picker</sub></td>
    <td align="center"><img src="docs/screenshots/favourites-picker.png" width="220" alt="Full-screen picker for home apps"><br><sub>Choose your home apps</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/app-list.png" width="220" alt="App list in a grid with A to Z index"><br><sub>App list with A–Z index</sub></td>
    <td align="center"><img src="docs/screenshots/action-menu.png" width="220" alt="Action menu sheet with icons"><br><sub>Action menus</sub></td>
    <td align="center"><img src="docs/screenshots/settings.png" width="220" alt="Settings with style switcher"><br><sub>Settings: switch styles any time</sub></td>
  </tr>
</table>

<p align="center"><img src="docs/screenshots/focus-mode.png" width="680" alt="Focus mode: landscape clock and calendar"><br><sub>Focus mode, StandBy for Android</sub></p>

## Why

Most launchers are either beautiful or calm. AumVerse tries to be both. Pick the look that suits you and switch any time from Settings. Your apps, hidden apps and preferences carry over between styles.

- **Minimal:** a text-first home that helps you open what you need and put the phone down.
- **iOS:** pages, dock, folders, App Library, Today View and Spotlight, for anyone coming from an iPhone.

## Features

### Minimal UI
- Big, customisable clock: many styles (digital, flip, analog + date, dot-matrix, LCD, word clock…), size slider and auto colour that adapts to the wallpaper
- Drag the clock and your favourite apps anywhere in **edit mode** (long-press empty space)
- Battery and screen-time **info chips**
- **Niagara-style A–Z bar** on home: slide to browse apps by letter, release to open the list there
- App list with **recent apps**, a compact A–Z index, and a floating search button within thumb reach
- Optional wallpaper (blurred behind the app list), corner shortcut buttons, swipe gestures

### iOS UI
- Home pages with dock, folders, and the **jiggle edit mode**
- **App Library** with automatic categories, your own folders and search: drag folders and the apps inside them into any order, drag an app out of a folder onto another one, and rename or delete any folder
- **Today View** widgets page to the left of home
- **Spotlight** (swipe down) with recent and suggested apps, web and in-app search shortcuts
- Interactive, finger-following swipe animations (can be turned off to save battery)

### Focus mode: StandBy for Android
- Landscape, always-on, pure-black screen for your desk or nightstand
- Swipe between a **digital** and an **analog** clock
- Right side: **calendar · Pomodoro timer · now playing · your widgets**
- Status pills (Wi-Fi, Bluetooth, battery…), weather, and a hidden ✕ to exit

### Widgets, One UI-style
- Widget picker with collapsible apps, **large previews**, sizes, descriptions and search
- **Widget settings** per widget: background on/off, opacity, colours (including *from wallpaper*) and the **One UI corner shapes**
- Resize menus, unlimited widgets, and a widget's own settings when its app provides them

### Privacy
- **Hidden apps** behind a PIN (stored only as a salted PBKDF2 hash; setting it needs your fingerprint or screen lock)
- Nothing on screen hints that hidden apps exist; they never show up in search, suggestions, pickers or backups
- Growing lockout after wrong PINs, and backups never reveal or un-hide your hidden apps
- No analytics, ads, accounts or trackers. The only network request is optional weather from [Open-Meteo](https://open-meteo.com) (no account, no API key), for the city you choose
- Nothing is backed up to the cloud or copied to a new phone automatically; Settings → Privacy → *What AumVerse uses* explains every permission
- Full details: [Privacy Policy](PRIVACY.md)

### And more
Backup and restore of settings · default-home prompt · notification dots · grayscale and double-tap to lock · respects Android's *Remove animations*.

## Getting started

**Requirements:** Android 14 or newer (minSdk 34, targetSdk 35), and JDK 17 to build.

```bash
git clone https://github.com/Prakhar5002/aumverse-launcher.git
cd aumverse-launcher
./gradlew installRelease      # phone connected via USB or Wi-Fi ADB
```

Then open **AumVerse Launcher** and accept *"Set as default home app"*. To go back, choose your old launcher in **Settings → Apps → Default apps → Home app**.

> The release build uses the debug signing key so it installs straight away. Use your own keystore for anything you distribute.

Run the unit tests:

```bash
./gradlew testReleaseUnitTest
```

## How it's built

- **100% Kotlin, framework views only:** no AndroidX, no Compose, no third-party libraries. A small APK, fast start-up and nothing running in the background.
- One `MainActivity` hosts interchangeable home UIs through a small `HomeUi` / `Shell` interface, so each style owns its own views while sharing apps, widgets, search and settings.
- Pure logic (layouts, placement, Pomodoro, PIN hashing, widget shapes…) is kept free of Android so it can be unit-tested on the JVM.

```
app/src/main/java/com/prakhar/calmlauncher/
├── MainActivity.kt        # shell: apps, search, widgets, settings, Minimal UI
├── HomeUi.kt              # HomeUi / Shell contracts + settings rows
├── SettingsScreen.kt      # the Settings screen
├── FocusActivity.kt       # Focus (StandBy) mode
├── FocusPages.kt          # pager, analog face, Focus page views
├── WidgetPicker.kt        # One UI-style widget picker
├── WidgetStyle.kt         # per-widget settings: background, colours, shapes
├── HiddenLock.kt          # hidden-apps PIN
├── Prefs.kt               # settings + backup / restore
└── ios/                   # the iOS UI: pages, App Library, Today View, Spotlight
```

## Contributing

Issues and ideas are welcome. Please open an issue to discuss a change before sending a pull request.
