package net.bombonato.olympus.auth.security;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

public record ActiveKey(String kid, RSAPrivateKey privateKey, RSAPublicKey publicKey) {
}
