package com.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// plain unit test, no spring and no db. the cipher only needs a key string
class AesGcmFieldCipherTest {

    private static final String ADDRESS = "Õismäe tee 5, Tallinn"; // non ascii on purpose, checks utf-8

    private final FieldCipher cipher = new AesGcmFieldCipher(key(32, (byte) 1));

    // base64 key of given length, all bytes = fill. fixed so tests are repeatable
    private static String key(int length, byte fill) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, fill);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    @DisplayName("decrypting gives back the original text, including non ascii letters")
    void roundTrip() {
        String stored = cipher.encrypt(ADDRESS);
        assertThat(cipher.decrypt(stored)).isEqualTo(ADDRESS);
    }

    @Test
    @DisplayName("same text encrypts differently every time (random iv), has v1 prefix and no plaintext")
    void randomIvAndFormat() {
        String a = cipher.encrypt(ADDRESS);
        String b = cipher.encrypt(ADDRESS);
        assertThat(a).isNotEqualTo(b);
        assertThat(a).startsWith("v1:");
        assertThat(a).doesNotContain("Tallinn");
    }

    @Test
    @DisplayName("null stays null both ways, so nullable columns stay NULL")
    void nullStaysNull() {
        assertThat(cipher.encrypt(null)).isNull();
        assertThat(cipher.decrypt(null)).isNull();
    }

    @Test
    @DisplayName("changing one bit of the stored value is detected")
    void tamperDetected() {
        byte[] bytes = Base64.getDecoder().decode(cipher.encrypt(ADDRESS).substring(3));
        bytes[bytes.length - 1] ^= 1; // flip one bit in the tag
        String tampered = "v1:" + Base64.getEncoder().encodeToString(bytes);
        assertThatThrownBy(() -> cipher.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tampered");
    }

    @Test
    @DisplayName("a different key cant decrypt it")
    void otherKeyFails() {
        String stored = cipher.encrypt(ADDRESS);
        FieldCipher other = new AesGcmFieldCipher(key(32, (byte) 2));
        assertThatThrownBy(() -> other.decrypt(stored)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("plaintext without v1 prefix is rejected, not returned as if decrypted")
    void plaintextRejected() {
        assertThatThrownBy(() -> cipher.decrypt("Tallinn")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("broken base64 after the prefix is rejected")
    void brokenBase64Rejected() {
        assertThatThrownBy(() -> cipher.decrypt("v1:not*base64!"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Could not decrypt");
    }

    @Test
    @DisplayName("missing key or key that is not exactly 32 bytes stops the app at startup")
    void wrongKeyRejected() {
        assertThatThrownBy(() -> new AesGcmFieldCipher(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AesGcmFieldCipher(key(16, (byte) 1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new AesGcmFieldCipher(key(40, (byte) 1))).isInstanceOf(IllegalStateException.class);
    }
}
