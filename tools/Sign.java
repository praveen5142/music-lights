import com.android.apksig.ApkSigner;
import java.io.File;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.List;

/** Sign KEYSTORE IN.apk OUT.apk */
public class Sign {
    public static void main(String[] a) throws Exception {
        char[] p = "android".toCharArray();
        KeyStore k = KeyStore.getInstance(new File(a[0]), p);
        ApkSigner.SignerConfig c = new ApkSigner.SignerConfig.Builder("key", (PrivateKey) k.getKey("key", p), List.of((X509Certificate) k.getCertificate("key"))).build();
        new ApkSigner.Builder(List.of(c)).setInputApk(new File(a[1])).setOutputApk(new File(a[2])).setMinSdkVersion(29).setV1SigningEnabled(false).build().sign();
    }
}
