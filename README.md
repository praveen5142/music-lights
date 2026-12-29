# Music Lights

A tiny app for Android TV that makes your Tuya or Smart Life colour bulbs follow the music the TV plays.

It hears the TV's own sound, works out when the next beat is due, and flashes every light together on it. As in a club, the colour stays
for four bars, or until the song drops or breaks down. Talk does not start it, and between two songs the last colour stays. It puts every
light back as it was when the TV is switched off, a minute after it stops playing, or after three minutes of something that is not music. No cloud, no account of its own, no
phone or computer in between: once set up, the TV talks straight to the bulbs.

> **Flashing lights.** Every light flashes on every beat, up to three times a second. Do not use this where someone may have
> photosensitive epilepsy.

[![Six moments of one song: the whole wall is orange, cyan, red, blue, pink, then violet](docs/demo.jpg)](https://cdn.jsdelivr.net/gh/praveen5142/music-lights@main/docs/demo.mp4)

*A song on the TV, and the room's bulbs following it. Click for the video: 18 seconds, no sound, and it flashes.*

## What you need

- A TV or box with Android 10 or newer.
- Tuya colour bulbs on the same Wi-Fi, in the **Smart Life** or **Tuya Smart** app. If they are in a bulb maker's own app, move them
  to one of those two first.
- Bulbs that speak Tuya's local protocol 3.5. Older ones (3.1 to 3.4) are listed as "no answer" for now.

## Set it up

1. Get `music-lights.apk` from the [latest release](https://github.com/praveen5142/music-lights/releases/latest) and install it: from a USB
   stick, with a downloader app on the TV, or with `adb install -r music-lights.apk`. Android will say it does not know where the app is from.
2. Open **Music Lights** on the TV and type your **User Code**. It is in the phone app: Me, the gear at the top, Account and Security.
3. A QR code appears. In the same phone app tap +, then Scan, point it at the TV, and tap Confirm.
4. The TV lists the lights it found. Choose **Turn on**, and allow it to "record audio": that is how Android lets an app hear what
   the TV plays. It never opens a microphone and keeps no sound.

Play a song. The lights join after ten to fifteen seconds. After the TV wakes from standby, give it up to two minutes: TVs often end
every app on waking, and this one then starts itself again. Bought another bulb? Choose **Set up the lights again**.

## Good to know

- **Your phone may say "Home Assistant" when you scan.** The sign-in is the one Tuya made for Home Assistant, and this app uses its
  public client id, as other open projects do. This project is not connected to Home Assistant or Tuya, and Tuya could switch that
  id off. Lights that are already set up would carry on. If you have your bulbs' keys from elsewhere, adb can hand them over:
  `adb shell "am start-foreground-service -n home.musiclights/.Lights --es bulbs 'NAME ID ADDRESS KEY_IN_HEX;NAME ...'"`
- **What stays on the TV:** the lights' names, ids, addresses and keys, in the app's private storage, left out of backups. The login is
  ended as soon as they are read. Uninstalling removes everything.
- **Tested on one TV:** a Xiaomi with Android 10, through setup, standby and a restart. The rest is unknown, and three things are likely to differ:
  - Lights early or late: change `LEAD` in `Lights.java`. TVs differ in how long they hold sound back.
  - A TV that passes Dolby sound on untouched may give the app only silence.
  - Android 11 and newer limit what an app may hear after a restart. You may have to open the app once.
- **What does it hear now?** `adb shell dumpsys activity service home.musiclights/.Lights`

## Build and test

    ./build                       # -> music-lights.apk, signed with a key of your own that it makes the first time
    python3 -m venv .venv && .venv/bin/pip install -r test/requirements.txt
    .venv/bin/python -m unittest discover test

`build` needs Linux with curl, unzip, zip and, for the last 2 KB, 7z. It fetches its own tools, about 400 MB. It has been run on an ARM
computer; the x86 path is simpler but untried.

| File | What it does |
|---|---|
| `Screen.java` | the one screen: on, off, and the three steps of setting up |
| `Cloud.java`, `Qr.java` | Tuya's sign-in by QR code, used only then |
| `Lights.java` | the service: waits for sound, listens, starts and ends a show |
| `Beats.java` | is it music, and when is the next beat due? |
| `Show.java`, `Bulb.java` | all lights together, and one light over its open connection |

Where the parts come from, and what was tried: [prior-art.md](prior-art.md). Licence: [MIT](LICENSE); whose work it builds on: [NOTICE](NOTICE).
