package com.checkout.payment.gateway.controller;

import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.model.ErrorResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.service.PaymentGatewayService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Annotation;
import java.util.Comparator;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the payment gateway merchant API.
 *
 * <p>The controller owns the HTTP error mapping: it parses the body, runs bean validation and
 * translates service exceptions into the generated {@link ErrorResponse}. This keeps the service
 * free of HTTP concerns while avoiding reliance on a global exception handler.
 */
@RestController("api")
public class PaymentGatewayController {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayController.class);
  private static final String INVALID_REQUEST_BODY = "Invalid request body";
  private static final String INVALID_PAYMENT_ID = "Invalid payment id";
  private static final String PAYMENT_NOT_FOUND = "Page not found";
  private static final String INTERNAL_SERVER_ERROR = "Internal server error";
  private static final String CARD_NUMBER_FIELD = "cardNumber";

  private final PaymentGatewayService paymentGatewayService;
  private final Validator validator;
  private final ObjectMapper objectMapper;

  /**
   * Creates the payment gateway controller.
   *
   * @param paymentGatewayService the payment application service
   * @param validator the bean validator used for request field validation
   * @param objectMapper the Jackson mapper used to parse the request body
   */
  public PaymentGatewayController(PaymentGatewayService paymentGatewayService,
      Validator validator,
      ObjectMapper objectMapper) {
    this.paymentGatewayService = paymentGatewayService;
    this.validator = validator;
    this.objectMapper = objectMapper;
  }

  /**
   * Parses and validates a card payment before atomically scheduling bank authorization.
   *
   * @param body the raw merchant request body
   * @param idempotencyKey the merchant key for safe request retries
   * @param mockOutboxDelay whether the console demo should delay outbox availability
   * @return the initial payment with HTTP 201, or an error response
   */
  @PostMapping("/payment")
  public ResponseEntity<Object> processPayment(@RequestBody(required = false) String body,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestHeader(name = "X-Mock-Outbox-Delay", required = false) String mockOutboxDelay) {
    PostPaymentRequest paymentRequest;
    try {
      paymentRequest = objectMapper.readValue(body, PostPaymentRequest.class);
    } catch (Exception ex) {
      LOG.debug("Request body could not be parsed: {}", ex.getMessage());
      return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST_BODY);
    }

    if (paymentRequest == null) {
      LOG.debug("Request body was empty");
      return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST_BODY);
    }

    ResponseEntity<Object> validationError = validate(paymentRequest);
    if (validationError != null) {
      if (hasOnlyCardNumberViolations(paymentRequest)) {
        return persistRejectedCardPayment(paymentRequest, idempotencyKey, validationError);
      }
      return validationError;
    }

    try {
      PostPaymentResponse payment =
          paymentGatewayService.processPayment(paymentRequest, idempotencyKey,
              "true".equalsIgnoreCase(mockOutboxDelay));
      return ResponseEntity.status(HttpStatus.CREATED).body(payment);
    } catch (InvalidPaymentRequestException ex) {
      LOG.debug("Invalid payment request: {}", ex.getMessage());
      return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    } catch (Exception ex) {
      LOG.error("Unexpected payment processing failure", ex);
      return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_SERVER_ERROR);
    }
  }

  /**
   * Stores an otherwise valid request with a malformed card number and returns its rejected state.
   *
   * @param paymentRequest the merchant request with an invalid card-number format
   * @param idempotencyKey the merchant key for safe retries
   * @param validationError the formatted card-number validation response
   * @return the rejected payment as a 400 response, or the pre-existing idempotent payment
   */
  private ResponseEntity<Object> persistRejectedCardPayment(PostPaymentRequest paymentRequest,
      String idempotencyKey, ResponseEntity<Object> validationError) {
    try {
      PostPaymentResponse payment =
          paymentGatewayService.recordRejectedCardPayment(paymentRequest, idempotencyKey);
      if (payment.getStatus() != com.checkout.payment.gateway.model.PaymentStatus.REJECTED) {
        return ResponseEntity.status(HttpStatus.CREATED).body(payment);
      }
      ErrorResponse response = new ErrorResponse(
          ((ErrorResponse) validationError.getBody()).getMessage());
      response.setId(payment.getId());
      response.setStatus(payment.getStatus());
      return ResponseEntity.badRequest().body(response);
    } catch (InvalidPaymentRequestException ex) {
      return error(HttpStatus.BAD_REQUEST, ex.getMessage());
    } catch (Exception ex) {
      LOG.error("Unable to persist rejected payment", ex);
      return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_SERVER_ERROR);
    }
  }

  /**
   * Retrieves a previously processed payment by its identifier.
   *
   * @param id the raw payment identifier from the path
   * @return the stored payment with HTTP 200, or an error response
   */
  @GetMapping("/payment/{id}")
  public ResponseEntity<Object> getPostPaymentEventById(@PathVariable String id) {
    UUID paymentId;
    try {
      paymentId = UUID.fromString(id);
    } catch (IllegalArgumentException ex) {
      LOG.debug("Invalid payment id: {}", id);
      return error(HttpStatus.BAD_REQUEST, INVALID_PAYMENT_ID);
    }

    try {
      return ResponseEntity.ok(paymentGatewayService.getPaymentById(paymentId));
    } catch (EventProcessingException ex) {
      LOG.debug("Payment not found", ex);
      return error(HttpStatus.NOT_FOUND, PAYMENT_NOT_FOUND);
    } catch (Exception ex) {
      LOG.error("Unexpected payment retrieval failure", ex);
      return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_SERVER_ERROR);
    }
  }

  /**
   * Runs bean validation on the parsed request.
   *
   * @param paymentRequest the parsed payment request
   * @return a 400 error response when a constraint is violated, otherwise {@code null}
   */
  private ResponseEntity<Object> validate(PostPaymentRequest paymentRequest) {
    Set<ConstraintViolation<PostPaymentRequest>> violations = validator.validate(paymentRequest);
    if (violations.isEmpty()) {
      return null;
    }
    String message = violations.stream()
        .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
        .findFirst()
        .map(this::toValidationMessage)
        .orElse("Invalid payment request");
    LOG.debug("Invalid payment request: {}", message);
    return error(HttpStatus.BAD_REQUEST, message);
  }

  /**
   * Identifies card-number-only bean validation failures eligible for a rejected payment record.
   *
   * @param paymentRequest the parsed merchant request
   * @return true when every validation violation is on the card-number field
   */
  private boolean hasOnlyCardNumberViolations(PostPaymentRequest paymentRequest) {
    Set<ConstraintViolation<PostPaymentRequest>> violations = validator.validate(paymentRequest);
    return !violations.isEmpty() && violations.stream()
        .allMatch(violation -> CARD_NUMBER_FIELD.equals(
            violation.getPropertyPath().toString()));
  }

  /**
   * Builds a JSON error response from the generated error model.
   *
   * @param status the HTTP status to return
   * @param message the human readable error message
   * @return the error response
   */
  private ResponseEntity<Object> error(HttpStatus status, String message) {
    return ResponseEntity.status(status).body(new ErrorResponse(message));
  }

  /**
   * Formats a single constraint violation as an API field error.
   *
   * @param violation the violated constraint
   * @return the message in {@code field: reason} form
   */
  private String toValidationMessage(ConstraintViolation<?> violation) {
    String field = toApiFieldName(violation.getPropertyPath().toString());
    Annotation annotation = violation.getConstraintDescriptor().getAnnotation();
    String detail;
    if (annotation instanceof NotNull) {
      detail = "must not be null";
    } else if (annotation instanceof NotBlank) {
      detail = "must not be blank";
    } else if (annotation instanceof Min min) {
      detail = "must be at least " + min.value();
    } else if (annotation instanceof Max max) {
      detail = "must be at most " + max.value();
    } else if (annotation instanceof Pattern) {
      detail = "must match the required format";
    } else if (annotation instanceof Size) {
      detail = "has invalid size";
    } else {
      detail = violation.getMessage();
    }
    return field + ": " + detail;
  }

  /**
   * Converts a Java property name to the snake_case field name used by the API contract.
   *
   * @param field the Java property name
   * @return the API field name
   */
  private String toApiFieldName(String field) {
    if (field == null || field.isEmpty()) {
      return "field";
    }
    StringBuilder result = new StringBuilder();
    for (int i = 0; i < field.length(); i++) {
      char c = field.charAt(i);
      if (Character.isUpperCase(c)) {
        result.append('_').append(Character.toLowerCase(c));
      } else {
        result.append(c);
      }
    }
    return result.toString();
  }
}
