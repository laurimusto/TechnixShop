package com.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

// encrypts personal data before it goes to db: order contact + address, card brand + last4, users address + phone.
// jpa converter calls this on every read and write of those fields.
//
// key comes from env (DATA_ENCRYPTION_KEY), not from db. so if db dump leaks its only ciphertext.
// doesnt help if someone controls the running app, because app has the key.
//
// AES-GCM = encryption + tag. if one bit changes in db, decrypt fails instead of giving garbage.
//
// no AAD here (TotpSecretCipher has userId). converter only sees one column value, not the row,
// so cant bind it to user or order id. risk: someone with db write access can copy value from one row to another.
// we protect against data being read, not written.
//
// stored as: "v1:" + base64(iv 12 bytes | ciphertext | tag 16 bytes)
@Component
public class AesGcmFieldCipher implements FieldCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding"; // gcm doesnt need padding
    private static final int IV_BYTES = 12;       // standard iv size for gcm
    private static final int TAG_BITS = 128;      // tag is 16 bytes

    // SecureRandom not Random, iv must be unpredictable. its thread safe so one instance is fine
    private final SecureRandom random = new SecureRandom();
    // decoded once on startup. SecretKey doesnt change so threads can share it
    private final SecretKey key;

    public AesGcmFieldCipher(@Value("${app.data-encryption-key}") String configuredKey) {
        if (configuredKey == null) {
            throw new IllegalStateException("data-encryption key cannot be null");
        }
        // env value is base64, AES needs raw bytes. decode, not sha256 like totp key,
        // because key should already be 32 random bytes
        byte[] keyBytes = Base64.getDecoder().decode(configuredKey);
        // exactly 32 = AES-256. with < 32 a 40 byte key would start the app and crash on first checkout
        if (keyBytes.length != 32) {
            // fail on startup, not on first encrypt
            throw new IllegalStateException("DATA_ENCRYPTION_KEY must be exactly 32 bytes, base64 (openssl rand -base64 32)");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    @Override
    public String encrypt(String plaintext) {
        // nullable columns (card_brand before payment, user without address) stay NULL in db
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv); // new iv every time, same iv + same key breaks gcm
            // new Cipher every call, Cipher is not thread safe and this bean is singleton
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            // utf-8 explicitly, default charset is different on different machines ("Õismäe" would break)
            // doFinal adds the tag to the end
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            // iv goes together with ciphertext, its not secret just has to be unique.
            // "v1:" shows which key/format, so later key rotation works and migration knows what is already encrypted
            return "v1:" + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + encrypted.length)
                    .put(iv).put(encrypted).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not encrypt field", e);
        }
    }

    @Override
    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }
        // no prefix = plaintext or unknown version, throw instead of returning it like its decrypted
        if (!stored.startsWith("v1:")) {
            throw new IllegalStateException("no v1 in prefix");
        }

        String encoded = stored.substring(3); // remove "v1:"
        try {
            byte[] all = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            // first 12 bytes is iv
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            // rest is ciphertext + tag. doFinal checks tag first
            return new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            // tag doesnt match: value was changed or other key was used
            throw new IllegalStateException("Encrypted field was tampered with, or was encrypted with a different key", e);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // IllegalArgumentException = broken base64, other crypto errors go here too
            throw new IllegalStateException("Could not decrypt field", e);
        }
    }
}
