# Calm Launcher

Personal Android home screen for the S25 Ultra: Niagara-style favourites on a Minimalist-style
black, text-only screen. No dependencies, no background work, no network.

- Swipe up: app list (A–Z fast scroll, search box at the bottom; keyboard "Go" opens the top result)
- Swipe down on home: notification shade
- Tap the clock: alarms
- Long-press an app: add to home, hide, pause-before-opening, app info, uninstall
- Long-press a home favourite: reorder, remove
- Long-press empty home: hidden apps, keyboard toggle, change default home app

Build + install (phone connected over USB or Wi-Fi ADB):

    ./gradlew installRelease

Then Settings → Apps → Choose default apps → Home app → Calm.
To go back, pick One UI Home in the same place.
