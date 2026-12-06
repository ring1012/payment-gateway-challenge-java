package com.checkout.payment.gateway.currency;

import static org.assertj.core.api.Assertions.assertThat;

import com.neovisionaries.i18n.CurrencyCode;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for ISO 4217 currency resolution and minor-unit handling.
 */
class CurrencySupportTest {

  /**
   * Verifies that a standard two-decimal currency is resolved.
   */
  @Test
  void find_whenCurrencyIsStandard_returnsCurrency() {
    CurrencyCode currency = CurrencySupport.find("GBP").orElseThrow();

    assertThat(currency).isEqualTo(CurrencyCode.GBP);
    assertThat(currency.getNumeric()).isEqualTo(826);
    assertThat(currency.getMinorUnit()).isEqualTo(2);
  }

  /**
   * Verifies that currencies with a different number of decimal places are
   * resolved with their own minor unit.
   */
  @Test
  void find_whenCurrencyHasDifferentMinorUnit_returnsCurrency() {
    assertThat(CurrencySupport.find("JPY").orElseThrow().getMinorUnit()).isZero();
    assertThat(CurrencySupport.find("KWD").orElseThrow().getMinorUnit()).isEqualTo(3);
  }

  /**
   * Verifies that unknown codes are not accepted.
   */
  @Test
  void find_whenCodeIsUnknown_returnsEmpty() {
    assertThat(CurrencySupport.find("ZZZ")).isEmpty();
    assertThat(CurrencySupport.find(null)).isEmpty();
  }

  /**
   * Verifies that ISO 4217 entries that cannot represent a card payment are
   * not accepted.
   */
  @Test
  void find_whenCurrencyIsNotPayable_returnsEmpty() {
    assertThat(CurrencySupport.find("XXX")).isEmpty();
    assertThat(CurrencySupport.find("XAU")).isEmpty();
    assertThat(CurrencySupport.find("BOV")).isEmpty();
  }

  /**
   * Verifies that minor units are converted using the currency's own number of
   * decimal places.
   */
  @Test
  void toMajorUnits_usesCurrencyMinorUnit() {
    assertThat(CurrencySupport.toMajorUnits(100, CurrencyCode.GBP))
        .isEqualByComparingTo(new BigDecimal("1.00"));
    assertThat(CurrencySupport.toMajorUnits(100, CurrencyCode.JPY))
        .isEqualByComparingTo(new BigDecimal("100"));
    assertThat(CurrencySupport.toMajorUnits(1000, CurrencyCode.KWD))
        .isEqualByComparingTo(new BigDecimal("1.000"));
  }
}
