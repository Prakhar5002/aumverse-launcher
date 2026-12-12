# AumVerse Launcher: multiple UI styles ("Minimal" + "iOS")

Date: 2026-12-12 · Status: draft for approval

## Intent

AumVerse Launcher (personal Android launcher, Kotlin, framework views only, package
`com.prakhar.calmlauncher`, target: Samsung S25 Ultra / Android 15+) gets **selectable UI
styles**. Today's look becomes **"Minimal"**. A second style, **"iOS"**, recreates the iPhone
home-screen *layout and behaviour* so that **people moving from iPhone feel at home**:
their hands should already know what to do. Where iOS and Minimal behave differently,
iOS mode follows iOS.

Users switch styles at any time. Settings are split into **UI-specific** and **general**.

## Goals

- Rename current UI to "Minimal" with **zero behaviour change**.
- New "iOS" UI at **scope C**: paged icon grids, dock, page dots, wallpaper, jiggle mode,
  folders, App Library, widgets in the grid, swipe-down search.
- Instant switching between styles inside the same home app; each style keeps its own layout.
- Settings menu reorganised: UI style picker → style-specific section → General section.

## Non-goals

- Apple artwork, fonts, icons or branding (layout/behaviour only).
- iOS lock screen, Control Center, Today view / left-of-page-1 widget page, Siri Suggestions.
- Notification **counts** (Android only exposes "has notifications"); badges show a dot.
- Cloud sync, multiple users.

## Anti-goals (would be failure even if it "works")

- Minimal changes behaviour or gets slower after the refactor.
- The default home app gets reset/prompted when switching styles (Samsung treats a changed HOME
  component as "launcher changed"; this was a real bug already fixed: Back must never leave home).
- Background work / battery drain added: no polling, no services beyond existing opt-in ones.
- New third-party/AndroidX dependencies (keep APK ~200 KB, low memory).

## Constraints

- Framework views only, no AndroidX. minSdk 34, targetSdk 35, Kotlin 2.1, AGP 8.8.
- Single `MainActivity` declared as HOME; must stay the only HOME component.
- Existing user data in SharedPreferences `calm` / `calm_counts` must keep working (it all becomes
  Minimal + General settings; nothing is lost).
- Battery rules already in place stay: work only while home is visible; widgets listen only while
  visible; icons rendered once and cached (`IconCache`).
- Back on home does nothing; Back in sub-screens closes them (existing `OnBackInvokedCallback`).

## Approaches considered

1. **One home activity with swappable UI modules (chosen).** Shared core (app list/search,
   settings, general features, back handling, package callbacks, permissions, services) + a
   `HomeUi` per style. Switching swaps the module's view tree in place. Write shared code once,
   instant switch, default launcher never changes. Cost: careful refactor of the 1,754-line
   `MainActivity` first, with Minimal re-verified.
2. Two HOME activities toggled with `setComponentEnabledSetting`: rejected: Samsung resets /
   prompts default launcher when the HOME component changes; shared code duplicated.
3. if/else inside the current file: rejected: file would double; every change risks the other UI.

