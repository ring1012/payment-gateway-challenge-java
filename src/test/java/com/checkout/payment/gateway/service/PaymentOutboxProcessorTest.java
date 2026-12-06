package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.repository.OutboxRepository;
import com.checkout.payment.gateway.repository.OutboxTask;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for scheduled payment outbox processing.
 */
@ExtendWith(MockitoExtension.class)
class PaymentOutboxProcessorTest {

  @Mock
  private OutboxRepository outboxRepository;

  @Mock
  private OutboxPayloadCipher outboxPayloadCipher;

  @Mock
  private BankSimulatorClient bankSimulatorClient;

  private PaymentOutboxProcessor processor;

  /**
   * Builds a worker with short deterministic polling settings.
   */
  @BeforeEach
  void setUp() {
    processor = new PaymentOutboxProcessor(outboxRepository, outboxPayloadCipher,
        bankSimulatorClient, new SimpleMeterRegistry(), 10, 30, 5, 300, 0);
  }

  /**
   * Verifies that a successfully leased task is submitted and completed once.
   */
  @Test
  void poll_whenLeaseIsAcquired_completesThePayment() {
    UUID paymentId = UUID.randomUUID();
    OutboxTask task = task(paymentId);
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    when(outboxRepository.findClaimable(any(LocalDateTime.class), eq(10)))
        .thenReturn(List.of(task));
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(true);
    when(outboxPayloadCipher.decrypt("encrypted-card")).thenReturn("4111111111111111");
    when(outboxPayloadCipher.decrypt("encrypted-cvv")).thenReturn("123");
    when(bankSimulatorClient.authorize(any(BankPaymentRequest.class))).thenReturn(bankResponse);
    when(outboxRepository.complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.AUTHORIZED), any(LocalDateTime.class))).thenReturn(true);

    processor.poll();

    verify(outboxRepository).complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.AUTHORIZED), any(LocalDateTime.class));
    verify(outboxRepository, never()).reschedule(
        eq(paymentId), any(UUID.class), any(LocalDateTime.class), any(LocalDateTime.class));
  }

  /**
   * Verifies that a declined bank response completes the payment in the declined state.
   */
  @Test
  void poll_whenBankDeclines_completesAsDeclined() {
    UUID paymentId = UUID.randomUUID();
    OutboxTask task = task(paymentId);
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(false);
    when(outboxRepository.findClaimable(any(LocalDateTime.class), eq(10)))
        .thenReturn(List.of(task));
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(true);
    when(outboxPayloadCipher.decrypt("encrypted-card")).thenReturn("4111111111111111");
    when(outboxPayloadCipher.decrypt("encrypted-cvv")).thenReturn("123");
    when(bankSimulatorClient.authorize(any(BankPaymentRequest.class))).thenReturn(bankResponse);
    when(outboxRepository.complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.DECLINED), any(LocalDateTime.class))).thenReturn(true);

    processor.poll();

    verify(outboxRepository).complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.DECLINED), any(LocalDateTime.class));
  }

  /**
   * Verifies that a failed bank call releases its lease for a delayed retry.
   */
  @Test
  void poll_whenBankIsUnavailable_reschedulesTheTask() {
    UUID paymentId = UUID.randomUUID();
    OutboxTask task = task(paymentId);
    when(outboxRepository.findClaimable(any(LocalDateTime.class), eq(10)))
        .thenReturn(List.of(task));
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(true);
    when(outboxPayloadCipher.decrypt("encrypted-card")).thenReturn("4111111111111111");
    when(outboxPayloadCipher.decrypt("encrypted-cvv")).thenReturn("123");
    when(bankSimulatorClient.authorize(any(BankPaymentRequest.class)))
        .thenThrow(new BankSimulatorException("Bank simulator is unavailable"));
    when(outboxRepository.reschedule(eq(paymentId), any(UUID.class),
        any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(true);

    processor.poll();

    verify(outboxRepository).reschedule(eq(paymentId), any(UUID.class),
        any(LocalDateTime.class), any(LocalDateTime.class));
    verify(outboxRepository, never()).complete(
        eq(paymentId), any(UUID.class), any(PaymentStatus.class), any(LocalDateTime.class));
  }

  /**
   * Verifies that a competing worker's successful compare-and-set is required before bank access.
   */
  @Test
  void poll_whenAnotherWorkerOwnsLease_doesNotCallBank() {
    UUID paymentId = UUID.randomUUID();
    when(outboxRepository.findClaimable(any(LocalDateTime.class), eq(10)))
        .thenReturn(List.of(task(paymentId)));
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(false);

    processor.poll();

    verify(outboxPayloadCipher, never()).decrypt(any(String.class));
    verify(bankSimulatorClient, never()).authorize(any(BankPaymentRequest.class));
  }

  /**
   * Verifies that a just-created payment is authorized immediately and returns the bank result.
   */
  @Test
  void processImmediately_whenBankAuthorizes_returnsAuthorized() {
    UUID paymentId = UUID.randomUUID();
    OutboxTask task = task(paymentId);
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(true);
    when(outboxPayloadCipher.decrypt("encrypted-card")).thenReturn("4111111111111111");
    when(outboxPayloadCipher.decrypt("encrypted-cvv")).thenReturn("123");
    when(bankSimulatorClient.authorize(any(BankPaymentRequest.class))).thenReturn(bankResponse);
    when(outboxRepository.complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.AUTHORIZED), any(LocalDateTime.class))).thenReturn(true);

    PaymentStatus status = processor.processImmediately(task);

    assertThat(status).isEqualTo(PaymentStatus.AUTHORIZED);
    verify(outboxRepository).complete(eq(paymentId), any(UUID.class),
        eq(PaymentStatus.AUTHORIZED), any(LocalDateTime.class));
  }

  /**
   * Verifies that an immediate bank failure leaves the payment initial and schedules a retry.
   */
  @Test
  void processImmediately_whenBankIsUnavailable_returnsInitAndReschedules() {
    UUID paymentId = UUID.randomUUID();
    OutboxTask task = task(paymentId);
    when(outboxRepository.claim(eq(paymentId), any(LocalDateTime.class),
        any(LocalDateTime.class), any(UUID.class))).thenReturn(true);
    when(outboxPayloadCipher.decrypt("encrypted-card")).thenReturn("4111111111111111");
    when(outboxPayloadCipher.decrypt("encrypted-cvv")).thenReturn("123");
    when(bankSimulatorClient.authorize(any(BankPaymentRequest.class)))
        .thenThrow(new BankSimulatorException("Bank simulator is unavailable"));
    when(outboxRepository.reschedule(eq(paymentId), any(UUID.class),
        any(LocalDateTime.class), any(LocalDateTime.class))).thenReturn(true);

    PaymentStatus status = processor.processImmediately(task);

    assertThat(status).isEqualTo(PaymentStatus.INIT);
    verify(outboxRepository).reschedule(eq(paymentId), any(UUID.class),
        any(LocalDateTime.class), any(LocalDateTime.class));
  }

  /**
   * Creates a candidate work item for a payment.
   *
   * @param paymentId the payment identifier
   * @return the outbox candidate
   */
  private OutboxTask task(UUID paymentId) {
    OutboxTask task = new OutboxTask();
    task.setPaymentId(paymentId);
    task.setEncryptedCardNumber("encrypted-card");
    task.setEncryptedCvv("encrypted-cvv");
    task.setExpiryDate("04/2030");
    task.setCurrency("GBP");
    task.setAmount(100);
    task.setAttempts(0);
    return task;
  }
}
