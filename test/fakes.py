"""Stand-ins for Tuya's sign-in service and for bulbs. The checking is done by other people's code: Tuya's own SDK opens and signs
what the service gets, and tinytuya packs what the bulbs say."""
import hashlib, hmac, json, os, socket, struct, threading, time, uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse
from tinytuya.core import message_helper as mh
from tinytuya.core.crypto_helper import AESCipher
from tuya_sharing import customerapi as sdk

START, ANSWER, FINISH, STATUS, CONTROL, QUERY = 3, 4, 5, 8, 13, 16


class Tuya:
    """One account. The first QR expires unscanned; the second is scanned at the third time of asking."""
    USER, ACCESS, REFRESH, TERMINAL = "aB3dE5g", "access" + "1" * 26, "refresh" + "2" * 25, "terminal-7"

    def __init__(self, homes):
        self.homes, self.codes, self.asked, self.ended, self.wrong = homes, [], 0, False, []
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *a): pass

            def do_GET(self): self.answer("GET")

            def do_POST(self): self.answer("POST")

            def answer(self, method):
                u = urlparse(self.path)
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                out = json.dumps({"t": int(time.time() * 1000), "tid": "x", **fake.reply(method, u.path, {k: v[0] for k, v in parse_qs(u.query).items()}, self.headers, body)}).encode()
                self.send_response(200)
                self.send_header("Content-Length", str(len(out)))
                self.end_headers()
                self.wfile.write(out)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def reply(self, method, path, q, head, body):
        no = lambda code: {"success": False, "code": code, "msg": code}
        if "/qrcode/tokens" in path:
            if q.get("usercode") != self.USER or q.get("clientid") != "HA_3y9q4ak7g4ephrvke":
                return no("USERCODE_INCORRECT")
            if method == "POST":
                if q.get("schema") != "haauthorize":
                    return no("SCHEMA")
                self.codes.append(uuid.uuid4().hex + uuid.uuid4().hex[:24])
                return {"success": True, "result": {"qrcode": self.codes[-1]}}
            self.asked += 1
            if path.rsplit("/", 1)[1] == self.codes[0]:
                return no("E0020003" if self.asked < 3 else "E0020002")
            if self.asked < 6:
                return no("E0020003")
            return {"success": True, "result": {"access_token": self.ACCESS, "refresh_token": self.REFRESH, "terminal_id": self.TERMINAL,
                                                "expire_time": 7200, "uid": "u", "endpoint": self.url}}
        rid = head["X-requestId"]
        key = hashlib.md5((rid + self.REFRESH).encode()).hexdigest()
        secret = sdk._secret_generating(rid, "", key)
        query, sealed = q.get("encdata", ""), json.loads(body)["encdata"] if body else ""
        good = sdk._restful_sign(key, query, sealed, {k: head.get(k, "") for k in ("X-appKey", "X-requestId", "X-sid", "X-time", "X-token")})
        if head["X-sign"] != good or head["X-token"] != self.ACCESS or self.ended:
            self.wrong.append(path)
            return no("SIGN")
        said = json.loads(sdk._aex_gcm_decrypt(query or sealed, secret)) if query or sealed else {}
        if path == "/v1.0/m/token/terminal/expire":
            self.ended = said == {"accessToken": self.ACCESS, "terminalId": self.TERMINAL}
            return {"success": self.ended, "result": sdk._aes_gcm_encrypt("true", secret).decode()}
        if path == "/v1.0/m/life/users/homes":
            got = [{"ownerId": int(i), "name": "home " + i} for i in self.homes]
        else:
            got = self.homes[said["homeId"]]
            if not got:
                return {"success": True}
        return {"success": True, "result": sdk._aes_gcm_encrypt(json.dumps(got), secret).decode()}


class Bulb:
    """A protocol 3.5 bulb on its own loopback address."""

    def __init__(self, ip, key, **dps):
        self.ip, self.key, self.colours = ip, key.encode("latin1"), []
        self.dps = {"20": True, "21": "white", "22": 500, "23": 300, "24": "000003e803e8", "25": "scene=1;x", "26": 0, "34": False, **dps}
        self.first, self.modes, self.away = dict(self.dps), [], (0, 0)
        self.door = socket.create_server((ip, 6668))
        threading.Thread(target=self.serve, daemon=True).start()

    def serve(self):
        while True:
            c, _ = self.door.accept()
            threading.Thread(target=self.talk, args=(c,), daemon=True).start()

    def talk(self, c):
        f, key, seq = c.makefile("rb"), self.key, 0

        def say(cmd, payload, code=0):
            nonlocal seq
            seq += 1
            c.sendall(mh.pack_message(mh.TuyaMessage(seq, cmd, code, payload, 0, True, 0x6699, True), hmac_key=key))
        try:
            while head := f.read(18):
                while self.away[0] < time.time() < self.away[1]:             # the Wi-Fi holds it up; it all arrives afterwards
                    time.sleep(.02)
                m = mh.unpack_message(head + f.read(struct.unpack(">I", head[14:])[0] + 4), hmac_key=key, no_retcode=True)
                if not m.crc_good:
                    return
                if m.cmd == START:
                    mine, its = os.urandom(16), m.payload
                    say(ANSWER, mine + hmac.new(self.key, its, "sha256").digest())
                elif m.cmd == FINISH:
                    if m.payload != hmac.new(self.key, mine, "sha256").digest():
                        return
                    key = AESCipher(self.key).encrypt(bytes(a ^ b for a, b in zip(its, mine)), use_base64=False, pad=False, iv=its[:12])[12:28]
                elif m.cmd == QUERY:
                    say(QUERY, json.dumps({"dps": self.dps}, separators=(",", ":")).encode())
                elif m.cmd == CONTROL:
                    assert m.payload[:3] == b"3.5", m.payload[:15]
                    new = json.loads(m.payload[15:])["data"]["dps"]
                    if "28" in new:
                        self.colours.append((time.time(), new.pop("28")))
                    self.dps.update(new)
                    if "21" in new:
                        self.modes.append((time.time(), new["21"]))
                    say(CONTROL, b"")
                    if new:
                        say(STATUS, b"3.5" + bytes(12) + json.dumps({"protocol": 4, "t": 1, "data": {"dps": new}}).encode())
        except OSError:
            pass
        finally:
            c.close()
