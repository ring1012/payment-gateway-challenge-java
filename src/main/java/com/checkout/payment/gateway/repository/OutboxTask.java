package com.checkout.payment.gateway.repository;

import java.util.UUID;
import java.time.LocalDateTime;

/**
 * Persisted work item containing separately encrypted card and CVV values.
 */
public class OutboxTask {

  private UUID paymentId;
  private String encryptedCardNumber;
  private String encryptedCvv;
  private String expiryDate;
  private String currency;
  private Integer amount;
  private Integer attempts;
  private LocalDateTime availableAt;

  /**
   * Returns the identifier shared by this task and its payment.
   *
   * @return the payment identifier
   */
  public UUID getPaymentId() {
    return paymentId;
  }

  /**
   * Sets the identifier shared by this task and its payment.
   *
   * @param paymentId the payment identifier
   */
  public void setPaymentId(UUID paymentId) {
    this.paymentId = paymentId;
  }

  /**
   * Returns the encrypted card number.
   *
   * @return the encrypted card number
   */
  public String getEncryptedCardNumber() {
    return encryptedCardNumber;
  }

  /**
   * Sets the encrypted card number.
   *
   * @param encryptedCardNumber the encrypted card number
   */
  public void setEncryptedCardNumber(String encryptedCardNumber) {
    this.encryptedCardNumber = encryptedCardNumber;
  }

  /**
   * Returns the encrypted card verification value.
   *
   * @return the encrypted CVV
   */
  public String getEncryptedCvv() {
    return encryptedCvv;
  }

  /**
   * Sets the encrypted card verification value.
   *
   * @param encryptedCvv the encrypted CVV
   */
  public void setEncryptedCvv(String encryptedCvv) {
    this.encryptedCvv = encryptedCvv;
  }

  /**
   * Returns the expiry string expected by the acquiring bank.
   *
   * @return the formatted expiry date
   */
  public String getExpiryDate() {
    return expiryDate;
  }

  /**
   * Sets the expiry string expected by the acquiring bank.
   *
   * @param expiryDate the formatted expiry date
   */
  public void setExpiryDate(String expiryDate) {
    this.expiryDate = expiryDate;
  }

  /**
   * Returns the payment currency.
   *
   * @return the currency
   */
  public String getCurrency() {
    return currency;
  }

  /**
   * Sets the payment currency.
   *
   * @param currency the currency
   */
  public void setCurrency(String currency) {
    this.currency = currency;
  }

  /**
   * Returns the amount in minor units.
   *
   * @return the amount
   */
  public Integer getAmount() {
    return amount;
  }

  /**
   * Sets the amount in minor units.
   *
   * @param amount the amount
   */
  public void setAmount(Integer amount) {
    this.amount = amount;
  }

  /**
   * Returns how many times a worker has claimed this task.
   *
   * @return the number of prior processing attempts
   */
  public Integer getAttempts() {
    return attempts;
  }

  /**
   * Sets how many times a worker has claimed this task.
   *
   * @param attempts the number of prior processing attempts
   */
  public void setAttempts(Integer attempts) {
    this.attempts = attempts;
  }

  /**
   * Returns the earliest time this task may be claimed.
   *
   * @return the task availability time in UTC
   */
  public LocalDateTime getAvailableAt() {
    return availableAt;
  }

  /**
   * Sets the earliest time this task may be claimed.
   *
   * @param availableAt the task availability time in UTC
   */
  public void setAvailableAt(LocalDateTime availableAt) {
    this.availableAt = availableAt;
  }
}
