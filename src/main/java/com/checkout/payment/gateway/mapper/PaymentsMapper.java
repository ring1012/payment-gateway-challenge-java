package com.checkout.payment.gateway.mapper;

import com.checkout.payment.gateway.model.PostPaymentResponse;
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
   * @param payment the payment to insert
   */
  void insert(@Param("payment") PostPaymentResponse payment);

  /**
   * Finds a payment by its identifier.
   *
   * @param id the payment identifier
   * @return the payment or null when it does not exist
   */
  PostPaymentResponse findById(@Param("id") UUID id);
}