Paging/drag implementation: **framework-only** custom views (no ViewPager2/RecyclerView), to keep
the no-dependency rule. (Builder's call on internals.)

## Architecture (decided)

- `MainActivity` = **shell**: owns lifecycle, insets, back callback, LauncherApps callback,
  `AppRepo`, `IconCache`, `Prefs`, `NotificationDots` hookup, permissions, dialogs/menus,
  launching apps (incl. "pause before opening"), widget host, weather fetch, settings menu.
- `interface HomeUi` (names are the builder's call), roughly:
  `create(root)`, `destroy()`, `onResume/onPause/onStart/onStop`, `onAppsChanged(apps)`,
  `onDotsChanged()`, `onBack(): Boolean`, `onNewIntent()` (Home pressed), `dispatchTouch(ev): Boolean?`,
  `settingsItems(): List<MenuItem>`.
- `MinimalUi`: today's home column, clock styles, favourites list + drag reorder, corner buttons,
  info row, swipe gestures, A–Z app list (drawer) with search. Moved, not rewritten.
- `IosUi`: everything in "iOS UI spec" below.
- Shared **search** component (calculator → apps → settings → contacts → "Search in Settings" → web)
  is reused by both: Minimal's drawer search and iOS swipe-down search.
- Style stored as `ui_style` ("minimal" | "ios"), default "minimal". Switching: shell destroys the
  current `HomeUi`, creates the other, no activity restart.
- First launch after install with no `ui_style` saved: keep Minimal (existing users). A one-time
  "Choose your style" prompt is shown only on a fresh install (no favourites saved).

## Settings split (decided)

Menu structure:
```
UI style: [Minimal ▾]
<Style> settings   (only the active style's section is shown)
General
```

**Minimal-only:** clock style (8), home apps size & spacing, favourites (max 12), battery /
screen-time row, bottom-left / right buttons, swipe left / right opens, font, app icons
(white/colour/off), app list layout (list/grid 4/5) + A–Z bar, app list text size, widgets (Minimal slot).

**iOS-only:** icon size, show icon names, columns (4/5, default 4), dock on/off, App Library on/off,
"new apps go to": Home screen / App Library only, wallpaper dimming, add widget.

**General (all styles):** hidden apps, pause before opening, notification dots (each UI renders its
own: dot next to label in Minimal; red badge dot on icon corner in iOS), double-tap to lock,
grayscale, weather city, search options (contacts in search, open keyboard on search),
permissions & access, back up / restore (one file, all styles), change default home app.

Hidden apps are hidden everywhere (iOS grid, folders, App Library, search).

## iOS UI spec (decided with user)

Layout
- **Wallpaper:** the phone's system wallpaper shows behind iOS mode (window shows wallpaper only
  in iOS; Minimal stays pure black). Optional dimming setting.
- **Pages:** grid of icons, **4 columns** (5 optional) × as many rows as fit the screen
  (≈6 on S25 Ultra), app name under each icon. Swipe left/right between pages with snapping.
  **Page dots** above the dock.
- **Dock:** up to 4 apps, rounded translucent bar at the bottom, no names.
- **Icons:** app's real icon, shown as a rounded square ("iOS-like" mask; builder decides how to
  normalise non-adaptive icons). Notification badge = red dot at top-right.
- **Folders:** rounded tile showing up to 9 mini icons; tap opens a centred panel (folder name +
  grid, paged if large); rename in the panel. Created by dragging an icon onto another in
  jiggle mode; folder auto-dissolves when one app is left.
- **Widgets:** Android app widgets placed on grid pages, occupying cell spans (e.g. 2×2, 4×2,
  4×4); added from jiggle mode "+" or settings; removable in jiggle mode. Widgets only listen while
  home is visible (existing rule).
- **App Library:** the page after the last home page: auto-grouped folders using Android's app
  category (`ApplicationInfo.category`: Social, Entertainment (audio/video/image), Productivity,
  Maps & navigation, News, Games, Accessibility) + **"Recently added"** + **"Other"**; search field
  at top filtering all apps (reuses shared search). Category mapping table is the builder's call.

Gestures
- Swipe **down** from the middle of a page → search sheet (shared search, keyboard up).
- Swipe from the **top edge** → Android notifications/quick panel (system behaviour; nothing to do).
- Swipe left/right → pages / App Library.
- **Long-press an icon** → quick menu (Edit Home Screen, Remove app/bookmark, App info,
  Uninstall, Pause before opening) → "Edit Home Screen" or long-press-and-drag enters **jiggle mode**.
- **Jiggle mode:** icons wiggle; drag to move between cells and pages (drag to screen edge flips
  page), drop on icon → folder, "–" badge removes from home (app stays installed, goes to App
  Library), "+" adds widget, "Done" exits. Tap empty space exits.
