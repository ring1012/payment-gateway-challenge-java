package com.checkout.payment.gateway.mapper;

import com.checkout.payment.gateway.repository.OutboxTask;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for durable payment authorization work.
 */
@Mapper
public interface OutboxMapper {

  /**
   * Creates the pending outbox task for a newly persisted payment.
   *
   * @param paymentId the payment identifier
   * @param task the authorization request fields with encrypted card data
   * @param now the initial availability and audit time
   */
  void insert(@Param("task") OutboxTask task, @Param("now") LocalDateTime now);

  /**
   * Finds due pending tasks and tasks whose processing lease has expired.
   *
   * @param now the current UTC time
   * @param limit the maximum number of candidates to return
   * @return candidate tasks; each must still be claimed before execution
   */
  List<OutboxTask> findClaimable(@Param("now") LocalDateTime now, @Param("limit") int limit);

  /**
   * Atomically leases a pending or lease-expired task to one worker.
   *
   * @param paymentId the payment identifier
   * @param now the current UTC time
   * @param leaseUntil the lease expiration time
   * @param leaseToken the unique ownership token
   * @return the number of rows claimed
   */
  int claim(@Param("paymentId") UUID paymentId, @Param("now") LocalDateTime now,
      @Param("leaseUntil") LocalDateTime leaseUntil, @Param("leaseToken") UUID leaseToken);

  /**
   * Marks a task complete only when the worker still owns its lease.
   *
   * @param paymentId the payment identifier
   * @param leaseToken the worker ownership token
   * @param now the completion time
   * @return the number of rows completed
   */
  int complete(@Param("paymentId") UUID paymentId, @Param("leaseToken") UUID leaseToken,
      @Param("now") LocalDateTime now);

  /**
   * Returns a failed bank request to the pending state after its retry delay.
   *
   * @param paymentId the payment identifier
   * @param leaseToken the worker ownership token
   * @param availableAt the next eligible processing time
   * @param now the current UTC time
   * @return the number of rows rescheduled
   */
  int reschedule(@Param("paymentId") UUID paymentId, @Param("leaseToken") UUID leaseToken,
      @Param("availableAt") LocalDateTime availableAt, @Param("now") LocalDateTime now);
}
