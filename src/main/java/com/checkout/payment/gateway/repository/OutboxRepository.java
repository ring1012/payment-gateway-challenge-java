package com.checkout.payment.gateway.repository;

import com.checkout.payment.gateway.mapper.OutboxMapper;
import com.checkout.payment.gateway.mapper.PaymentsMapper;
import com.checkout.payment.gateway.model.PaymentStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates outbox leases and atomic completion of payment state transitions.
 */
@Repository
public class OutboxRepository {

  private final OutboxMapper outboxMapper;
  private final PaymentsMapper paymentsMapper;

  /**
   * Creates the outbox persistence boundary.
   *
   * @param outboxMapper the durable task mapper
   * @param paymentsMapper the payment mapper
   */
  public OutboxRepository(OutboxMapper outboxMapper, PaymentsMapper paymentsMapper) {
    this.outboxMapper = outboxMapper;
    this.paymentsMapper = paymentsMapper;
  }

  /**
   * Reads a bounded set of tasks that may be claimed by a worker.
   *
   * @param now the current UTC time
   * @param limit the maximum candidates
   * @return candidate tasks
   */
  public List<OutboxTask> findClaimable(LocalDateTime now, int limit) {
    return outboxMapper.findClaimable(now, limit);
  }

  /**
   * Attempts to acquire a task with a compare-and-set lease.
   *
   * @param paymentId the payment identifier
   * @param now the current UTC time
   * @param leaseUntil the lease expiration time
   * @param leaseToken the unique worker token
   * @return true only when this worker acquired the lease
   */
  public boolean claim(UUID paymentId, LocalDateTime now, LocalDateTime leaseUntil,
      UUID leaseToken) {
    return outboxMapper.claim(paymentId, now, leaseUntil, leaseToken) == 1;
  }

  /**
   * Completes the outbox task and payment state in one database transaction.
   *
   * @param paymentId the payment identifier
   * @param leaseToken the worker ownership token
   * @param status the bank authorization result
   * @param now the current UTC time
   * @return true only when the worker still owned and completed the task
   */
  @Transactional
  public boolean complete(UUID paymentId, UUID leaseToken, PaymentStatus status,
      LocalDateTime now) {
    if (outboxMapper.complete(paymentId, leaseToken, now) != 1) {
      return false;
    }
    if (paymentsMapper.updateStatus(paymentId, status.name()) != 1) {
      throw new IllegalStateException("Payment was not in the initial state during completion");
    }
    return true;
  }

  /**
   * Releases a task for retry when its bank request fails.
   *
   * @param paymentId the payment identifier
   * @param leaseToken the worker ownership token
   * @param availableAt the next retry time
   * @param now the current UTC time
   * @return true only when this worker still owned the task
   */
  public boolean reschedule(UUID paymentId, UUID leaseToken, LocalDateTime availableAt,
      LocalDateTime now) {
    return outboxMapper.reschedule(paymentId, leaseToken, availableAt, now) == 1;
  }
}
