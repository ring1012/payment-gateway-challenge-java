package com.checkout.payment.gateway.exception;

/**
 * Thrown when a requested payment cannot be found or processed.
 */
public class EventProcessingException extends RuntimeException {

  /**
   * Creates the exception with a descriptive message.
   *
   * @param message the error message
   */
  public EventProcessingException(String message) {
    super(message);
  }
}
