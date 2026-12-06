package com.checkout.payment.gateway.repository;

import java.util.UUID;

/**
 * Persistence model for a payment row.
 *
 * <p>This type mirrors the {@code payments} table and is intentionally separate from the generated
 * merchant API model ({@code PostPaymentResponse}); the database stores the status enum name
 * ({@code AUTHORIZED}/{@code DECLINED}) as a plain string.
 */
public class PaymentEntity {

  private UUID id;
  private String status;
  private Integer cardNumberLastFour;
  private Integer expiryMonth;
  private Integer expiryYear;
  private String currency;
  private Integer amount;
  private String idempotencyKey;
  private String encryptedCardNumber;

  /**
   * Returns the payment identifier.
   *
   * @return the payment identifier
   */
  public UUID getId() {
    return id;
  }

  /**
   * Sets the payment identifier.
   *
   * @param id the payment identifier
   */
  public void setId(UUID id) {
    this.id = id;
  }

  /**
   * Returns the stored status name.
   *
   * @return the status name, for example {@code AUTHORIZED}
   */
  public String getStatus() {
    return status;
  }

  /**
   * Sets the stored status name.
   *
   * @param status the status name
   */
  public void setStatus(String status) {
    this.status = status;
  }

  /**
   * Returns the last four card digits.
   *
   * @return the last four card digits
   */
  public Integer getCardNumberLastFour() {
    return cardNumberLastFour;
  }

  /**
   * Sets the last four card digits.
   *
   * @param cardNumberLastFour the last four card digits
   */
  public void setCardNumberLastFour(Integer cardNumberLastFour) {
    this.cardNumberLastFour = cardNumberLastFour;
  }

  /**
   * Returns the card expiry month.
   *
   * @return the card expiry month
   */
  public Integer getExpiryMonth() {
    return expiryMonth;
  }

  /**
   * Sets the card expiry month.
   *
   * @param expiryMonth the card expiry month
   */
  public void setExpiryMonth(Integer expiryMonth) {
    this.expiryMonth = expiryMonth;
  }

  /**
   * Returns the card expiry year.
   *
   * @return the card expiry year
   */
  public Integer getExpiryYear() {
    return expiryYear;
  }

  /**
   * Sets the card expiry year.
   *
   * @param expiryYear the card expiry year
   */
  public void setExpiryYear(Integer expiryYear) {
    this.expiryYear = expiryYear;
  }

  /**
   * Returns the payment currency.
   *
   * @return the payment currency
   */
  public String getCurrency() {
    return currency;
  }

  /**
   * Sets the payment currency.
   *
   * @param currency the payment currency
   */
  public void setCurrency(String currency) {
    this.currency = currency;
  }

  /**
   * Returns the amount in the currency minor unit.
   *
   * @return the amount
   */
  public Integer getAmount() {
    return amount;
  }

  /**
   * Sets the amount in the currency minor unit.
   *
   * @param amount the amount
   */
  public void setAmount(Integer amount) {
    this.amount = amount;
  }

  /**
   * Returns the merchant key that uniquely identifies the payment request.
   *
   * @return the idempotency key
   */
  public String getIdempotencyKey() {
    return idempotencyKey;
  }

  /**
   * Sets the merchant key that uniquely identifies the payment request.
   *
   * @param idempotencyKey the idempotency key
   */
  public void setIdempotencyKey(String idempotencyKey) {
    this.idempotencyKey = idempotencyKey;
  }

  /**
   * Returns the encrypted full card number retained for audit-free authorization recovery.
   *
   * @return the encrypted card number
   */
  public String getEncryptedCardNumber() {
    return encryptedCardNumber;
  }

  /**
   * Sets the encrypted full card number retained for authorization recovery.
   *
   * @param encryptedCardNumber the encrypted card number
   */
  public void setEncryptedCardNumber(String encryptedCardNumber) {
    this.encryptedCardNumber = encryptedCardNumber;
  }
}
