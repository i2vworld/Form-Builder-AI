package com.generalform.security.crypto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CryptoServiceTest {

    private static final byte[] KEY_256 = "0123456789abcdef0123456789abcdef".getBytes();

    private final CryptoService crypto = new CryptoService(Base64.getEncoder().encodeToString(KEY_256), "AES/GCM/NoPadding");

    @Test
    @DisplayName("encrypt/decrypt roundtrip preserves the plaintext")
    void roundtrip() {
        String plaintext = "Aadhaar 1234-5678-9012, phone +91 98765 43210";
        String ciphertext = crypto.encrypt(plaintext);
        assertThat(ciphertext).isNotEqualTo(plaintext);
        assertThat(crypto.decrypt(ciphertext)).isEqualTo(plaintext);
    }

    @Test
    @DisplayName("every encryption uses a fresh IV - same plaintext yields different ciphertext")
    void uniqueIv() {
        String plaintext = "deterministic-data";
        String first = crypto.encrypt(plaintext);
        String second = crypto.encrypt(plaintext);
        assertThat(first).isNotEqualTo(second);
        assertThat(crypto.decrypt(first)).isEqualTo(plaintext);
        assertThat(crypto.decrypt(second)).isEqualTo(plaintext);
    }

    @Test
    @DisplayName("tampered ciphertext fails decryption (AEAD tag check)")
    void tamperDetection() {
        String ciphertext = crypto.encrypt("protected payload");
        byte[] bytes = Base64.getDecoder().decode(ciphertext);
        bytes[bytes.length - 1] ^= 0x01; // flip one bit of the tag
        String tampered = Base64.getEncoder().encodeToString(bytes);
        assertThatThrownBy(() -> crypto.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("data encrypted with one key cannot be decrypted with another")
    void wrongKey() {
        String ciphertext = crypto.encrypt("secret");
        byte[] otherKey = new byte[32];
        otherKey[0] = 42;
        CryptoService other = new CryptoService(Base64.getEncoder().encodeToString(otherKey), "AES/GCM/NoPadding");
        assertThatThrownBy(() -> other.decrypt(ciphertext))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ephemeral dev key mode still works but is isolated per instance")
    void ephemeralKey() {
        CryptoService ephemeral = new CryptoService("", "AES/GCM/NoPadding");
        String ct = ephemeral.encrypt("dev-data");
        assertThat(ephemeral.decrypt(ct)).isEqualTo("dev-data");
    }
}
