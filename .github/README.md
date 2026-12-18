# Clean home

A quieter home screen for Philips Android TVs, with the TV's own controls a click away: picture source,
motion smoothing, Ambilight and the sleep timer, through the TV's JointSpace API. A fork of
[CleanYourTV](https://github.com/Gathin23/cleanyourtv)'s launcher.

**[Try the prototype in your browser →](https://svorobovich.com/ui/tv-home/)** Arrow keys, Enter and Esc;
the page lights up round the screen as the TV's Ambilight would.

![Clean home's prototype on a Philips TV: a large clock with the date and weather, Now playing and the PS5 and Ambilight pills at the top right, the PS5 tile focused in a dock of five apps, and a Continue row of TV series below](../clean-home/docs/prototype-on-tv.jpg)

<sub>The prototype as it runs on the TV, in English. Posters from TMDB; this product uses the TMDB API but is
not endorsed or certified by TMDB.</sub>

## On the TV

![Clean home on a Philips 50PUS8546, in Russian: the clock, weather, the PS5 and Ambilight pill, and the dock below; the dock's apps and the Continue row are blurred](../clean-home/docs/home-philips.jpg)

<sub>The launcher itself on a Philips 50PUS8546, in Russian. The dock's apps and the Continue row are
blurred: they are the owner's.</sub>

## What it adds

- **A calm home screen.** Clock, date and outdoor weather on one line, a dock of five apps over the
  wallpaper, the other apps below.
- **A control panel** behind the pill in the top right: source (HDMI ports by their CEC names), motion
  smoothing, Ambilight (on/off, style, brightness, saturation), sleep timer, sound only, guest Wi-Fi with
  a QR code.
- **PS5 as the first dock tile.** OK wakes the console over HDMI-CEC and switches to its input.
- **Now playing**, from the active media session; OK pauses.
- **Continue** and **New releases** rows, from Android's TV provider. Nothing leaves the TV.
- **JointSpace by name.** Menu items are looked up by name and only values the firmware offers are
  written, so another model's item numbers are never written blindly.
- English and Russian.

Tested on a Philips 50PUS8546 (Android TV 11, `RTT2.211108.001`). On other Android TVs the home screen
works and the Philips controls say "not available".

## Build, install, set up

[clean-home/README.md](../clean-home/README.md): building, the ADB grants, pairing with JointSpace, the
settings. Notes on what a launcher can reach on Philips Android TVs:
[clean-home/docs/philips-android-tv.md](../clean-home/docs/philips-android-tv.md). The HTML prototype and
its geometry audit: [clean-home/prototype](../clean-home/prototype).

Everything else is CleanYourTV's, unchanged: debloat lists, tools and the base launcher. Its README is
[README.md](../README.md).

MIT, as upstream.
