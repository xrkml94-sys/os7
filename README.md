# OriginOS 7 Launcher

Open-source Android launcher with an OriginOS-inspired look (original code, not affiliated with or copied from vivo).

## Features
- Rounded (squircle) icons, uniform across all apps
- Multiple home pages with page dots; first page has clock + date
- Folders (long-press an app → Move to folder; tap folder to open; long-press to rename/dissolve)
- Home-screen widgets (long-press empty space → Add widget)
- Dock (up to 5 apps)
- App drawer: swipe up; live search; swipe down (at top) or Back to close
- Swipe down on home → notification shade (device permitting)
- Spring animations: press feedback, drawer, app open/close
- Themes: System / Light / Dark + accent colours (long-press empty space → Settings)

## Download
Releases → `OriginOS-7.apk` → allow "Install unknown apps" → press Home → choose OriginOS 7.

## Build
Push to `main` → GitHub Actions builds the APK (Artifacts).
Tag `v7.1.0` → APK is attached to a Release:

    git tag v7.1.0 && git push origin v7.1.0
