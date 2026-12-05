package com.checkout.payment.gateway.exception;

/**
 * Thrown when the acquiring bank simulator cannot process the request.
 */
public class BankSimulatorException extends RuntimeException {

  /**
   * Creates the exception with a descriptive message.
   *
   * @param message the error message
   */
  public BankSimulatorException(String message) {
    super(message);
  }

  /**
   * Creates the exception with a descriptive message and cause.
   *
   * @param message the error message
   * @param cause the underlying cause
   */
  public BankSimulatorException(String message, Throwable cause) {
    super(message, cause);
  }
}
