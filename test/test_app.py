"""The app's own Java code on this computer: the QR code, the sign-in, finding the lights, the show and the beats.
Run: python3 -m venv .venv && .venv/bin/pip install -r test/requirements.txt && .venv/bin/python -m unittest discover test"""
import hashlib, os, re, subprocess, tempfile, time, unittest, urllib.request
from pathlib import Path
import numpy as np
import qrcode
import zxingcpp
from fakes import Bulb, Tuya

HERE, TOOLS = Path(__file__).resolve().parent, Path(os.environ.get("ANDROID_BUILD") or Path.home() / ".local/share/android-build")
JSON = "json-20240303.jar", "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"      # Android has it built in
RATE, HOP, SLICE = 48000, 960, 1024
NET = "127.0.77."


def setUpModule():
    global OUT
    if not (TOOLS / "jdk/bin/javac").exists():
        raise unittest.SkipTest("run ./build first: it fetches the Java compiler")
    jar = TOOLS / JSON[0]
    if not jar.exists():
        got = urllib.request.urlopen(f"https://repo1.maven.org/maven2/org/json/json/20240303/{JSON[0]}", timeout=30).read()
        assert hashlib.sha256(got).hexdigest() == JSON[1]
        jar.write_bytes(got)
    OUT = tempfile.TemporaryDirectory()
    code = [HERE.parent / "app/src/home/musiclights" / f"{c}.java" for c in ("Beats", "Bulb", "Show", "Qr", "Cloud")]
    subprocess.run([TOOLS / "jdk/bin/javac", "-nowarn", "-encoding", "UTF-8", "-cp", jar, "-d", OUT.name, *code, HERE / "Try.java"], check=True)


def tearDownModule():
    if "OUT" in globals():
        OUT.cleanup()


def java(*args, **kw):
    got = subprocess.run([TOOLS / "jdk/bin/java", "-Dfile.encoding=UTF-8", "-cp", f"{OUT.name}:{TOOLS / JSON[0]}", "home.musiclights.Try", *map(str, args)],
                         capture_output=True, text=True, timeout=120, **kw)
    assert got.returncode == 0, got.stderr
    return got.stdout


class TestQr(unittest.TestCase):
    def test_same_as_another_writer_and_a_reader_gets_the_text_back(self):
        rng = np.random.default_rng(0)
        letters = list("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
        texts = ["tuyaSmart--qrLogin?token=" + "".join(rng.choice(letters, 56)) for _ in range(300)] + ["".join(rng.choice(letters, n)) for n in range(1, 107)]
        for text, bits in zip(texts, java("qr", input="\n".join(texts)).split()):
            n = int(len(bits) ** .5)
            q = np.array([int(b) for b in bits], np.uint8).reshape(n, n)
            other = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M, border=0, mask_pattern=0)
            other.add_data(text, optimize=0)
            other.make(fit=True)
            np.testing.assert_array_equal(q, np.array(other.get_matrix(), np.uint8))
            picture = np.kron(255 * (1 - np.pad(q, 4)), np.ones((4, 4), np.uint8)).astype(np.uint8)
            self.assertEqual([x.text for x in zxingcpp.read_barcodes(picture)], [text])


class TestSetup(unittest.TestCase):
    def test_from_user_code_to_a_show_and_back(self):
        light = lambda n, name, key, **more: {"id": f"id{n:020}", "name": name, "local_key": key, "sub": False, "category": "dj",
                                              "status": [{"code": "switch_led", "value": True}, {"code": "colour_data_v2", "value": "{}"}], **more}
        keys = ["0123456789abcde%c" % c for c in "12345678"]
        keys[1] = "k&=\"\\ ;'<>$|~é#1"                                      # a key may hold anything
        bulbs = [Bulb(NET + "11", keys[0]), Bulb(NET + "12", keys[1], **{"21": "colour", "24": "00f003e80320"}), Bulb(NET + "13", keys[2], **{"20": False}), Bulb(NET + "14", "somebody elses 1")]
        cloud = Tuya({"101": [light(1, "Kitchen Light", keys[0]), light(2, " Lamp;  left ", keys[1]), light(4, "Balcony", keys[3]),
                              light(5, "Plug", keys[4], status=[{"code": "switch_1", "value": True}]), light(6, "Remote", keys[5], sub=True), light(7, "No key", "")],
                      "102": [], "103": [light(3, "Kitchen Light", keys[2]), light(1, "Kitchen Light", keys[0])]})
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(java("setup", d, cloud.url, "wrong", NET), "refused USERCODE_INCORRECT\n")
            said = [l for l in java("setup", d, cloud.url, cloud.USER, NET).splitlines() if not l.startswith("MusicLights: ")]
            self.assertEqual(said[:2], ["qr tuyaSmart--qrLogin?token=" + c for c in cloud.codes])        # the first one ran out
            self.assertEqual(said[2:], ["here Kitchen Light,Kitchen Light 2,Lamp left", "lost Balcony"])
            self.assertEqual((cloud.wrong, cloud.ended), ([], True))
            kept = Path(d, "bulbs").read_text().splitlines()
            self.assertIn(f"Lamp left id{2:020} {NET}12 {keys[1].encode('latin1').hex()}", kept)
            self.assertEqual(len(kept), 4)

            t0 = time.time()
            said = java("show", d, 5, NET)
            self.assertIn("joined 3", said)
            self.assertIn("restored true", said)
            self.assertFalse(Path(d, "saved").exists())
            start = int(re.search(r"beats from (\d+)", said)[1]) / 1000
            seen = [[(t, c) for t, c in b.colours if t > start + .1] for b in bulbs[:3]]
            for b, s in zip(bulbs, seen):
                self.assertEqual(b.dps, b.first)                             # back as it was
                hues = [c[1:5] for _, c in s]
                self.assertEqual(sum(a != b for a, b in zip(hues, hues[1:])), 9, hues)       # 5 s at two a second
                self.assertGreater(len(s), 40)
            self.assertEqual([c for _, c in seen[0]], [c for _, c in seen[1]])
            self.assertLess(max(abs(a[0] - b[0]) for a, b in zip(seen[0], seen[2])), .05)       # together
            self.assertEqual(bulbs[3].colours, [])                           # not ours: left alone
            self.assertLess(time.time() - t0, 60)


