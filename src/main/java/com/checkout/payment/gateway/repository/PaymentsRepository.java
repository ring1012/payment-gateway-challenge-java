package com.checkout.payment.gateway.repository;

import com.checkout.payment.gateway.mapper.PaymentsMapper;
import com.checkout.payment.gateway.mapper.OutboxMapper;
import java.util.Optional;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository that stores and retrieves payments.
 */
@Repository
public class PaymentsRepository {

  private final PaymentsMapper paymentsMapper;
  private final OutboxMapper outboxMapper;

  /**
   * Creates the payment repository.
   *
   * @param paymentsMapper the payment mapper
   * @param outboxMapper the outbox mapper
   */
  public PaymentsRepository(PaymentsMapper paymentsMapper, OutboxMapper outboxMapper) {
    this.paymentsMapper = paymentsMapper;
    this.outboxMapper = outboxMapper;
  }

  /**
   * Stores a processed payment.
   *
   * @param payment the persistence entity to store
   */
  public void add(PaymentEntity payment) {
    paymentsMapper.insert(payment);
  }

  /**
   * Atomically stores a payment and its encrypted bank request for asynchronous processing.
   *
   * @param payment the initial payment entity
   * @param task the encrypted acquiring-bank request fields
   */
  @Transactional
  public void addWithOutbox(PaymentEntity payment, OutboxTask task) {
    paymentsMapper.insert(payment);
    outboxMapper.insert(task, LocalDateTime.now(ZoneOffset.UTC));
  }

  /**
   * Finds a payment by its identifier.
   *
   * @param id the payment identifier
   * @return the persistence entity when it exists
   */
  public Optional<PaymentEntity> get(UUID id) {
    return Optional.ofNullable(paymentsMapper.findById(id));
  }

  /**
   * Finds a payment created with the specified merchant request key.
   *
   * @param idempotencyKey the merchant request key
   * @return the matching payment when it exists
   */
  public Optional<PaymentEntity> getByIdempotencyKey(String idempotencyKey) {
    return Optional.ofNullable(paymentsMapper.findByIdempotencyKey(idempotencyKey));
  }
}
