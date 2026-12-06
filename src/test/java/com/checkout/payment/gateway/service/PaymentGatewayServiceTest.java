package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentEntity;
import com.checkout.payment.gateway.repository.PaymentEntityMapperImpl;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.YearMonth;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
    paymentGatewayService = new PaymentGatewayService(paymentsRepository, bankSimulatorClient,
        meterRegistry, new PaymentEntityMapperImpl());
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
    verify(paymentsRepository).add(any(PaymentEntity.class));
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
    verify(paymentsRepository).add(any(PaymentEntity.class));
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
    verify(paymentsRepository).add(any(PaymentEntity.class));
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
   * Verifies that the persisted entity stores the enum status name and only the last four digits.
   */
  @Test
  void processPayment_persistsEntityWithoutFullCardNumber() {
    PostPaymentRequest request = validRequest();
    when(bankSimulatorClient.authorize(request)).thenReturn(bankResponse(true));

    paymentGatewayService.processPayment(request);

    ArgumentCaptor<PaymentEntity> captor = ArgumentCaptor.forClass(PaymentEntity.class);
    verify(paymentsRepository).add(captor.capture());
    PaymentEntity entity = captor.getValue();
    assertThat(entity.getId()).isNotNull();
    assertThat(entity.getStatus()).isEqualTo("AUTHORIZED");
    assertThat(entity.getCardNumberLastFour()).isEqualTo(8877);
    assertThat(entity.getCurrency()).isEqualTo("GBP");
    assertThat(entity.getAmount()).isEqualTo(100);
  }

  /**
   * Verifies that a stored entity is mapped back to the API payment model.
   */
  @Test
  void getPaymentById_whenPaymentExists_returnsMappedPayment() {
    UUID id = UUID.randomUUID();
    PaymentEntity entity = new PaymentEntity();
    entity.setId(id);
    entity.setStatus("DECLINED");
    entity.setCardNumberLastFour(4321);
    entity.setExpiryMonth(12);
    entity.setExpiryYear(2030);
    entity.setCurrency("USD");
    entity.setAmount(50);
    when(paymentsRepository.get(id)).thenReturn(Optional.of(entity));

    PostPaymentResponse payment = paymentGatewayService.getPaymentById(id);

    assertThat(payment.getId()).isEqualTo(id);
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.DECLINED);
    assertThat(payment.getCardNumberLastFour()).isEqualTo(4321);
    assertThat(payment.getCurrency()).isEqualTo("USD");
  }

  /**
   * Verifies that a missing payment is reported when none is stored for the identifier.
   */
  @Test
  void getPaymentById_whenPaymentDoesNotExist_throwsEventProcessingException() {
    UUID id = UUID.randomUUID();
    when(paymentsRepository.get(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> paymentGatewayService.getPaymentById(id))
        .isInstanceOf(EventProcessingException.class)
        .hasMessage("Invalid ID");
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
