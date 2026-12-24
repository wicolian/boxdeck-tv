#!/bin/sh
# Installs boxdeck-tv on an Android TV / Google TV over adb and makes it the home screen.
#
#   sh install.sh <TV_IP[:PORT]>
#   BOXDECK_URL=https://display.example.com sh install.sh <TV_IP>
#
# It does not turn off your TV's own home screen. On many TVs that home screen still wins the Home
# button; turning it off is a separate, riskier step (see README). Uses out/boxdeck-tv.apk: build
# it first with sh build.sh.
set -e
cd "$(dirname "$0")"
TARGET="$1"
[ -n "$TARGET" ] || { echo "Usage: sh install.sh <TV_IP[:PORT]>" >&2; exit 1; }
case "$TARGET" in *:*) TV=$TARGET ;; *) TV=$TARGET:5555 ;; esac
adb connect "$TV" >/dev/null 2>&1 || true
[ "$(adb -s "$TV" get-state 2>/dev/null)" = device ] || { echo "Can't reach $TV over adb." >&2; exit 1; }
APK=out/boxdeck-tv.apk
[ -f "$APK" ] || { echo "No $APK. Run: sh build.sh" >&2; exit 1; }
PKG=dev.wicolian.boxdecktv

adb -s "$TV" install -r "$APK"
# Lets the watcher turn wireless debugging back on after a restart. Revoke with pm revoke.
adb -s "$TV" shell pm grant $PKG android.permission.WRITE_SECURE_SETTINGS || true
adb -s "$TV" shell cmd role add-role-holder --user 0 android.app.role.HOME $PKG >/dev/null 2>&1 || true
adb -s "$TV" shell cmd package set-home-activity $PKG/.MainActivity >/dev/null 2>&1 || true
adb -s "$TV" shell settings put secure screensaver_components $PKG/.MatrixDream

if [ -n "$BOXDECK_URL" ]; then
  case "$BOXDECK_URL" in
    none) ;;
    https://*) case "${BOXDECK_URL#https://}" in *[!a-zA-Z0-9.:-]*) echo "Use an HTTPS origin without a path" >&2; exit 1;; esac ;;
    *) echo "Use an HTTPS origin without a path" >&2; exit 1;;
  esac
  adb -s "$TV" shell am broadcast -n "$PKG/.Configure" --es origin "$BOXDECK_URL"
fi
adb -s "$TV" shell am start -n "$PKG/.MainActivity" >/dev/null
echo "Home now opens: $(adb -s "$TV" shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)"
