package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Tests confidentiality and recoverability of bank requests retained in the outbox.
 */
class OutboxPayloadCipherTest {

  private static final String TEST_KEY = "MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTI=";

  /**
   * Verifies that card and CVV values are independently opaque and recoverable.
   */
  @Test
  void encryptAndDecrypt_preservesCardAndCvvWithoutPlaintext() {
    OutboxPayloadCipher cipher = new OutboxPayloadCipher(TEST_KEY);
    String encryptedCard = cipher.encrypt("2222405343248877");
    String encryptedCvv = cipher.encrypt("123");

    assertThat(encryptedCard).doesNotContain("2222405343248877");
    assertThat(encryptedCvv).doesNotContain("123");
    assertThat(cipher.decrypt(encryptedCard)).isEqualTo("2222405343248877");
    assertThat(cipher.decrypt(encryptedCvv)).isEqualTo("123");
    assertThat(cipher.encrypt("2222405343248877")).isNotEqualTo(encryptedCard);
  }
}
