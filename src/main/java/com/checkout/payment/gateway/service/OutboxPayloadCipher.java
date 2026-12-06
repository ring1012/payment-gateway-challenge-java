package com.checkout.payment.gateway.service;

import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts durable bank requests so card data is never stored in plaintext.
 */
@Component
public class OutboxPayloadCipher {

  private static final int NONCE_LENGTH = 12;
  private static final int TAG_LENGTH_BITS = 128;
  private static final int KEY_LENGTH_BYTES = 32;

  private final SecretKeySpec secretKey;
  private final SecureRandom secureRandom = new SecureRandom();

  /**
   * Creates the cipher with a stable, externally configured AES-256 key.
   *
   * @param encodedKey the Base64 encoded 32-byte encryption key
   */
  public OutboxPayloadCipher(@Value("${payment.outbox.encryption-key}") String encodedKey) {
    byte[] key = Base64.getDecoder().decode(encodedKey);
    if (key.length != KEY_LENGTH_BYTES) {
      throw new IllegalArgumentException("Outbox encryption key must decode to 32 bytes");
    }
    this.secretKey = new SecretKeySpec(key, "AES");
    Arrays.fill(key, (byte) 0);
  }

  /**
   * Encrypts one sensitive string using AES-GCM with a fresh nonce.
   *
   * @param value the sensitive value to protect at rest
   * @return a Base64 encoding of nonce and authenticated ciphertext
   */
  public String encrypt(String value) {
    try {
      byte[] nonce = new byte[NONCE_LENGTH];
      secureRandom.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
      byte[] ciphertext = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder().encodeToString(
          ByteBuffer.allocate(nonce.length + ciphertext.length).put(nonce).put(ciphertext).array());
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("Unable to encrypt sensitive payment data", ex);
    }
  }

  /**
   * Authenticates and restores a sensitive string from its encrypted representation.
   *
   * @param encryptedValue the Base64 encoded nonce and ciphertext
   * @return the original sensitive value
   */
  public String decrypt(String encryptedValue) {
    try {
      byte[] payload = Base64.getDecoder().decode(encryptedValue);
      if (payload.length <= NONCE_LENGTH) {
        throw new IllegalArgumentException("Encrypted outbox payload is incomplete");
      }
      byte[] nonce = Arrays.copyOfRange(payload, 0, NONCE_LENGTH);
      byte[] ciphertext = Arrays.copyOfRange(payload, NONCE_LENGTH, payload.length);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, nonce));
      return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    } catch (GeneralSecurityException | IllegalArgumentException ex) {
      throw new IllegalStateException("Unable to decrypt sensitive payment data", ex);
    }
  }
}
