package com.generalform.security.crypto;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.Security;
import java.util.Base64;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

/**
 * AES-256-GCM authenticated encryption (Bouncy Castle provider).
 *
 * Ciphertext layout: [4-byte IV length][IV][AES-GCM ciphertext + 16-byte tag].
 * Any modification of the ciphertext fails decryption with an AEADBadTagException
 * (integrity + authenticity, per HIPAA encryption standards).
 *
 * Configure the 32-byte base64 master key via ENC_MASTER_KEY. Without it a random
 * ephemeral key is used for development convenience (data will not survive restart).
 */
@Slf4j
@Service
public class CryptoService {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_LENGTH = 12;

    private final SecretKeySpec keySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    public CryptoService(@Value("${app.compliance.encryption.master-key:}") String masterKey,
                         @Value("${app.compliance.encryption.algorithm:AES/GCM/NoPadding}") String algorithm) {
        Security.addProvider(new BouncyCastleProvider());
        byte[] keyBytes;
        boolean ephemeral = masterKey == null || masterKey.isBlank();
        if (ephemeral) {
            keyBytes = new byte[32];
            secureRandom.nextBytes(keyBytes);
            log.warn("ENC_MASTER_KEY not configured - using an ephemeral AES-256 key. Encrypted data will be unrecoverable after restart.");
        } else {
            keyBytes = Base64.getDecoder().decode(masterKey);
        }
        if (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32) {
            throw new IllegalStateException("ENC_MASTER_KEY must decode to 16, 24 or 32 bytes (AES-128/192/256)");
        }
        this.keySpec = new SecretKeySpec(keyBytes, "AES");
    }

    public String encrypt(String plaintext) {
        try {
            Cipher cipher = createCipher(Cipher.ENCRYPT_MODE);
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(4 + iv.length + ciphertext.length);
            buffer.putInt(iv.length).put(iv).put(ciphertext);
            return Base64.getEncoder().encodeToString(buffer.array());
        } catch (Exception e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(String ciphertextBase64) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(ciphertextBase64));
            int ivLength = buffer.getInt();
            if (ivLength <= 0 || ivLength > 32) {
                throw new IllegalArgumentException("Invalid IV length");
            }
            byte[] iv = new byte[ivLength];
            buffer.get(iv);
            byte[] ciphertext = new byte[buffer.remaining()];
            buffer.get(ciphertext);
            Cipher cipher = createCipher(Cipher.DECRYPT_MODE);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Decryption failed - data may have been tampered with or the key has changed", e);
        }
    }

    private Cipher createCipher(int mode) throws Exception {
        return Cipher.getInstance(TRANSFORMATION, "BC");
    }
}