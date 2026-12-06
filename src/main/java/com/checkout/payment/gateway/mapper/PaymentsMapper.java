package com.checkout.payment.gateway.mapper;

import com.checkout.payment.gateway.repository.PaymentEntity;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for the payments table.
 */
@Mapper
public interface PaymentsMapper {

  /**
   * Inserts a processed payment.
   *
   * @param payment the persistence entity to insert
   */
  void insert(@Param("payment") PaymentEntity payment);

  /**
   * Finds a payment by the merchant idempotency key.
   *
   * @param idempotencyKey the merchant request key
   * @return the payment entity or null when no payment uses the key
   */
  PaymentEntity findByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

  /**
   * Finds a payment by its identifier.
   *
   * @param id the payment identifier
   * @return the persistence entity or null when it does not exist
   */
  PaymentEntity findById(@Param("id") UUID id);

  /**
   * Changes a payment from its initial state to the bank authorization result.
   *
   * @param id the payment identifier
   * @param status the final status
   * @return the number of updated rows
   */
  int updateStatus(@Param("id") UUID id, @Param("status") String status);
}
