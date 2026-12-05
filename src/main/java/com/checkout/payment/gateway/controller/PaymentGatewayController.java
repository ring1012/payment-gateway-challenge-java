package com.checkout.payment.gateway.controller;

import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.service.PaymentGatewayService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing the payment gateway merchant API.
 */
@RestController("api")
public class PaymentGatewayController {

  private final PaymentGatewayService paymentGatewayService;
  private final MeterRegistry meterRegistry;

  /**
   * Creates the payment gateway controller.
   *
   * @param paymentGatewayService the payment application service
   * @param meterRegistry the metrics registry
   */
  public PaymentGatewayController(PaymentGatewayService paymentGatewayService,
      MeterRegistry meterRegistry) {
    this.paymentGatewayService = paymentGatewayService;
    this.meterRegistry = meterRegistry;
  }

  /**
   * Processes a card payment through the acquiring bank.
   *
   * @param paymentRequest the merchant payment request
   * @return the processed payment with HTTP 201
   */
  @PostMapping("/payment")
  public ResponseEntity<PostPaymentResponse> processPayment(
      @Valid @RequestBody PostPaymentRequest paymentRequest) {
    Timer.Sample sample = Timer.start(meterRegistry);
    String outcome = "success";
    String httpStatus = "201";
    try {
      PostPaymentResponse payment = paymentGatewayService.processPayment(paymentRequest);
      return new ResponseEntity<>(payment, HttpStatus.CREATED);
    } catch (RuntimeException ex) {
      outcome = "error";
      httpStatus = resolveHttpStatus(ex);
      throw ex;
    } finally {
      recordApiMetrics("POST", "/payment", httpStatus, outcome, sample);
    }
  }

  /**
   * Retrieves a previously processed payment by its identifier.
   *
   * @param id the payment identifier
   * @return the stored payment with HTTP 200
   */
  @GetMapping("/payment/{id}")
  public ResponseEntity<PostPaymentResponse> getPostPaymentEventById(@PathVariable UUID id) {
    Timer.Sample sample = Timer.start(meterRegistry);
    String outcome = "success";
    String httpStatus = "200";
    try {
      return new ResponseEntity<>(paymentGatewayService.getPaymentById(id), HttpStatus.OK);
    } catch (RuntimeException ex) {
      outcome = "error";
      httpStatus = resolveHttpStatus(ex);
      throw ex;
    } finally {
      recordApiMetrics("GET", "/payment/{id}", httpStatus, outcome, sample);
    }
  }

  private void recordApiMetrics(String method, String path, String httpStatus, String outcome,
      Timer.Sample sample) {
    sample.stop(Timer.builder("payment.api.request.duration")
        .description("HTTP API request duration for payment endpoints")
        .tag("method", method)
        .tag("path", path)
        .tag("status", httpStatus)
        .tag("outcome", outcome)
        .register(meterRegistry));
    Counter.builder("payment.api.requests")
        .description("HTTP API request count for payment endpoints")
        .tag("method", method)
        .tag("path", path)
        .tag("status", httpStatus)
        .tag("outcome", outcome)
        .register(meterRegistry)
        .increment();
  }

  private String resolveHttpStatus(RuntimeException ex) {
    // Keep labels low-cardinality and aligned with CommonExceptionHandler mapping.
    String name = ex.getClass().getSimpleName();
    return switch (name) {
      case "MethodArgumentNotValidException", "HttpMessageNotReadableException",
          "MethodArgumentTypeMismatchException", "InvalidPaymentRequestException" -> "400";
      case "EventProcessingException" -> "404";
      case "BankSimulatorException" -> "502";
      default -> "500";
    };
  }
}
