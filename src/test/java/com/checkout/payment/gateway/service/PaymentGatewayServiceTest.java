package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.YearMonth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for the payment processing service.
 */
@ExtendWith(MockitoExtension.class)
class PaymentGatewayServiceTest {

  @Mock
  private PaymentsRepository paymentsRepository;

  @Mock
  private BankSimulatorClient bankSimulatorClient;

  private SimpleMeterRegistry meterRegistry;
  private PaymentGatewayService paymentGatewayService;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    paymentGatewayService = new PaymentGatewayService(paymentsRepository, bankSimulatorClient, meterRegistry);
  }

  /**
   * Verifies that an authorized bank response produces an authorized payment.
   */
  @Test
  void processPayment_whenBankAuthorizes_returnsAuthorizedPayment() {
    PostPaymentRequest request = validRequest();
    when(bankSimulatorClient.authorize(request)).thenReturn(bankResponse(true));

    PostPaymentResponse payment = paymentGatewayService.processPayment(request);

    assertThat(payment.getId()).isNotNull();
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.AUTHORIZED);
    assertThat(payment.getCardNumberLastFour()).isEqualTo(8877);
    assertThat(payment.getExpiryMonth()).isEqualTo(request.getExpiryMonth());
    assertThat(payment.getExpiryYear()).isEqualTo(request.getExpiryYear());
    assertThat(payment.getCurrency()).isEqualTo("GBP");
    assertThat(payment.getAmount()).isEqualTo(100);
    assertThat(meterRegistry.counter("payment.process.outcome", "outcome", "authorized").count())
        .isEqualTo(1.0);
    verify(paymentsRepository).add(payment);
  }

  /**
   * Verifies that a declined bank response produces a declined payment.
   */
  @Test
  void processPayment_whenBankDeclines_returnsDeclinedPayment() {
    PostPaymentRequest request = validRequest();
    when(bankSimulatorClient.authorize(request)).thenReturn(bankResponse(false));

    PostPaymentResponse payment = paymentGatewayService.processPayment(request);

    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.DECLINED);
    verify(paymentsRepository).add(payment);
  }

  /**
   * Verifies that an expired card is rejected before the bank is called.
   */
  @Test
  void processPayment_whenCardIsExpired_throwsInvalidPaymentRequestException() {
    PostPaymentRequest request = validRequest();
    request.setExpiryMonth(1);
    request.setExpiryYear(YearMonth.now().minusYears(1).getYear());

    assertThatThrownBy(() -> paymentGatewayService.processPayment(request))
        .isInstanceOf(InvalidPaymentRequestException.class)
        .hasMessage("card has expired");

    verifyNoInteractions(bankSimulatorClient, paymentsRepository);
  }

  /**
   * Verifies that an unknown currency is rejected before the bank is called.
   */
  @Test
  void processPayment_whenCurrencyIsUnsupported_throwsInvalidPaymentRequestException() {
    PostPaymentRequest request = validRequest();
    request.setCurrency("ZZZ");

    assertThatThrownBy(() -> paymentGatewayService.processPayment(request))
        .isInstanceOf(InvalidPaymentRequestException.class)
        .hasMessage("currency must be a valid ISO 4217 currency code");

    verifyNoInteractions(bankSimulatorClient, paymentsRepository);
  }

  /**
   * Verifies that any payable ISO 4217 currency is accepted, including
   * currencies without decimal places.
   */
  @Test
  void processPayment_whenCurrencyHasNoDecimalPlaces_returnsPayment() {
    PostPaymentRequest request = validRequest();
    request.setCurrency("JPY");
    request.setAmount(100);
    when(bankSimulatorClient.authorize(request)).thenReturn(bankResponse(true));

    PostPaymentResponse payment = paymentGatewayService.processPayment(request);

    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.AUTHORIZED);
    assertThat(payment.getCurrency()).isEqualTo("JPY");
    assertThat(payment.getAmount()).isEqualTo(100);
    verify(paymentsRepository).add(payment);
  }

  /**
   * Verifies that a bank simulator failure is propagated and nothing is stored.
   */
  @Test
  void processPayment_whenBankSimulatorFails_throwsBankSimulatorException() {
    PostPaymentRequest request = validRequest();
    when(bankSimulatorClient.authorize(request))
        .thenThrow(new BankSimulatorException("Bank simulator is unavailable"));

    assertThatThrownBy(() -> paymentGatewayService.processPayment(request))
        .isInstanceOf(BankSimulatorException.class)
        .hasMessage("Bank simulator is unavailable");

    verifyNoInteractions(paymentsRepository);
  }

  /**
   * Creates a valid payment request with a future expiry date.
   *
   * @return a valid payment request
   */
  private PostPaymentRequest validRequest() {
    YearMonth expiryDate = YearMonth.now().plusYears(1);
    PostPaymentRequest request = new PostPaymentRequest();
    request.setCardNumber("2222405343248877");
    request.setExpiryMonth(expiryDate.getMonthValue());
    request.setExpiryYear(expiryDate.getYear());
    request.setCurrency("GBP");
    request.setAmount(100);
    request.setCvv("123");
    return request;
  }

  /**
   * Creates a bank response with the requested authorization result.
   *
   * @param authorized whether the bank authorized the payment
   * @return the bank response
   */
  private BankPaymentResponse bankResponse(boolean authorized) {
    BankPaymentResponse response = new BankPaymentResponse();
    response.setAuthorized(authorized);
    response.setAuthorizationCode("authorization-code");
    return response;
  }
}
