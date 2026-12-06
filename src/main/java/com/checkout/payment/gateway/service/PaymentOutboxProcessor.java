package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.repository.OutboxRepository;
import com.checkout.payment.gateway.repository.OutboxTask;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Claims durable payment authorization work and safely retries interrupted or failed attempts.
 */
@Component
public class PaymentOutboxProcessor {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentOutboxProcessor.class);

  private final OutboxRepository outboxRepository;
  private final OutboxPayloadCipher outboxPayloadCipher;
  private final BankSimulatorClient bankSimulatorClient;
  private final MeterRegistry meterRegistry;
  private final int batchSize;
  private final long leaseSeconds;
  private final long retryDelaySeconds;
  private final long maxRetryDelaySeconds;
  private final long pollJitterMaxMillis;

  /**
   * Creates the scheduled outbox worker.
   *
   * @param outboxRepository the durable outbox storage
   * @param outboxPayloadCipher decrypts persisted bank requests
   * @param bankSimulatorClient the acquiring bank client
   * @param meterRegistry the application metrics registry
   * @param batchSize maximum tasks to inspect per poll
   * @param leaseSeconds duration for which a worker owns a claimed task
   * @param retryDelaySeconds base delay before retrying an unavailable bank
   * @param maxRetryDelaySeconds upper bound for exponential retry delay
   * @param pollJitterMaxMillis maximum random delay before querying the outbox
   */
  public PaymentOutboxProcessor(OutboxRepository outboxRepository,
      OutboxPayloadCipher outboxPayloadCipher,
      BankSimulatorClient bankSimulatorClient,
      MeterRegistry meterRegistry,
      @Value("${payment.outbox.batch-size:10}") int batchSize,
      @Value("${payment.outbox.lease-seconds:30}") long leaseSeconds,
      @Value("${payment.outbox.retry-delay-seconds:5}") long retryDelaySeconds,
      @Value("${payment.outbox.max-retry-delay-seconds:300}") long maxRetryDelaySeconds,
      @Value("${payment.outbox.poll-jitter-max-ms:15000}") long pollJitterMaxMillis) {
    this.outboxRepository = outboxRepository;
    this.outboxPayloadCipher = outboxPayloadCipher;
    this.bankSimulatorClient = bankSimulatorClient;
    this.meterRegistry = meterRegistry;
    this.batchSize = batchSize;
    this.leaseSeconds = leaseSeconds;
    this.retryDelaySeconds = retryDelaySeconds;
    this.maxRetryDelaySeconds = maxRetryDelaySeconds;
    this.pollJitterMaxMillis = pollJitterMaxMillis;
  }

  /**
   * Polls for due tasks and processes only those this worker successfully leases.
   */
  @Scheduled(fixedDelayString = "${payment.outbox.poll-interval-ms:60000}",
      initialDelayString = "${payment.outbox.initial-delay-ms:60000}")
  public void poll() {
    if (!waitForPollJitter()) {
      return;
    }
    LocalDateTime now = utcNow();
    List<OutboxTask> candidates;
    try {
      candidates = outboxRepository.findClaimable(now, batchSize);
    } catch (RuntimeException ex) {
      LOG.error("Unable to read payment outbox candidates", ex);
      return;
    }

    for (OutboxTask task : candidates) {
      try {
        processCandidate(task);
      } catch (RuntimeException ex) {
        LOG.error("Payment outbox task {} failed outside bank processing",
            task.getPaymentId(), ex);
      }
    }
  }

  /**
   * Authorizes a just-persisted payment immediately instead of waiting for the next poll.
   *
   * <p>This keeps the merchant POST responsive with the bank result while preserving the same
   * lease, completion, and retry guarantees as the scheduled worker. When the bank cannot be
   * reached, the task is rescheduled and the payment remains in its initial state.
   *
   * @param task the task that was just committed with its payment
   * @return the resulting payment status, or {@link PaymentStatus#INIT} when the bank did not
   *     complete the authorization
   */
  public PaymentStatus processImmediately(OutboxTask task) {
    return processCandidate(task);
  }

  /**
   * Claims one candidate and performs its bank call without a second claim operation.
   *
   * @param task a candidate read from the outbox
   * @return the resulting payment status, or {@link PaymentStatus#INIT} when this worker did not
   *     complete the authorization
   */
  private PaymentStatus processCandidate(OutboxTask task) {
    UUID paymentId = task.getPaymentId();
    UUID leaseToken = UUID.randomUUID();
    LocalDateTime now = utcNow();
    LocalDateTime leaseUntil = now.plusSeconds(leaseSeconds);
    if (!outboxRepository.claim(paymentId, now, leaseUntil, leaseToken)) {
      return PaymentStatus.INIT;
    }

    try {
      BankPaymentRequest bankRequest = new BankPaymentRequest();
      bankRequest.setCardNumber(outboxPayloadCipher.decrypt(task.getEncryptedCardNumber()));
      bankRequest.setCvv(outboxPayloadCipher.decrypt(task.getEncryptedCvv()));
      bankRequest.setExpiryDate(task.getExpiryDate());
      bankRequest.setCurrency(task.getCurrency());
      bankRequest.setAmount(task.getAmount());
      BankPaymentResponse response = bankSimulatorClient.authorize(bankRequest);
      PaymentStatus status = Boolean.TRUE.equals(response.getAuthorized())
          ? PaymentStatus.AUTHORIZED
          : PaymentStatus.DECLINED;
      if (outboxRepository.complete(paymentId, leaseToken, status, utcNow())) {
        recordOutcome(status.getValue().toLowerCase());
        LOG.info("Payment {} authorization completed with status {}", paymentId, status);
        return status;
      }
      LOG.info("Payment {} authorization result discarded after its lease expired", paymentId);
      return PaymentStatus.INIT;
    } catch (BankSimulatorException ex) {
      LocalDateTime retryAt = utcNow().plusSeconds(retryDelaySeconds(task));
      boolean rescheduled = outboxRepository.reschedule(paymentId, leaseToken, retryAt, utcNow());
      recordOutcome("bank-error");
      if (rescheduled) {
        LOG.warn("Bank authorization for payment {} failed; retry scheduled: {}",
            paymentId, ex.getMessage());
      } else {
        LOG.info("Payment {} bank failure occurred after its lease expired", paymentId);
      }
      return PaymentStatus.INIT;
    }
  }

  /**
   * Spreads scheduled database reads across replicas to reduce simultaneous CAS contention.
   *
   * @return false when the worker is interrupted before querying
   */
  private boolean waitForPollJitter() {
    long maximumDelay = Math.max(0, pollJitterMaxMillis);
    if (maximumDelay == 0) {
      return true;
    }
    long delay = ThreadLocalRandom.current().nextLong(maximumDelay + 1);
    try {
      Thread.sleep(delay);
      return true;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      LOG.warn("Payment outbox poll interrupted before candidate lookup");
      return false;
    }
  }

  /**
   * Returns the current time in UTC for consistent lease comparisons.
   *
   * @return the current UTC local date-time
   */
  private LocalDateTime utcNow() {
    return LocalDateTime.now(ZoneOffset.UTC);
  }

  /**
   * Calculates a capped exponential delay from the task's previous attempts.
   *
   * @param task the failed outbox task
   * @return the next retry delay in seconds
   */
  private long retryDelaySeconds(OutboxTask task) {
    long baseDelay = Math.max(1, retryDelaySeconds);
    long maximumDelay = Math.max(baseDelay, maxRetryDelaySeconds);
    long multiplier = 1L << Math.min(task.getAttempts(), 20);
    return Math.min(maximumDelay, baseDelay * multiplier);
  }

  /**
   * Records an authorization-worker outcome for operational monitoring.
   *
   * @param outcome the outcome label
   */
  private void recordOutcome(String outcome) {
    Counter.builder("payment.process.outcome")
        .description("Payment processing outcomes")
        .tag("outcome", outcome)
        .register(meterRegistry)
        .increment();
  }
}
