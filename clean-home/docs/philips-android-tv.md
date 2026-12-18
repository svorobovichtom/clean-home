# What a launcher can reach on a Philips Android TV

Notes from one set: Philips 50PUS8546 (2021, TP Vision PH1M, MediaTek, Android TV 11, firmware
`RTT2.211108.001`, platform `PH1M_EA_9970A`). Everything here was read with adb (`dumpsys`, `pm`, the socket
table) or tried from the launcher on that set. Other PH1M sets (8506, 8507, 8517…) are likely the same;
newer Philips Google TV sets are a different platform, so check there before relying on any of it.

## Philips' own menus open from any app

These activities have intent filters and need no permission, so a launcher can open them with a plain
`startActivity(new Intent(action))`:

| Action | Opens |
|---|---|
| `org.droidtv.action.AMBILIGHT_OSD` | The Ambilight key's menu |
| `org.droidtv.action.AMBILIGHT_SLEEP` | Ambisleep |
| `org.droidtv.action.EXPERIENCE_MENU` | Quick settings |
| `org.droidtv.action.PICTURE_FORMAT` | Picture format |
| `org.droidtv.action.QUICKSETTINGSPEAKER` | Speaker choice |
| `org.droidtv.action.CHANGE_SCREEN_OFF_ON` | Screen off, sound on. Found on the set; the clean screen's "Sound only" tries it first, but it was not yet confirmed on screen |
| `android.settings.SETTINGS` | All settings |

`org.droidtv.ambilight.*` actions quoted in older guides do not exist on this firmware.

## JointSpace from the TV itself

JointSpace API 6.1 (served by `org.droidtv.xtv`) answers on `https://<tv>:1926/6/` with digest auth after
pairing by PIN (the protocol is the one in [pylips](https://github.com/eslavnov/pylips) and Home Assistant's
`philips_js`; `tools/jointspace.py` here does it without third-party packages). Its features on this set:
LoungeLight, Hue, Ambilight, HueStreaming.

Ports 1925/1926 listen on every address, so an app on the TV reaches it on `127.0.0.1`. The clean screen's
control panel does exactly that.

Through it:

- Ambilight on and off: `ambilight/power`.
- Ambilight style: `ambilight/currentconfiguration`, for example
  `{"styleName":"FOLLOW_VIDEO","isExpert":false,"menuSetting":"VIVID"}`.
- Almost any TV menu item: `menuitems/settings/structure` lists the tree, `menuitems/settings/current`
  reads, `menuitems/settings/update` writes.

**Menu item numbers (`node_id`) differ per firmware.** Find items by their `context` instead, which is
stable. On this set:

| `context` | Item | Values |
|---|---|---|
| `motion_style` | Picture → Advanced → Motion → Motion styles | 0 Off, 1 Pure Cinema, 2 Movie, 3 Standard, 4 Smooth, 5 Personal |
| `sleeptimer` | Sleep timer | slider 0–180, step 5 (minutes) |
| `ambilight_follow_video` | Ambilight, follow video | 1 Standard, 2 Natural, 3 Sports, 4 Vivid, 5 Game |
| `ambilight_follow_audio` | Ambilight, follow audio | 101, 103, 107 |
| `ambilight_lounge_light` | Ambilight, follow colour | 201, 202, 203, 207 warm white, 208 custom |
| `ambilight_brightness` | Ambilight brightness | slider 0–10 |
| `ambilight_saturation` | Ambilight saturation | slider −2…2 |

The picture style item answers with an empty list, so the picture style cannot be changed this way.

### Motion smoothing for consoles

Philips' motion styles interpolate frames, so a 30 fps game looks closer to 60, at the cost of latency.
They are not available while the picture style is Game or Monitor, and HDMI Ultra HD set to "Optimal (auto
game)" switches to Game whenever a console asks for it. To use motion styles with a console, leave that
input on "Optimal" without auto game. Android cannot change motion styles itself (they live inside a
Philips system service); JointSpace can.

## Waking a CEC device from standby

A CEC device's TV input id ends in `HDMI` + its physical address (4 hex digits) + its device id (2 hex
digits): a PS5 on HDMI 1 is `…/HDMI100004`. Opening that input the usual way only switches the port, and a
sleeping console stays asleep. Passing the addresses as extras to the Philips TV player makes it send
`<Set Stream Path>`, which wakes the device:

```java
Intent view = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(inputId));
view.putExtra("PHYSICAL_ADDRESS", 0x1000);   // from the input id
view.putExtra("LOGICAL_ADDRESS", 4);
```

Other players ignore the extras. HDMI-CEC itself (`dumpsys hdmi_control` shows the devices) is not open
to ordinary apps. The MediaTek CEC input stays "connected" while the console sleeps, so the input state
alone does not tell whether it is on.

## Home screen rows

- Kinopoisk, Spotify, YouTube, Twitch and others publish preview channels and write Watch
  Next. Reading other apps' rows needs `READ_TV_LISTINGS`, a dangerous permission granted with `pm grant`.
  Without `ACCESS_ALL_EPG_DATA` only rows the app marked `searchable` are visible.
- Query with an explicit column list: on this firmware a `null` projection on the TV provider can fail on
  a `split_id` column.
- Some apps never write Watch Next. A launcher can keep its own list from media sessions
  (`MediaSessionManager.getActiveSessions`, which needs an enabled notification listener).

## Power-on

The firmware comes back to the last source (or Live TV) after power-on, not to Home. CleanYourTV's
`power_on_home` with `HOME_KEY_SERVICE=1` sends it back to Home.

## Baseline numbers on this set

| | Stock launcher | CleanYourTV + clean screen |
|---|---|---|
| Cold start | 607–666 ms | 650–700 ms |
| Back to Home | — | ~20 ms |
| Memory (PSS) | 140–170 MB | 127 MB |
| Janky frames while moving focus | — | 2.5 %, longest 48 ms |

The CPU is about 99 % idle at rest. A load average around 34 is 35 sleeping MediaTek driver threads, not load.
