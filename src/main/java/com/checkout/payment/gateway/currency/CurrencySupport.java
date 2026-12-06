package com.checkout.payment.gateway.currency;

import com.neovisionaries.i18n.CurrencyCode;
import java.math.BigDecimal;
import java.util.Optional;

/**
 * Resolves ISO 4217 currency codes and interprets amounts expressed in minor
 * units.
 */
public final class CurrencySupport {

  private CurrencySupport() {
  }

  /**
   * Finds a currency that can be used for a card payment.
   *
   * <p>ISO 4217 also contains funds, precious metals and codes without a
   * defined minor unit. Those entries cannot represent a card payment, so they
   * are treated as unsupported.</p>
   *
   * @param code the three-letter ISO 4217 currency code
   * @return the matching currency, or empty when the code is unknown or not
   *     usable for a payment
   */
  public static Optional<CurrencyCode> find(String code) {
    CurrencyCode currency = CurrencyCode.getByCode(code);
    if (currency == null
        || currency.getMinorUnit() < 0
        || currency.isFund()
        || currency.isPreciousMetal()) {
      return Optional.empty();
    }
    return Optional.of(currency);
  }

  /**
   * Converts an amount in the currency's minor unit to major units.
   *
   * <p>For example, 100 USD becomes 1.00 USD, 100 JPY stays 100 JPY and 1000
   * KWD becomes 1.000 KWD, because each currency defines its own number of
   * decimal places.</p>
   *
   * @param amount the amount in minor units
   * @param currency the currency that defines the minor-unit exponent
   * @return the amount in major units
   */
  public static BigDecimal toMajorUnits(int amount, CurrencyCode currency) {
    return BigDecimal.valueOf(amount).movePointLeft(currency.getMinorUnit());
  }
}
