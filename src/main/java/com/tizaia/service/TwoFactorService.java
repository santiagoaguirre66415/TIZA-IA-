package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.RecoveryCode;
import com.tizaia.repository.RecoveryCodeRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.security.CryptoService;
import com.tizaia.security.QrCodes;
import com.tizaia.security.Totp;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verificación en dos pasos (TOTP) con códigos de recuperación. El secreto se guarda cifrado; un código no se puede
 * usar dos veces; los códigos de recuperación son de un solo uso y se guardan solo como hash.
 */
@Service
public class TwoFactorService {

    private static final String ISSUER = "Tiza IA";
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // sin 0/O/1/I
    private static final int RECOVERY_CODES = 8;

    private final UserRepository users;
    private final RecoveryCodeRepository recovery;
    private final CryptoService crypto;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final SecureRandom random = new SecureRandom();

    public TwoFactorService(UserRepository users, RecoveryCodeRepository recovery, CryptoService crypto,
                            PasswordEncoder encoder, AuditService audit) {
        this.users = users;
        this.recovery = recovery;
        this.crypto = crypto;
        this.encoder = encoder;
        this.audit = audit;
    }

    /** Paso 1: genera un secreto nuevo (aún sin activar) y el QR para la app autenticadora. */
    @Transactional
    public TwoFactorSetupView setup(Long userId) {
        AppUser u = find(userId);
        if (u.isTwoFactorEnabled()) throw new ApiException(400, "La verificación en dos pasos ya está activa. Desactívala primero para cambiarla.");
        String secret = Totp.newSecret();
        u.setTwoFactorSecretEnc(crypto.encrypt(userId, secret));
        u.setTwoFactorLastStep(0);
        users.save(u);
        String uri = Totp.uri(ISSUER, u.getEmail(), secret);
        return new TwoFactorSetupView(secret, uri, QrCodes.pngDataUri(uri, 220));
    }

    /** Paso 2: el usuario demuestra que su app genera los códigos; se activa y se entregan los códigos de recuperación. */
    @Transactional
    public RecoveryCodesView enable(Long userId, String code, String ip) {
        AppUser u = find(userId);
        if (u.isTwoFactorEnabled()) throw new ApiException(400, "La verificación en dos pasos ya está activa.");
        if (u.getTwoFactorSecretEnc() == null) throw new ApiException(400, "Primero genera el código QR.");
        long step = Totp.verify(crypto.decrypt(userId, u.getTwoFactorSecretEnc()), clean(code), u.getTwoFactorLastStep(), System.currentTimeMillis());
        if (step < 0) throw new ApiException(400, "El código no es correcto. Revisa la hora de tu teléfono e inténtalo de nuevo.");
        u.setTwoFactorLastStep(step);
        u.setTwoFactorEnabled(true);
        users.save(u);
        List<String> codes = newRecoveryCodes(userId);
        audit.record(userId, "TWO_FACTOR_ENABLED", null, ip);
        return new RecoveryCodesView(codes);
    }

    /** Desactivar exige la contraseña y un código vigente (o de recuperación): una sesión robada no basta. */
    @Transactional
    public void disable(Long userId, String password, String code, String ip) {
        AppUser u = find(userId);
        if (!u.isTwoFactorEnabled()) throw new ApiException(400, "La verificación en dos pasos no está activa.");
        if (!encoder.matches(password, u.getPasswordHash())) throw new ApiException(400, "La contraseña no es correcta");
        if (!checkCode(u, code)) throw new ApiException(400, "El código no es correcto");
        u.setTwoFactorEnabled(false);
        u.setTwoFactorSecretEnc(null);
        u.setTwoFactorLastStep(0);
        users.save(u);
        recovery.deleteAllFor(userId);
        audit.record(userId, "TWO_FACTOR_DISABLED", null, ip);
    }

    /**
     * ¿Es válido este código para el usuario? Acepta el TOTP de 6 dígitos (una sola vez) o un código de recuperación
     * (de un solo uso). Si es válido deja constancia para que no se pueda reutilizar.
     */
    @Transactional
    public boolean checkCode(AppUser u, String input) {
        String code = clean(input);
        if (code.matches("\\d{6}")) {
            if (u.getTwoFactorSecretEnc() == null) return false;
            long step = Totp.verify(crypto.decrypt(u.getId(), u.getTwoFactorSecretEnc()), code, u.getTwoFactorLastStep(), System.currentTimeMillis());
            if (step < 0) return false;
            u.setTwoFactorLastStep(step);
            users.save(u);
            return true;
        }
        return recovery.findByCodeHashAndUserIdAndUsedAtIsNull(hash(code), u.getId()).map(rc -> {
            rc.markUsed();
            recovery.save(rc);
            audit.record(u.getId(), "RECOVERY_CODE_USED", "quedan " + recovery.countByUserIdAndUsedAtIsNull(u.getId()), null);
            return true;
        }).orElse(false);
    }

    private List<String> newRecoveryCodes(Long userId) {
        recovery.deleteAllFor(userId);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < 10; j++) sb.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            String raw = sb.toString();
            recovery.save(new RecoveryCode(userId, hash(raw)));
            out.add(raw.substring(0, 5) + "-" + raw.substring(5)); // se muestra como XXXXX-XXXXX
        }
        return out;
    }

    /** Quita espacios y guiones y unifica mayúsculas: "abcde-fghjk" y "ABCDEFGHJK" son el mismo código. */
    static String clean(String s) { return s == null ? "" : s.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT); }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private AppUser find(Long id) { return users.findById(id).orElseThrow(() -> new ApiException(401, "Sesión inválida")); }
}
