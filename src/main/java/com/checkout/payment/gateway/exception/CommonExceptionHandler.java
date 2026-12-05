package com.checkout.payment.gateway.exception;

import com.checkout.payment.gateway.model.ErrorResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Translates application exceptions into JSON error responses.
 */
@ControllerAdvice
public class CommonExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(CommonExceptionHandler.class);

  /**
   * Handles a payment that cannot be found.
   *
   * @param ex the not found exception
   * @return a 404 response with a generic message
   */
  @ExceptionHandler(EventProcessingException.class)
  public ResponseEntity<ErrorResponse> handleException(EventProcessingException ex) {
    LOG.debug("Payment not found", ex);
    return new ResponseEntity<>(new ErrorResponse("Page not found"),
        HttpStatus.NOT_FOUND);
  }

  /**
   * Handles a payment request that fails business validation.
   *
   * @param ex the validation exception
   * @return a 400 response with the validation message
   */
  @ExceptionHandler(InvalidPaymentRequestException.class)
  public ResponseEntity<ErrorResponse> handleInvalidPaymentRequest(
      InvalidPaymentRequestException ex) {
    LOG.debug("Invalid payment request: {}", ex.getMessage());
    return new ResponseEntity<>(new ErrorResponse(ex.getMessage()), HttpStatus.BAD_REQUEST);
  }

  /**
   * Handles a payment request that fails field validation.
   *
   * @param ex the field validation exception
   * @return a 400 response with the first validation message
   */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ErrorResponse> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex) {
    String message = ex.getBindingResult().getFieldErrors().stream()
        .findFirst()
        .map(error -> error.getDefaultMessage())
        .orElse("invalid payment request");
    LOG.debug("Invalid payment request: {}", message);
    return new ResponseEntity<>(new ErrorResponse(message), HttpStatus.BAD_REQUEST);
  }

  /**
   * Handles a request body that cannot be parsed.
   *
   * @param ex the parsing exception
   * @return a 400 response with a generic message
   */
  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ErrorResponse> handleHttpMessageNotReadable(
      HttpMessageNotReadableException ex) {
    LOG.debug("Request body could not be parsed", ex);
    return new ResponseEntity<>(new ErrorResponse("Invalid request body"),
        HttpStatus.BAD_REQUEST);
  }

  /**
   * Handles a path parameter that cannot be converted to its target type.
   *
   * @param ex the type mismatch exception
   * @return a 400 response with a generic message
   */
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<ErrorResponse> handleMethodArgumentTypeMismatch(
      MethodArgumentTypeMismatchException ex) {
    LOG.debug("Invalid path parameter: {}", ex.getMessage());
    return new ResponseEntity<>(new ErrorResponse("Invalid payment id"),
        HttpStatus.BAD_REQUEST);
  }

  /**
   * Handles an unavailable or failing acquiring bank simulator.
   *
   * @param ex the bank simulator exception
   * @return a 502 response with the bank error message
   */
  @ExceptionHandler(BankSimulatorException.class)
  public ResponseEntity<ErrorResponse> handleBankSimulatorException(
      BankSimulatorException ex) {
    LOG.warn("Bank simulator request failed: {}", ex.getMessage());
    return new ResponseEntity<>(new ErrorResponse(ex.getMessage()),
        HttpStatus.BAD_GATEWAY);
  }
}