- Double-tap empty space → lock (general setting, if enabled).
- Back: closes folder / search / App Library / jiggle mode; on home does nothing.

Behaviour
- **First iOS launch:** dock = Phone, Messages, browser (default browser), Camera (resolve defaults
  via intents; skip missing). Page 1 = user's Minimal favourites (in order), then all other
  visible apps alphabetically filling subsequent pages.
- **New installs:** appended to the last page (or App Library only, per setting) like iPhone.
- **Uninstalls:** removed from pages/dock/folders; empty pages collapse.
- iOS layout persists separately from Minimal (favourites etc. untouched).

## Data

- Existing prefs unchanged and owned by Minimal/General.
- New keys: `ui_style`; iOS layout stored as one JSON string (e.g. `ios_layout`) containing
  pages → items {type: app|folder|widget, appKey / folder{name, appKeys} / widgetId, cell x/y,
  span w/h} and `dock: [appKey]`; plus iOS settings keys. App keys use the existing
  `"pkg/cls#userSerial"` format.
- Backup/restore includes all keys (widget IDs excluded, as today: device-specific).

## Testing / acceptance

- Minimal regression pass on emulator + phone: every existing feature behaves as before
  (clock styles, favourites drag, corner buttons, A–Z wave, search, settings, back, widgets).
- Switch Minimal ↔ iOS repeatedly: no default-launcher reset, layouts preserved, no leaks.
- iOS: page swipe, dock, jiggle move across pages, folder create/rename/dissolve, widget add/remove,
  App Library grouping + search, swipe-down search, badges, hidden apps respected, new/removed apps.
- Battery: no new background work; memory stays modest with a few pages of icons.

## Calls made after review (designer's calls; user to confirm while reading)

1. **Settings / switching style from iOS mode:** jiggle mode shows a top bar with **"+" (widgets)**,
   **"Settings"** and **"Done"** (iOS's own edit bar has "+" and "Done"). Long-pressing empty space
   enters jiggle mode (as on iPhone). Searching "launcher settings" or "AumVerse" in search also
   offers a "Launcher settings" row. The UI style picker is at the top of Settings in both styles.
2. **Pinned shortcuts / bookmarks:** out of scope for v1 (not requested). Quick menu says "Remove from
   Home Screen", not "bookmark". Layout JSON keeps an extensible `type` field so a `shortcut` type can
   be added later without migration.
3. **Work-profile apps (incl. Samsung Secure Folder):** not auto-placed on pages; they appear in the
   App Library (own "Work" group) and in search, and can be dragged to a page from there. A paused
   profile's apps are skipped like uninstalled ones but keep their cells (restored when unpaused).
4. **Hidden apps:** a *filter*, not removal. The app keeps its cell / folder slot; hidden entries are
   skipped when drawing, packing and auto-dissolving folders; unhiding puts it back where it was.
5. **Widgets:** one shared `AppWidgetHost`. Separate ID lists per style (`widgets` for Minimal, widget
   items inside `ios_layout` for iOS); widgets of the inactive style stay bound and simply aren't shown.
   The host listens when the *active* style has any widget. Limits: Minimal 3 (unchanged), iOS 8.
   Restore strips widget items from `ios_layout` too (widget IDs are device-specific), and backup
   records which widget providers were used so the user can re-add them.
6. **Dock turned off:** dock apps stay saved in the layout and reappear when the dock is turned on;
   while off they're simply not shown (they remain reachable via App Library and search).

## Left to the builder

Class/file structure and names; paging/drag implementation details; icon masking; App Library
category mapping; animation timings; grid row count calculation; JSON schema details; how the
settings menu renders sections (still AlertDialog-based is fine); build order (refactor first,
then iOS in increments: pages+dock → jiggle → folders → App Library → widgets).
