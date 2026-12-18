# Clean home: a quieter home screen for Philips Android TVs

A fork of [CleanYourTV](https://github.com/Gathin23/cleanyourtv)'s launcher with its own home screen, built for
Philips Android TVs with Ambilight. The rest of CleanYourTV (debloat lists, tools, the launcher's app grid, dock
order, reordering, Home key handling) is untouched, so its README and `PROMPT.md` still apply.

It is a fork and not a pull request because it does what upstream deliberately does not: it adds network access
(weather, the TV's own JointSpace API), `READ_TV_LISTINGS`, a QR code library and a bundled font, and the APK
is about 1.8 MB, well over upstream's 576 KB gate. See upstream's `AGENTS.md`, "Where a change goes".

Tested on one set only: a Philips 50PUS8546 (2021, TP Vision PH1M platform, Android TV 11, firmware
`RTT2.211108.001`). Other 2021–2022 Philips sets on the same platform (8506, 8507, 8517 and similar) are likely
to work. On any other Android TV the home screen still works, but the Ambilight and picture controls fall back
to "not available".

![Clean home on the Philips 50PUS8546, in Russian. The dock's apps and the Continue row are blurred: they are the owner's.](docs/home-philips.jpg)

A prototype of the same screen, in English, runs in the browser: [svorobovich.com/ui/tv-home](https://svorobovich.com/ui/tv-home/).

## What it adds

- **A calm home screen.** Clock, date and outdoor weather on one line, a dock of five apps on the wallpaper,
  the other apps below. Inter, a 4 px grid, concentric corners, one easing curve. The design came from an
  HTML prototype first (`prototype/`), and the Android screen copies its numbers.
- **A control panel** behind the pill in the top right: source (HDMI ports by their CEC device name, then
  the antenna), motion smoothing, Ambilight (on/off, style, brightness, saturation), sleep timer, sound only
  (screen off, audio keeps playing), guest Wi-Fi with a QR code, TV settings.
- **PS5 as the first dock tile** when a PlayStation is found on HDMI-CEC. OK wakes it from standby and
  switches to its input (see `docs/philips-android-tv.md`, "Waking a CEC device"). When it turns on by
  itself, a card offers to switch to it.
- **Now playing**: a second pill with the track from the active media session; OK pauses.
- **Continue row**: what was started on this TV, from `TvContract` Watch Next, plus what the launcher noted
  itself from media sessions for apps that do not write Watch Next. Nothing older than 30 days, no watchlist.
- **A row of new releases** from the preview channel of one installed app.

The clean screen draws over the stock CleanYourTV screen, which keeps running underneath for tile order,
dock and reloads. Launcher settings has a "Home screen: clean / classic" switch to turn it off.

## Build and install

Same as upstream (JDK 17, Android SDK 34):

```bash
export TV_HOST=192.168.1.50   # your TV
launcher/build-and-install.sh
```

Then, once, over adb (each is optional; without it that part of the screen stays empty or falls back):

```bash
# Continue and new-release rows read other apps' TV listings
adb shell pm grant com.gathin.tvhome android.permission.READ_TV_LISTINGS
# Now playing and the launcher's own Continue entries read media sessions
adb shell cmd notification allow_listener com.gathin.tvhome/.CleanNowPlaying
# Guest Wi-Fi page and QR code
adb shell am broadcast -n com.gathin.tvhome/.CleanSecrets --es guest_ssid 'Guest' --es guest_pass 'password'
```

### Settings in `config.xml`

`launcher/app/src/main/res/values/clean.xml`:

| Key | What it does |
|---|---|
| `clean_home` | `true`: the clean screen is on by default. `false`: the stock CleanYourTV screen. |
| `clean_weather_lat`, `clean_weather_lon` | Coordinates for [Open-Meteo](https://open-meteo.com/). Empty (the default): no weather and no network request. |

Everything else (dock apps, hidden apps, Live TV package, power-on behaviour) is upstream's `config.xml`.
On Philips, upstream's `power_on_home` set to `true` with `HOME_KEY_SERVICE=1` brings Home back after
power-on, as the firmware otherwise returns to the last source.

### Ambilight and picture controls (JointSpace)

The panel talks to the TV's own JointSpace API on `https://127.0.0.1:1926`. It needs a pairing key, which
is made once from a computer and handed to the launcher over adb, so it is never in the source or the APK:

```bash
export TV_IP=192.168.1.50
clean-home/tools/jointspace.py pair          # the TV shows a PIN
clean-home/tools/jointspace.py grant 1234    # the PIN; saves the key in ~/.config/clean-home/
clean-home/tools/jointspace.py adb           # prints the adb broadcast that hands the key to the launcher
```

`CleanSecrets` only accepts broadcasts from the adb shell (it is guarded by the `DUMP` permission).

Menu item numbers differ between firmware versions, so the launcher does not hard-code them. On first use it
reads `menuitems/settings/structure` and finds each item by its stable name (`motion_style`, `sleeptimer`,
`ambilight_follow_video`, `ambilight_follow_audio`, `ambilight_lounge_light`, `ambilight_brightness`,
`ambilight_saturation`). It writes only to items it found, and only values that item lists. The result is
cached until the firmware fingerprint changes. Without a key, or without a reply, the Ambilight module opens
the TV's own Ambilight menu instead.

The style names in the panel (for example the three audio styles) are the 50PUS8546's. Another firmware may
offer other styles; ones it does not list are not sent.

## Prototype

`prototype/index.html` is the design, 1920×1080, driven by the keyboard: arrows, Enter, Esc; T theme,
W wallpaper, M music playing, P "PS5 turned on", G grid, R geometry check, L English / Russian (remembered).
Serve the folder over HTTP to open it (for example `python3 -m http.server -d clean-home/prototype`).
Its apps, weather and card states are made up.

The Continue and New releases cards show made-up titles on gradients until you fetch real artwork from
[TMDB](https://www.themoviedb.org/) with your own key:

```bash
security add-generic-password -a "$USER" -s tmdb-token -w   # macOS: asks for the key, not echoed
python3 -I clean-home/prototype/tools/fetch_posters.py      # or TMDB_TOKEN=… in the environment
```

The script writes `prototype/posters/` (images and `posters.js` with titles in English and Russian), which
the page loads if it is there. The key is only sent to TMDB: it is not written into the folder (the script
refuses to write if it finds it in the output), the page or the preview APK. `posters/` is in `.gitignore`,
as the artwork belongs to its owners.

This product uses the TMDB API but is not endorsed or certified by TMDB.

`prototype/audit.js` checks the geometry of what is actually drawn: concentric corners (outer radius =
inner radius + padding, equal padding on both axes), gaps no larger than padding, a 4 px step, one left
edge per panel page. Run `await auditAll()` in the page's console: it walks every screen in both themes,
then plants known mistakes and checks that it catches them. Expect `issues: {}` and
`selfCheck: "all planted mistakes caught"`.

`prototype/tools/make_wallpapers.py` draws the two wallpapers (soft light on near-black, grain against
banding, the top and bottom already darkened). `preview-app/` wraps the prototype in a full-screen WebView
app to look at it on the TV itself (`preview-app/build.sh`, no Gradle).

## Notes on Philips Android TVs

[`docs/philips-android-tv.md`](docs/philips-android-tv.md): what a launcher can reach on these sets:
Philips' own menus by intent, JointSpace from the TV itself, waking a CEC device from standby, motion
styles, and what a Philips set gives and does not give to Watch Next.

## Known gaps

- Tested on one TV, and not every part on it: sound only, guest Wi-Fi and moving tiles are built but were
  not yet tried on the set.
- Comments in the `Clean*` sources are in Russian. Interface text is in English and Russian
  (`res/values*/clean_strings.xml`); other languages fall back to English.
- The JointSpace certificate is self-signed, so the launcher accepts any certificate for its requests to
  the TV's own addresses (127.0.0.1 and the TV's LAN address). It never sends the key elsewhere.
- `Clean*` code has few tests: `CleanJointMenuTest` covers the menu lookup. The upstream suite still passes
  (`./gradlew testReleaseUnitTest lintRelease assembleRelease`).

## Licence

MIT, as upstream (`../LICENSE`). Inter: SIL Open Font License (`launcher/FONT-LICENSE-OFL.txt`). Brand logos
in the prototype: [Simple Icons](https://simpleicons.org/), CC0; the marks themselves belong to their owners.
Philips, Ambilight and JointSpace are trademarks of their owners; this project is not affiliated with them.
