# boxdeck TV

A native Android TV launcher with your own row of apps and a second view for coding agents. Home uses icons from the installed packages. The display feed contains counts, provider limits and light positions. The app never requests thread titles.

## Remote

| Button | What happens |
|---|---|
| Home from another app | Return to TV |
| Home while already here | Switch between TV and Agents |
| Left and Right | Move through the saved row. One step past the last app opens Agents. |
| OK | Open the selected app |
| Back in Agents | Return to the app row |
| Down | Choose an HDMI input |
| Up or hold OK | All apps, Inputs, Manage apps, TV settings, or switch views |
| Grid | All apps |
| Person | Agents |
| Media | VLC |
| Live TV | Tuner if available, otherwise Inputs |
| YouTube, Netflix and Prime | Launch the corresponding official app |

The dedicated shortcut buttons require the optional **boxdeck remote buttons** service in Android Accessibility. It filters seven keys from a matching keyboard. It never subscribes to accessibility events or reads window content. Other keys, including Settings, Source, Menu and volume, pass through. Missing apps fall back to the system key handler. Turn off the service in Accessibility to undo it. Check volume repeat on the target firmware before leaving it enabled.

Use **Manage apps** to edit the saved row, open the app store and configure alerts. The screensaver moves a dim clock and a read-only count over the same anatomical still. It keeps the existing component name.

## Build and update

Use Java 17, Android SDK Platform 34 and Build Tools 34.0.0. No Gradle project is required. Set `JAVA_HOME` and `ANDROID_HOME` if the build cannot locate them.

```sh
sh build.sh
adb -s "$TV" install -r out/boxdeck-tv.apk
```

Keep the signing key and the previous APK. Updates need the installed package’s signing certificate. The draft keeps the original version code for reversible sideloads. Restore a matching earlier build with `adb -s "$TV" install -r previous.apk`. Never uninstall the only available launcher. Check the Home role before and after an update.

For a first install only, review `install.sh`. It selects the launcher and screensaver and requests wireless debugging access. None of that is required to replace an existing APK. The script does not enable the remote service.

## Pair the display

The server must support paired display sessions and host the film set. Configure a dedicated HTTPS origin from a trusted Android shell. Supply the origin alone, without a trailing slash, URL path, query string, credentials or tokens.

```sh
adb -s "$TV" shell am broadcast -n dev.wicolian.boxdecktv/.Configure --es origin https://display.example.com
```

Open Agents and approve its short code on the owner’s device. The TV uses `/tv/start` and `/tv/poll` and saves only a display-scoped cookie for that exact origin. Changing the origin clears the pairing. Pass `none` as the origin to disconnect. Revoke the display on the server to invalidate its cookie.

The client uses `/tv/state` for counts, anonymized places and provider limits. It ignores unplaced lights and mismatched film versions. A missing network or film leaves a local still and the launcher controls available. No server login is required for local TV apps.

## Film sets

Serve a schema 1 manifest at `/tv/film.json` and four silent H.264 clips under `/tv/film/{version}/`, named `home.mp4`, `in.mp4`, `agents.mp4` and `back.mp4`. They share a 1920 × 1080 frame, 60 fps, matching codec headers and a keyframe at the start of each part. Flights last 114 frames. The native decoder keeps one surface and one rendering clock across all four parts. Idle downloads go to a private staging directory. The client validates length, SHA-256, format, timing and coordinate bounds before switching generations. A failed transfer leaves the working set in place.

## Permissions

| Permission or protected component | Purpose |
|---|---|
| Internet | Display pairing, state and video assets over HTTPS |
| Network state and Wi-Fi state | Network status in the app manager |
| Foreground service and special use | Existing watcher and optional count alerts |
| Write secure settings | Only when explicitly granted by the installer, restore wireless debugging. Revoke with `adb -s "$TV" shell pm revoke dev.wicolian.boxdecktv android.permission.WRITE_SECURE_SETTINGS`. |
| Request delete packages | Open the system uninstall prompt from the app manager |
| Configure receiver | Android requires the sender to hold DUMP. Other apps cannot set a server through a Home intent. |
| Remote buttons service | Only Android can bind it, using BIND_ACCESSIBILITY_SERVICE. |

The watcher retains its existing Tailscale reconnect request when a configured server cannot be reached.

## Credits

The app editor and input handling derive from [Ansub/tv-detox](https://github.com/Ansub/tv-detox). The source is MIT licensed. See [LICENSE](LICENSE). [CleanYourTV](https://github.com/Gathin23/cleanyourtv) documents the vendor key-routing issue. The filter here uses the key code and device name because several dedicated buttons share one scan code.

The Home and Agents stills adapt [Brain for Blender by Anderson M. Winkler](https://brainder.org/brain-for-blender/). The surfaces were joined, smoothed, simplified and rendered with custom lighting. These two images retain [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). See [credits](assets/brain-CREDITS.txt) and the [licence](assets/brain-LICENSE.txt). Geist, Inter and JetBrains Mono are distributed under the SIL Open Font License. Their notices are in [assets/fonts](assets/fonts).

## Private DNS

If the TV's DNS resolver cannot look up the display hostname, the protected configuration broadcast accepts an optional `--es address "$TAILNET_IPV4"`. Only an IPv4 address in the shared tailnet range is accepted. Normal DNS runs first on each new connection. Only a name lookup failure can select the saved address for that exact host. HTTPS uses the configured name for the URL, TLS and certificate verification. The app does not change device DNS, VPN settings or trusted certificates. Configure the origin again without the address to remove the fallback.

The build downloads OkHttp, Okio and Kotlin from Maven Central and checks the pinned SHA-256 digests in `http-deps.sh`. See [notices](assets/HTTP-NOTICES.txt) and the [Apache 2.0 licence](assets/Apache-2.0.txt).