def track(bpm, seconds=30):
    """A kick on every beat, a hat between them, two held notes and some noise. -> sound, beat times"""
    rng, n = np.random.default_rng(0), int(seconds * RATE)
    t, per = np.arange(n) / RATE, 60 / bpm
    y = .02 * rng.standard_normal(n) + .08 * np.sin(2 * np.pi * 220 * t) + .06 * np.sin(2 * np.pi * 277 * t)
    beats = np.arange(.5, seconds - .3, per)
    kick, hat = np.arange(int(.18 * RATE)) / RATE, np.arange(int(.04 * RATE))
    for b in beats:
        i, j = int(b * RATE), int((b + per / 2) * RATE)
        y[i:i + len(kick)] += .7 * np.sin(2 * np.pi * (50 + 90 * np.exp(-kick * 40)) * kick) * np.exp(-kick * 18)
        if j + len(hat) < n:
            y[j:j + len(hat)] += .12 * rng.standard_normal(len(hat)) * np.exp(-hat / 200)
    return y, beats


class TestBeats(unittest.TestCase):
    def lights(self, y, volume=1.0):
        """y as Android's Visualizer gives it: 8 bits, 1024 samples, one slice every 20 ms. -> when the lights change"""
        y = np.clip(np.round(y * volume * 128), -128, 127) / 128
        w = np.stack([y[i - SLICE:i] for i in range(2 * HOP, len(y), HOP)])
        f = Path(OUT.name) / "sound"
        f.write_bytes(w.astype(">f4").tobytes())
        return np.array([float(x) for x in java("beats", f, -.085).split()])

    def test_the_lights_follow_85_ms_behind(self):
        for bpm, volume in (80, 1), (100, .3), (120, .1), (140, 1):
            y, beats = track(bpm)
            lights, beats = self.lights(y, volume), beats[beats > 8]
            late = np.array([(lights - b)[np.abs(lights - b).argmin()] for b in beats])
            self.assertLess(abs(np.median(late) - .13), .041, bpm)           # 85 ms, and about 45 to notice it; it hears in steps of 20
            self.assertGreater(np.mean(np.abs(late - np.median(late)) < .05), .9, bpm)
            self.assertGreater(np.diff(lights).min(), .33, bpm)              # never more than three flashes a second

    def test_a_change_of_tempo_does_not_stop_the_lights(self):
        lights = self.lights(np.concatenate([track(bpm, 20)[0] for bpm in (120, 95, 130)]))
        self.assertLess(lights[0], 10)
        self.assertGreater(lights[-1], 58)
        self.assertLess(np.diff(lights).max(), 1.5)

    def test_silence_noise_and_talk_are_not_music(self):
        rng = np.random.default_rng(2)
        talk = .2 * rng.standard_normal(60 * RATE)                            # bursts and pauses of uneven length, like talk
        for at in np.cumsum(rng.uniform(.15, .8, 300)):
            talk[int(at * RATE):int((at + rng.uniform(.05, .3)) * RATE)] *= .03
        for name, y in ("silence", np.zeros(10 * RATE)), ("noise", .08 * rng.standard_normal(60 * RATE)), ("talk", talk):
            self.assertEqual(len(self.lights(y)), 0, name)


if __name__ == "__main__":
    unittest.main()
