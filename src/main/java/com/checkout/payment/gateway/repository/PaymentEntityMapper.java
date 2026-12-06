package com.checkout.payment.gateway.repository;

import com.checkout.payment.gateway.model.PostPaymentResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Declarative mapping between the generated merchant API model and the persistence entity.
 *
 * <p>MapStruct generates the implementation at build time, so the API model (which can change with
 * the OpenAPI contract) never reaches the database layer and no hand-written conversion code is
 * required. Status is mapped between the generated enum and the stored enum name automatically.
 */
@Mapper(componentModel = "spring")
public interface PaymentEntityMapper {

  /**
   * Maps an API payment model to a persistence entity.
   *
   * @param payment the API payment model
   * @return the persistence entity
   */
   @Mapping(target = "idempotencyKey", ignore = true)
   @Mapping(target = "encryptedCardNumber", ignore = true)
   PaymentEntity toEntity(PostPaymentResponse payment);

  /**
   * Maps a persistence entity to the API payment model.
   *
   * @param entity the persistence entity
   * @return the API payment model
   */
  PostPaymentResponse toResponse(PaymentEntity entity);
}
