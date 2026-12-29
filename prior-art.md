# Where the parts come from

| Part | Source | Used | Skipped, and why |
|---|---|---|---|
| Hearing the TV | [Visualizer](https://developer.android.com/reference/android/media/audiofx/Visualizer) on session 0; [ProjectM-Android](https://github.com/johnneerdael/ProjectM-Android) | 1024 samples every 20 ms, "as played" | AudioPlaybackCapture: asks each time, and apps can refuse |
| The beat | [BTrack](https://github.com/adamstark/BTrack)'s published method (Stark, Davies, Plumbley, DAFx 2009); written from the description, not from its GPL code | running score, predicted next beat | its tempo states |
| When the colour changes | How lighting people do it: [SHEHDS](https://shehds.com/blogs/news/how-to-sync-stage-lights-with-music-a-complete-guide), [Ticket Fairy](https://www.ticketfairy.com/blog/kinetic-festival-lighting-without-chaos-movement-cues-for-drops) | a look for a phrase of 4 to 8 bars, brightness on the beat, big moments for drops, calm in breakdowns | finding phrases ahead of time, as rekordbox does: a TV gives no file to study |
| Bulbs | [tinytuya](https://github.com/jasonacox/tinytuya): XenonDevice.py, message_helper.py, examples/bulb-music.py | protocol 3.5; mode `music`, a colour per DP 28 write, 100 ms apart | 3.1 to 3.4: no such bulb here to try |
| Sign-in | Tuya's [tuya-device-sharing-sdk](https://github.com/tuya/tuya-device-sharing-sdk); [Home Assistant](https://www.home-assistant.io/integrations/tuya/) and [tuya-local](https://github.com/make-all/tuya-local) as working examples | User Code, QR, list of devices with their keys, sign out | everything the SDK does through the cloud afterwards |
| QR code | [Project Nayuki](https://www.nayuki.io/page/qr-code-generator-library) | bytes, error correction M, versions 1 to 6 | choosing between masks: every reader takes any |
| Build | aapt2, R8 and apksig straight from Google's Maven | - | Gradle and Kotlin: hundreds of MB more for so small an app |

Measured, so nobody has to try again (one TV, seven bulbs, December 2026):

- An unscanned QR lasts five minutes; then Tuya answers `E0020002`. Before that, `E0020003`.
- The addresses in Tuya's list are the home's public one, so the app looks for each light by its key. A bulb refuses a wrong key in 0.25 s;
  seven lights were found on a home network in 13 s.
- The app hears a beat 165 ms before a microphone beside the TV does. Hence `LEAD`.
- The TV's power button only suspends it. On waking it ended nearly every app to get memory, and Android stopped this one's restart ("due to
  app idle"); no boot message comes, because it is no boot. Hence the alarm in `Lights.java`. With its service stopped and its process killed
  by hand, the app was back after 39 s.
- For 5 to 7 s after connecting, or after a pause of 10 s, bulbs answer 200 to 900 ms late; then in about 30 ms. Hence a steady colour
  first, and no pauses.
- Two Visualizers on session 0 share one ear: when one is released, the other hears silence. The app then opens its own again.
- Speech passes for a steady beat now and then, but does not keep its tempo. Asking for both: two short false starts in 18 minutes of three
  audiobooks, and ten songs of ten found.
- A song that changes tempo, or a tempo found anew, looks unsteady for 4 s, and so does talk over a song. With less weight on the voices'
  bands, a firmer hold on the tempo and 16 s to lose trust, talk as loud as the song, laid over 14 songs, froze the lights 1% of the time,
  before 14%. Two audiobooks still started nothing. The price: about 20 s of flashes when talk follows a song.
- All bulbs can lose the 2.4 GHz Wi-Fi in the same second, for 1 to 10 s, while the 5 GHz side and the router answer: also with this app
  switched off. Up to 60 colours a bulb then waited in line and played late, and the show ended itself, which put every light back to white.
  Hence `stuck()`, and a show that goes on without bulbs and keeps asking for them.
- Hues as a camera saw them on a white wall: 60 is white, 45 nearly; 200, 235 and 280 all blue to violet; 0 and 30 close, so not next to each
  other. 0, 130, 180, 240 and 315 can be told apart.
