import java.math.BigInteger;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/** Genera un par de claves VAPID (ECDSA P-256). Uso: java scripts/GenerarVapid.java */
public class GenerarVapid {
    static byte[] fixed32(BigInteger v) {
        byte[] b = v.toByteArray(), out = new byte[32];
        int n = Math.min(b.length, 32);
        System.arraycopy(b, b.length - n, out, 32 - n, n);
        return out;
    }
    static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    public static void main(String[] args) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        var kp = g.generateKeyPair();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();
        ECPrivateKey priv = (ECPrivateKey) kp.getPrivate();
        byte[] point = new byte[65];
        point[0] = 4;
        System.arraycopy(fixed32(pub.getW().getAffineX()), 0, point, 1, 32);
        System.arraycopy(fixed32(pub.getW().getAffineY()), 0, point, 33, 32);
        System.out.println("TIZA_VAPID_PUBLIC=" + b64(point));
        System.out.println("TIZA_VAPID_PRIVATE=" + b64(fixed32(priv.getS())));
        System.out.println("TIZA_VAPID_SUBJECT=mailto:correo-del-cliente@dominio.com");
    }
}