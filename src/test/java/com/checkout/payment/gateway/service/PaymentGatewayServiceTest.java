package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentEntity;
import com.checkout.payment.gateway.repository.PaymentEntityMapperImpl;
import com.checkout.payment.gateway.repository.OutboxTask;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.YearMonth;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

/**
 * Unit tests for the payment processing service.
 */
@ExtendWith(MockitoExtension.class)
class PaymentGatewayServiceTest {

  @Mock
  private PaymentsRepository paymentsRepository;

  @Mock
  private BankSimulatorClient bankSimulatorClient;

  @Mock
  private OutboxPayloadCipher outboxPayloadCipher;

  @Mock
  private PaymentOutboxProcessor paymentOutboxProcessor;

  @Mock
  private HttpServletRequest httpServletRequest;

  private SimpleMeterRegistry meterRegistry;
  private PaymentGatewayService paymentGatewayService;

  @BeforeEach
  void setUp() {
    meterRegistry = new SimpleMeterRegistry();
    paymentGatewayService = new PaymentGatewayService(paymentsRepository, bankSimulatorClient,
        meterRegistry, new PaymentEntityMapperImpl(), outboxPayloadCipher, paymentOutboxProcessor,
        httpServletRequest);
  }

  /**
   * Verifies that a valid request is stored and authorized immediately through its outbox task.
   */
  @Test
  void processPayment_whenRequestIsValid_returnsAuthorizedPayment() {
    stubBankRequestEncryption();
    when(paymentOutboxProcessor.processImmediately(any(OutboxTask.class)))
        .thenReturn(PaymentStatus.AUTHORIZED);
    PostPaymentRequest request = validRequest();

    PostPaymentResponse payment = paymentGatewayService.processPayment(request, "request-key-1");

    assertThat(payment.getId()).isNotNull();
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.AUTHORIZED);
    assertThat(payment.getCardNumberLastFour()).isEqualTo(8877);
    assertThat(payment.getExpiryMonth()).isEqualTo(request.getExpiryMonth());
    assertThat(payment.getExpiryYear()).isEqualTo(request.getExpiryYear());
    assertThat(payment.getCurrency()).isEqualTo("GBP");
    assertThat(payment.getAmount()).isEqualTo(100);
    assertThat(meterRegistry.counter("payment.process.outcome", "outcome", "init").count())
        .isZero();
    verify(paymentsRepository).addWithOutbox(any(PaymentEntity.class), any(OutboxTask.class));
    verify(paymentOutboxProcessor).processImmediately(any(OutboxTask.class));
    verify(bankSimulatorClient, never()).authorize(any(BankPaymentRequest.class));
  }

  /**
   * Verifies an invalid card-number format is stored as a rejected payment without an outbox.
   */
  @Test
  void recordRejectedCardPayment_persistsRejectedStatusWithoutSensitiveCardData() {
    PostPaymentRequest request = validRequest();
    request.setCardNumber("123");

    PostPaymentResponse payment =
        paymentGatewayService.recordRejectedCardPayment(request, "rejected-key");

    assertThat(payment.getId()).isNotNull();
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REJECTED);
    assertThat(payment.getCardNumberLastFour()).isZero();
    ArgumentCaptor<PaymentEntity> captor = ArgumentCaptor.forClass(PaymentEntity.class);
    verify(paymentsRepository).add(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("REJECTED");
    assertThat(captor.getValue().getEncryptedCardNumber()).isNull();
    verifyNoInteractions(bankSimulatorClient, outboxPayloadCipher);
  }

  /**
   * Verifies the console demo header makes the task eligible after a one-minute delay.
   */
  @Test
  void processPayment_whenDemoDelayHeaderIsPresent_defersTheOutboxTask() {
    stubBankRequestEncryption();
    when(httpServletRequest.getHeader("X-Mock-Outbox-Delay")).thenReturn("true");
    LocalDateTime beforeRequest = LocalDateTime.now(ZoneOffset.UTC);

    PostPaymentResponse payment =
        paymentGatewayService.processPayment(validRequest(), "delayed-key");

    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INIT);
    ArgumentCaptor<OutboxTask> taskCaptor = ArgumentCaptor.forClass(OutboxTask.class);
    verify(paymentsRepository).addWithOutbox(any(PaymentEntity.class), taskCaptor.capture());
    assertThat(taskCaptor.getValue().getAvailableAt())
        .isAfter(beforeRequest.plusSeconds(55))
        .isBefore(beforeRequest.plusSeconds(65));
    verify(paymentOutboxProcessor, never()).processImmediately(any(OutboxTask.class));
    assertThat(meterRegistry.counter("payment.process.outcome", "outcome", "init").count())
        .isEqualTo(1.0);
  }

  /**
   * Verifies that a repeated idempotency key returns its existing payment without a second task.
   */
  @Test
  void processPayment_whenKeyAlreadyExists_returnsExistingPayment() {
    PostPaymentRequest request = validRequest();
    PaymentEntity existing = new PaymentEntity();
    existing.setId(UUID.randomUUID());
    existing.setStatus("INIT");
    existing.setCardNumberLastFour(8877);
    existing.setExpiryMonth(request.getExpiryMonth());
    existing.setExpiryYear(request.getExpiryYear());
    existing.setCurrency("GBP");
    existing.setAmount(100);
    when(paymentsRepository.getByIdempotencyKey("request-key-2"))
        .thenReturn(Optional.of(existing));

    PostPaymentResponse payment = paymentGatewayService.processPayment(request, "request-key-2");

    assertThat(payment.getId()).isEqualTo(existing.getId());
    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.INIT);
    verify(paymentsRepository).getByIdempotencyKey("request-key-2");
    verifyNoInteractions(outboxPayloadCipher);
  }

  /**
   * Verifies that a concurrent insert race returns the payment created by the winning request.
   */
  @Test
  void processPayment_whenConcurrentInsertWins_returnsWinningPayment() {
    stubBankRequestEncryption();
    PostPaymentRequest request = validRequest();
    PaymentEntity existing = new PaymentEntity();
    existing.setId(UUID.randomUUID());
    existing.setStatus("INIT");
    when(paymentsRepository.getByIdempotencyKey("request-key-race"))
        .thenReturn(Optional.empty(), Optional.of(existing));
    doThrow(new DuplicateKeyException("duplicate idempotency key"))
        .when(paymentsRepository).addWithOutbox(any(PaymentEntity.class), any(OutboxTask.class));

    PostPaymentResponse payment =
        paymentGatewayService.processPayment(request, "request-key-race");

    assertThat(payment.getId()).isEqualTo(existing.getId());
    verify(paymentsRepository, times(2)).getByIdempotencyKey("request-key-race");
  }

  /**
   * Verifies that an expired card is rejected before the bank is called.
   */
  @Test
  void processPayment_whenCardIsExpired_throwsInvalidPaymentRequestException() {
    PostPaymentRequest request = validRequest();
    request.setExpiryMonth(1);
    request.setExpiryYear(YearMonth.now().minusYears(1).getYear());

    assertThatThrownBy(() -> paymentGatewayService.processPayment(request, "request-key-expired"))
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

    assertThatThrownBy(() -> paymentGatewayService.processPayment(request, "request-key-currency"))
        .isInstanceOf(InvalidPaymentRequestException.class)
        .hasMessage("currency must be a valid ISO 4217 currency code");

    verifyNoInteractions(bankSimulatorClient, paymentsRepository);
  }

  /**
   * Verifies that a missing idempotency key is rejected before persistence or bank preparation.
   */
  @Test
  void processPayment_whenIdempotencyKeyIsMissing_rejectsRequest() {
    assertThatThrownBy(() -> paymentGatewayService.processPayment(validRequest(), " "))
        .isInstanceOf(InvalidPaymentRequestException.class)
        .hasMessage("Idempotency-Key header is required");

    verifyNoInteractions(paymentsRepository);
    verifyNoInteractions(bankSimulatorClient, outboxPayloadCipher);
  }

  /**
   * Verifies that a valid zero-decimal currency is queued without being converted.
   */
  @Test
  void processPayment_whenCurrencyHasNoDecimalPlaces_returnsPayment() {
    stubBankRequestEncryption();
    when(paymentOutboxProcessor.processImmediately(any(OutboxTask.class)))
        .thenReturn(PaymentStatus.AUTHORIZED);
    PostPaymentRequest request = validRequest();
    request.setCurrency("JPY");
    request.setAmount(100);

    PostPaymentResponse payment = paymentGatewayService.processPayment(request, "request-key-jpy");

    assertThat(payment.getStatus()).isEqualTo(PaymentStatus.AUTHORIZED);
    assertThat(payment.getCurrency()).isEqualTo("JPY");
    assertThat(payment.getAmount()).isEqualTo(100);
    verify(paymentsRepository).addWithOutbox(any(PaymentEntity.class), any(OutboxTask.class));
  }

  /**
   * Verifies that the persisted entity stores the enum status name and only the last four digits.
   */
  @Test
  void processPayment_persistsEntityWithoutFullCardNumber() {
    stubBankRequestEncryption();
    when(paymentOutboxProcessor.processImmediately(any(OutboxTask.class)))
        .thenReturn(PaymentStatus.AUTHORIZED);
    PostPaymentRequest request = validRequest();
    paymentGatewayService.processPayment(request, "request-key-persist");

    ArgumentCaptor<PaymentEntity> captor = ArgumentCaptor.forClass(PaymentEntity.class);
    verify(paymentsRepository).addWithOutbox(captor.capture(), any(OutboxTask.class));
    PaymentEntity entity = captor.getValue();
    assertThat(entity.getId()).isNotNull();
    assertThat(entity.getStatus()).isEqualTo("INIT");
    assertThat(entity.getCardNumberLastFour()).isEqualTo(8877);
    assertThat(entity.getCurrency()).isEqualTo("GBP");
    assertThat(entity.getAmount()).isEqualTo(100);
    assertThat(entity.getIdempotencyKey()).isEqualTo("request-key-persist");
    assertThat(entity.getEncryptedCardNumber()).isEqualTo("encrypted-payload");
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
   * Stubs request mapping and encryption for tests that create a new outbox task.
   */
  private void stubBankRequestEncryption() {
    when(bankSimulatorClient.toBankRequest(any(PostPaymentRequest.class)))
        .thenReturn(new BankPaymentRequest());
    when(outboxPayloadCipher.encrypt(anyString())).thenReturn("encrypted-payload");
  }

}
