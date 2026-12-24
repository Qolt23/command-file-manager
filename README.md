# Command File Manager

Colt's in-app file library: import, search, sort, folders, download, and a command bar — all stored locally in your browser. Single self-contained HTML file, no external calls.

Live: https://qolt23.github.io/command-file-manager/

## Android APK

Native shell in `app/` wraps the same single-file app (bundled in
assets, works offline) with a real file picker for Import and
Downloads-folder saving. Built by GitHub Actions
(`.github/workflows/build-apk.yml`); artifact contains only the
installable debug APK. The APK's library is separate from the web
version's library.
