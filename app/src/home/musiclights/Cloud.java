package home.musiclights;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import org.json.*;

/** Signs in to Tuya with a QR code and reads the lights' keys, as Tuya's own tuya-device-sharing-sdk does (user.py, customerapi.py).
 *  Only setting up needs it: leave() ends the login, and from then on the app talks to nothing but the lights. */
final class Cloud {
    static String gate = "https://apigw.iotbing.com";                  // the test puts its own server here
    // Tuya gave this id to Home Assistant; other open projects borrow it too. The phone may therefore name Home Assistant.
    private static final String APP = "HA_3y9q4ak7g4ephrvke";
    static final String OLD = "E0020002", UNKNOWN = "USERCODE_INCORRECT";

    /** Tuya answered, and said no. */
    static final class Refused extends IOException {
        final String code;
        Refused(JSONObject r) { super(r.optString("msg")); code = r.optString("code"); }
    }

    private final String user;
    private String token, access, refresh, terminal, api;

    Cloud(String userCode) { user = userCode; }

    private String url(String more) throws IOException {
        return gate + "/v1.0/m/life/home-assistant/qrcode/tokens" + more + "?clientid=" + APP + "&usercode=" + URLEncoder.encode(user, "UTF-8");
    }

    /** Asks for a new code. -> the text to show as a QR */
    String code() throws IOException, JSONException {
        JSONObject r = http("POST", url("") + "&schema=haauthorize", new String[0], "");
        if (!r.optBoolean("success")) throw new Refused(r);
        token = r.getJSONObject("result").getString("qrcode");
        return "tuyaSmart--qrLogin?token=" + token;
    }

    /** Has the phone scanned the code and said yes? After five minutes Tuya drops the code: Refused, OLD. */
    boolean scanned() throws IOException, JSONException {
        JSONObject r = http("GET", url("/" + token), new String[0], null);
        if (r.optString("code").equals(OLD)) throw new Refused(r);
        if (!r.optBoolean("success")) return false;
        r = r.getJSONObject("result");
        access = r.getString("access_token");
        refresh = r.getString("refresh_token");
        terminal = r.getString("terminal_id");
        api = r.getString("endpoint");
        return true;
    }

    /** Every colour light of every home, as the lines Show keeps: name, id, address (not known yet), key in hex. */
    List<String> lights() throws IOException, JSONException {
        Map<String, String> byId = new TreeMap<>();
        Set<String> names = new HashSet<>();
        JSONArray homes = new JSONArray(ask("GET", "/v1.0/m/life/users/homes", null));
        for (int h = 0; h < homes.length(); h++) {
            JSONObject home = new JSONObject().put("homeId", homes.getJSONObject(h).optString("ownerId"));
            JSONArray all = new JSONArray(ask("GET", "/v1.0/m/life/ha/home/devices", home));
            for (int i = 0; i < all.length(); i++) {
                JSONObject d = all.getJSONObject(i);
                String id = d.getString("id"), key = d.optString("local_key"), name = d.optString("name").trim().replaceAll("[\\s;]+", " ");
                if (key.length() != 16 || d.optBoolean("sub") || byId.containsKey(id) || !String.valueOf(d.opt("status")).contains("\"colour_data")) continue;
                if (name.isEmpty()) name = "Light";
                String one = name;
                for (int n = 2; !names.add(one); n++) one = name + " " + n;
                byId.put(id, one + " " + id + " 0.0.0.0 " + hex(key.getBytes(StandardCharsets.ISO_8859_1)));
            }
        }
        return new ArrayList<>(byId.values());
    }

    /** Ends the login: Tuya forgets this TV. */
    void leave() throws IOException, JSONException {
        ask("POST", "/v1.0/m/token/terminal/expire", new JSONObject().put("accessToken", access).put("terminalId", terminal));
    }

    /** One signed and sealed question. -> the answer's result as JSON text */
    private String ask(String method, String path, JSONObject said) throws IOException, JSONException {
        String id = UUID.randomUUID().toString(), hash, sealed = "", sign = "";
        try { hash = hex(MessageDigest.getInstance("MD5").digest((id + refresh).getBytes())); } catch (GeneralSecurityException e) { throw new IOException(e); }
        byte[] key = hmac(id, hash).substring(0, 16).getBytes();
        if (said != null) {
            byte[] iv = UUID.randomUUID().toString().substring(0, 12).getBytes(), body = said.toString().getBytes();       // the key is new each time
            body = Bulb.gcm(Cipher.ENCRYPT_MODE, key, iv, null, body, 0, body.length);
            byte[] all = Arrays.copyOf(iv, 12 + body.length);
            System.arraycopy(body, 0, all, 12, body.length);
            sealed = Base64.getEncoder().encodeToString(all);
        }
        String[] head = {"X-appKey", APP, "X-requestId", id, "X-time", "" + System.currentTimeMillis(), "X-token", access, "X-sign", ""};
        for (int i = 0; i < 8; i += 2) sign += (i > 0 ? "||" : "") + head[i] + "=" + head[i + 1];
        head[9] = hmac(hash, sign + sealed);
        boolean get = method.equals("GET");
        JSONObject r = http(method, api + path + (get && said != null ? "?encdata=" + URLEncoder.encode(sealed, "UTF-8") : ""), head,
                get ? null : new JSONObject().put("encdata", sealed).toString());
        if (!r.optBoolean("success")) throw new Refused(r);
        byte[] got = Base64.getDecoder().decode(r.opt("result") instanceof String ? r.getString("result") : "");
        return got.length < 28 ? "[]" : new String(Bulb.gcm(Cipher.DECRYPT_MODE, key, Arrays.copyOf(got, 12), null, got, 12, got.length - 12));
    }

    private static JSONObject http(String method, String url, String[] head, String body) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setRequestMethod(method);
        for (int i = 0; i < head.length; i += 2) c.setRequestProperty(head[i], head[i + 1]);
        if (body != null) {
            c.setDoOutput(true);
            if (!body.isEmpty()) c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes()); }
        }
        try (Scanner s = new Scanner(c.getInputStream()).useDelimiter("\\A")) {
            return new JSONObject(s.next());
        } catch (NoSuchElementException e) {
            throw new IOException(e);
        }
    }

    private static String hmac(String key, String x) throws IOException { return hex(Bulb.hmac(key.getBytes(), x.getBytes())); }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }
}
