package com.checkout.payment.gateway.controller;

import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.service.PaymentGatewayService;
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

  /**
   * Creates the payment gateway controller.
   *
   * @param paymentGatewayService the payment application service
   */
  public PaymentGatewayController(PaymentGatewayService paymentGatewayService) {
    this.paymentGatewayService = paymentGatewayService;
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
    PostPaymentResponse payment = paymentGatewayService.processPayment(paymentRequest);
    return new ResponseEntity<>(payment, HttpStatus.CREATED);
  }

  /**
   * Retrieves a previously processed payment by its identifier.
   *
   * @param id the payment identifier
   * @return the stored payment with HTTP 200
   */
  @GetMapping("/payment/{id}")
  public ResponseEntity<PostPaymentResponse> getPostPaymentEventById(@PathVariable UUID id) {
    return new ResponseEntity<>(paymentGatewayService.getPaymentById(id), HttpStatus.OK);
  }
}
