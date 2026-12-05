package com.checkout.payment.gateway.repository;

import com.checkout.payment.gateway.mapper.PaymentsMapper;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

/**
 * Repository that stores and retrieves payments.
 */
@Repository
public class PaymentsRepository {

  private final PaymentsMapper paymentsMapper;

  /**
   * Creates the payment repository.
   *
   * @param paymentsMapper the MyBatis mapper
   */
  public PaymentsRepository(PaymentsMapper paymentsMapper) {
    this.paymentsMapper = paymentsMapper;
  }

  /**
   * Stores a processed payment.
   *
   * @param payment the payment to store
   */
  public void add(PostPaymentResponse payment) {
    paymentsMapper.insert(payment);
  }

  /**
   * Finds a payment by its identifier.
   *
   * @param id the payment identifier
   * @return the payment when it exists
   */
  public Optional<PostPaymentResponse> get(UUID id) {
    return Optional.ofNullable(paymentsMapper.findById(id));
  }
}
