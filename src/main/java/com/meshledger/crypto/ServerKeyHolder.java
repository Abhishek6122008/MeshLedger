package com.meshledger.crypto;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * Holds the server's RSA keypair.
 *
 * Every replica must hold the same key, or a packet sealed with one server's
 * public key can't be opened by another. The private key is read, in order,
 * from:
 *
 *   1. upi.mesh.server-key       a PKCS#8 key in Base64 (env UPI_MESH_SERVER_KEY)
 *   2. upi.mesh.server-key-file  a PEM file holding the same ("BEGIN PRIVATE KEY")
 *
 * and the public key is derived from it. With neither set, a fresh keypair is
 * made at startup, which is fine for the one-server demo only.
 *
 * In production the private key would live in an HSM or a KMS, never in a file
 * next to the app.
 */
@Component
public class ServerKeyHolder {

    private static final Logger log = LoggerFactory.getLogger(ServerKeyHolder.class);

    @Value("${upi.mesh.server-key:}")
    private String keyBase64 = "";

    @Value("${upi.mesh.server-key-file:}")
    private String keyFile = "";

    private KeyPair keyPair;

    @PostConstruct
    public void init() throws Exception {
        if (!keyBase64.isBlank()) {
            keyPair = fromPkcs8(keyBase64);
            log.info("Server RSA key loaded from upi.mesh.server-key. Public key: {}", fingerprint());
        } else if (!keyFile.isBlank()) {
            keyPair = fromPkcs8(Files.readString(Path.of(keyFile), StandardCharsets.US_ASCII));
            log.info("Server RSA key loaded from {}. Public key: {}", keyFile, fingerprint());
        } else {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            keyPair = gen.generateKeyPair();
            log.warn("No server key configured: generated a fresh one. Other replicas can't open packets sealed for it.");
        }
    }

    /** A keypair from a PKCS#8 RSA private key, as Base64 or PEM; the public half is derived from it. */
    static KeyPair fromPkcs8(String text) throws Exception {
        String base64 = text.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        KeyFactory rsa = KeyFactory.getInstance("RSA");
        PrivateKey priv = rsa.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        if (!(priv instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalArgumentException("server key must be an RSA private key with CRT parameters");
        }
        PublicKey pub = rsa.generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        return new KeyPair(pub, priv);
    }

    private String fingerprint() {
        return getPublicKeyBase64().substring(0, 32) + "...";
    }

    public PublicKey getPublicKey() {
        return keyPair.getPublic();
    }

    public PrivateKey getPrivateKey() {
        return keyPair.getPrivate();
    }

    public String getPublicKeyBase64() {
        return Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
    }
}
