package com.checkout.payment.gateway.exception;

/**
 * Thrown when a payment request fails the business validation rules.
 */
public class InvalidPaymentRequestException extends RuntimeException {

  /**
   * Creates the exception with a descriptive message.
   *
   * @param message the validation error message
   */
  public InvalidPaymentRequestException(String message) {
    super(message);
  }
}
