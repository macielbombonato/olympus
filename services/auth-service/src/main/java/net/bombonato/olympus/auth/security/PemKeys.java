package net.bombonato.olympus.auth.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.HexFormat;

import net.bombonato.olympus.auth.domain.SigningKey;

public final class PemKeys {

    private PemKeys() {
    }

    public static ActiveKey generate(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return fromPair(generator.generateKeyPair());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not generate RSA key", ex);
        }
    }

    public static ActiveKey fromPrivatePem(String pem) {
        RSAPrivateKey privateKey = parsePrivate(pem);
        RSAPublicKey publicKey = publicFrom(privateKey);
        return new ActiveKey(kid(publicKey), privateKey, publicKey);
    }

    public static ActiveKey fromStored(SigningKey row) {
        ActiveKey parsed = fromPrivatePem(row.getPrivatePem());
        if (row.getKid() != null && !row.getKid().equals(parsed.kid())) {
            return new ActiveKey(row.getKid(), parsed.privateKey(), parsed.publicKey());
        }
        return parsed;
    }

    public static RSAPrivateKey parsePrivate(String pem) {
        try {
            byte[] der = decodePem(pem);
            return (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("OLYMPUS_JWT_PRIVATE_KEY is not a valid PKCS#8 RSA PEM", ex);
        }
    }

    public static RSAPublicKey publicFrom(RSAPrivateKey privateKey) {
        if (!(privateKey instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalStateException("OLYMPUS_JWT_PRIVATE_KEY must be a PKCS#8 RSA private key");
        }
        try {
            return (RSAPublicKey) KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not derive RSA public key", ex);
        }
    }

    public static String toPrivatePem(RSAPrivateKey key) {
        return toPem("PRIVATE KEY", key.getEncoded());
    }

    public static String toPublicPem(RSAPublicKey key) {
        return toPem("PUBLIC KEY", key.getEncoded());
    }

    public static String kid(RSAPublicKey key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static ActiveKey fromPair(KeyPair pair) {
        RSAPrivateKey privateKey = (RSAPrivateKey) pair.getPrivate();
        RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
        return new ActiveKey(kid(publicKey), privateKey, publicKey);
    }

    private static String toPem(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }

    private static byte[] decodePem(String pem) {
        String normalized = pem.replace("\\n", "\n");
        String base64 = normalized
                .replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }
}
