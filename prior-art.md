# Where the parts come from

| Part | Source | Used | Skipped, and why |
|---|---|---|---|
| Hearing the TV | [Visualizer](https://developer.android.com/reference/android/media/audiofx/Visualizer) on session 0; [ProjectM-Android](https://github.com/johnneerdael/ProjectM-Android) | 1024 samples every 20 ms, "as played" | AudioPlaybackCapture: asks each time, and apps can refuse |
| The beat | [BTrack](https://github.com/adamstark/BTrack)'s published method (Stark, Davies, Plumbley, DAFx 2009); written from the description, not from its GPL code | running score, predicted next beat | its tempo states |
| Bulbs | [tinytuya](https://github.com/jasonacox/tinytuya): XenonDevice.py, message_helper.py, examples/bulb-music.py | protocol 3.5; mode `music`, a colour per DP 28 write, 100 ms apart | 3.1 to 3.4: no such bulb here to try |
| Sign-in | Tuya's [tuya-device-sharing-sdk](https://github.com/tuya/tuya-device-sharing-sdk); [Home Assistant](https://www.home-assistant.io/integrations/tuya/) and [tuya-local](https://github.com/make-all/tuya-local) as working examples | User Code, QR, list of devices with their keys, sign out | everything the SDK does through the cloud afterwards |
| QR code | [Project Nayuki](https://www.nayuki.io/page/qr-code-generator-library) | bytes, error correction M, versions 1 to 6 | choosing between masks: every reader takes any |
| Build | aapt2, R8 and apksig straight from Google's Maven | - | Gradle and Kotlin: hundreds of MB more for a 28 KB app |

Measured, so nobody has to try again (one TV, seven bulbs, December 2026):

- An unscanned QR lasts five minutes; then Tuya answers `E0020002`. Before that, `E0020003`.
- The addresses in Tuya's list are the home's public one, so the app looks for each light by its key. A bulb refuses a wrong key in 0.25 s;
  seven lights were found on a home network in 13 s.
- The app hears a beat 165 ms before a microphone beside the TV does. Hence `LEAD`.
- The TV's power button only suspends it. On waking it ended nearly every app to get memory, and Android stopped this one's restart ("due to
  app idle"); no boot message comes, because it is no boot. Hence the alarm in `Lights.java`. With its service stopped and its process killed
  by hand, the app was back after 39 s.
- For 5 to 7 s after connecting, or after a pause of 10 s, bulbs answer 200 to 900 ms late; then in about 30 ms. Hence the fade-in, and no pauses.
- Two Visualizers on session 0 share one ear: when one is released, the other hears silence. The app then opens its own again.
- Speech passes for a steady beat now and then, but does not keep its tempo. Asking for both: two short false starts in 18 minutes of three
  audiobooks, and ten songs of ten found.
- A song that changes tempo, or a tempo found anew, looks unsteady for 4 s. Losing trust in 2 s then froze the lights in mid-song; losing it in
  8 s did not, in 14 songs, and two audiobooks still started nothing. The price: up to 13 s of lights when talk follows a song, before about 7.
- Hues as a camera saw them on a white wall by day: 200, 235 and 280 all blue to violet, 45 and 150 nearly colourless; 0, 30, 60, 130, 180, 240 and
  315 can be told apart.
- The app is signed in steps of 4 KB: 28 KB means everything in it packs to less than 24,576 bytes.
