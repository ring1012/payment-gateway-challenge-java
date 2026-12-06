package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.checkout.payment.gateway.repository.PaymentEntity;
import com.checkout.payment.gateway.repository.PaymentEntityMapper;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.repository.OutboxTask;
import com.checkout.payment.gateway.service.BankSimulatorClient;
import com.checkout.payment.gateway.service.PaymentOutboxProcessor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.YearMonth;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * HTTP contract tests for the payment gateway controller.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentGatewayControllerTest {

  @Autowired
  private MockMvc mvc;

  @Autowired
  private PaymentsRepository paymentsRepository;

  @Autowired
  private JdbcTemplate jdbcTemplate;

  @Autowired
  private PaymentOutboxProcessor paymentOutboxProcessor;

  @Autowired
  private PaymentEntityMapper paymentEntityMapper;

  @MockBean
  private BankSimulatorClient bankSimulatorClient;

  @Autowired
  private ObjectMapper objectMapper;

  @Autowired
  private MeterRegistry meterRegistry;

  /**
   * Removes persisted rows so each HTTP scenario starts with an empty database.
   */
  @BeforeEach
  void clearPayments() {
    jdbcTemplate.update("DELETE FROM payment_outbox");
    jdbcTemplate.update("DELETE FROM payments");
    when(bankSimulatorClient.toBankRequest(any(PostPaymentRequest.class))).thenCallRealMethod();
  }

  /**
   * Verifies that an existing payment is returned by its identifier.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentWithIdExistThenCorrectPaymentIsReturned() throws Exception {
    PostPaymentResponse payment = new PostPaymentResponse();
    payment.setId(UUID.randomUUID());
    payment.setAmount(10);
    payment.setCurrency("USD");
    payment.setStatus(PaymentStatus.AUTHORIZED);
    payment.setExpiryMonth(12);
    payment.setExpiryYear(2024);
    payment.setCardNumberLastFour(4321);

    PaymentEntity entity = paymentEntityMapper.toEntity(payment);
    entity.setIdempotencyKey("seed-" + payment.getId());
    entity.setEncryptedCardNumber("encrypted-seed-card");
    paymentsRepository.add(entity);

    mvc.perform(MockMvcRequestBuilders.get("/payment/" + payment.getId()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(payment.getId().toString()))
        .andExpect(jsonPath("$.status").value(payment.getStatus().getValue()))
        .andExpect(jsonPath("$.cardNumberLastFour").value(payment.getCardNumberLastFour()))
        .andExpect(jsonPath("$.expiryMonth").value(payment.getExpiryMonth()))
        .andExpect(jsonPath("$.expiryYear").value(payment.getExpiryYear()))
        .andExpect(jsonPath("$.currency").value(payment.getCurrency()))
        .andExpect(jsonPath("$.amount").value(payment.getAmount()))
        .andExpect(jsonPath("$.cardNumber").doesNotExist())
        .andExpect(jsonPath("$.cvv").doesNotExist());
  }

  /**
   * Verifies that an unknown payment identifier returns 404.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentWithIdDoesNotExistThen404IsReturned() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/payment/" + UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Page not found"));
  }

  /**
   * Verifies that an identifier which is not a UUID returns 400.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentIdIsNotAValidUuidThen400IsReturned() throws Exception {
    mvc.perform(MockMvcRequestBuilders.get("/payment/not-a-uuid"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid payment id"));
  }

  /**
   * Verifies that a valid payment is authorized synchronously and returned with its final state.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentIsSubmittedThen201AndAuthorizedPaymentAreReturned() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    bankResponse.setAuthorizationCode("authorization-code");
    doReturn(bankResponse).when(bankSimulatorClient).authorize(any(BankPaymentRequest.class));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNotEmpty())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.cardNumberLastFour").value(8877))
        .andExpect(jsonPath("$.currency").value("GBP"))
        .andExpect(jsonPath("$.amount").value(100));
    String encryptedCard = jdbcTemplate.queryForObject(
        "SELECT encrypted_card_number FROM payment_outbox", String.class);
    String encryptedCvv = jdbcTemplate.queryForObject(
        "SELECT encrypted_cvv FROM payment_outbox", String.class);
    String paymentCard = jdbcTemplate.queryForObject(
        "SELECT encrypted_card_number FROM payments", String.class);
    assertThat(encryptedCard).isEmpty();
    assertThat(encryptedCvv).isEmpty();
    assertThat(paymentCard).doesNotContain("2222405343248877");
    verify(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
  }

  /**
   * Verifies that an authorized payment can be retrieved by its identifier.
   *
   * @throws Exception when the requests cannot be performed
   */
  @Test
  void whenPaymentIsCreatedThenItCanBeRetrievedById() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    bankResponse.setAuthorizationCode("authorization-code");
    doReturn(bankResponse).when(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
    MvcResult createResult = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andReturn();

    String id = objectMapper.readTree(createResult.getResponse().getContentAsString())
        .get("id").asText();

    mvc.perform(MockMvcRequestBuilders.get("/payment/" + id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(id))
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.cardNumberLastFour").value(8877))
        .andExpect(jsonPath("$.currency").value("GBP"))
        .andExpect(jsonPath("$.amount").value(100));
    assertThat(jdbcTemplate.queryForObject(
        "SELECT status FROM payment_outbox", String.class)).isEqualTo("COMPLETED");
    assertThat(jdbcTemplate.queryForObject(
        "SELECT encrypted_card_number FROM payment_outbox", String.class)).isEmpty();
    assertThat(jdbcTemplate.queryForObject(
        "SELECT encrypted_cvv FROM payment_outbox", String.class)).isEmpty();
  }

  /**
   * Verifies that invalid payment details return 400 without calling the bank.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenOnlyCardNumberIsInvalidThenRejectedPaymentIsStoredAndReturned() throws Exception {
    String idempotencyKey = UUID.randomUUID().toString();
    String invalidCardRequest = validRequestJson().replace(
        "\"card_number\": \"2222405343248877\"", "\"card_number\": \"123\"");
    MvcResult firstResponse = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", idempotencyKey)
            .content(invalidCardRequest))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").isNotEmpty())
        .andExpect(jsonPath("$.id").isNotEmpty())
        .andExpect(jsonPath("$.status").value("Rejected"))
        .andReturn();
    String firstId = objectMapper.readTree(firstResponse.getResponse().getContentAsString())
        .get("id").asText();

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", idempotencyKey)
            .content(invalidCardRequest))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.id").value(firstId))
        .andExpect(jsonPath("$.status").value("Rejected"));

    verifyNoInteractions(bankSimulatorClient);
    assertThat(jdbcTemplate.queryForObject(
        "SELECT status FROM payments", String.class)).isEqualTo("REJECTED");
    assertThat(jdbcTemplate.queryForObject(
        "SELECT encrypted_card_number FROM payments", String.class)).isNull();
    assertThat(jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM payment_outbox", Integer.class)).isZero();
    assertNotNull(meterRegistry.find("payment.api.requests")
        .tags("method", "POST", "path", "/payment", "status", "400", "outcome", "error")
        .counter());
    Timer duration = meterRegistry.find("payment.api.request.duration")
        .tags("method", "POST", "path", "/payment", "status", "400", "outcome", "error")
        .timer();
    assertNotNull(duration);
    assertTrue(duration.takeSnapshot().histogramCounts().length > 0,
        "API latency must be published as a histogram for the p95 dashboard panel");
  }

  /**
   * Verifies the console demo defers the bank call until the outbox worker claims the task.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void whenDemoDelayHeaderIsSetThenOutboxCallsBankAfterItsDelay() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    bankResponse.setAuthorizationCode("authorization-code");
    doReturn(bankResponse).when(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
    LocalDateTime beforeRequest = LocalDateTime.now(ZoneOffset.UTC);

    MvcResult result = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .header("X-Mock-Outbox-Delay", "true")
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Init"))
        .andReturn();

    String id = objectMapper.readTree(result.getResponse().getContentAsString())
        .get("id").asText();
    LocalDateTime availableAt = jdbcTemplate.queryForObject(
        "SELECT available_at FROM payment_outbox", LocalDateTime.class);
    assertThat(availableAt).isAfter(beforeRequest.plusSeconds(55));
    verify(bankSimulatorClient, never()).authorize(any(BankPaymentRequest.class));

    jdbcTemplate.update("UPDATE payment_outbox SET available_at = ? WHERE payment_id = ?",
        LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), id);
    paymentOutboxProcessor.poll();

    verify(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
    mvc.perform(MockMvcRequestBuilders.get("/payment/" + id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("Authorized"));
  }

  /**
   * Verifies non-card validation failures remain unpersisted.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void whenCvvIsInvalidThenNoPaymentIsStored() throws Exception {
    String invalidCvv = validRequestJson().replace("\"cvv\": \"123\"", "\"cvv\": \"12\"");

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(invalidCvv))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").doesNotExist());

    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class))
        .isZero();
    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_outbox", Integer.class))
        .isZero();
    verifyNoInteractions(bankSimulatorClient);
  }

  /**
   * Verifies that a non-integer amount returns 400 without calling the bank.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenAmountIsNotAnIntegerThen400IsReturnedAndBankIsNotCalled() throws Exception {
    String requestBody = validRequestJson().replace("\"amount\": 100", "\"amount\": 10.5");

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid request body"));

    verifyNoInteractions(bankSimulatorClient);
  }

  /**
   * Verifies that an unavailable bank leaves a durable payment queued for retry.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenBankSimulatorFailsThenPaymentRemainsQueuedForRetry() throws Exception {
    doThrow(new BankSimulatorException("Bank simulator is unavailable"))
        .when(bankSimulatorClient).authorize(any(BankPaymentRequest.class));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("Init"));
    verify(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
    paymentOutboxProcessor.poll();

    assertThat(jdbcTemplate.queryForObject(
        "SELECT status FROM payment_outbox", String.class)).isEqualTo("PENDING");
    assertThat(jdbcTemplate.queryForObject(
        "SELECT status FROM payments", String.class)).isEqualTo("INIT");
  }

  /**
   * Verifies that reusing a request key returns the original payment and outbox task.
   *
   * @throws Exception when a request cannot be performed
   */
  @Test
  void whenIdempotencyKeyIsReusedThenOnlyOnePaymentAndTaskExist() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    doReturn(bankResponse).when(bankSimulatorClient).authorize(any(BankPaymentRequest.class));
    String idempotencyKey = UUID.randomUUID().toString();
    String firstResponse = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", idempotencyKey)
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();

    String repeatedResponse = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", idempotencyKey)
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString();

    assertThat(objectMapper.readTree(repeatedResponse).get("id").asText())
        .isEqualTo(objectMapper.readTree(firstResponse).get("id").asText());
    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class))
        .isEqualTo(1);
    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_outbox", Integer.class))
        .isEqualTo(1);
  }

  /**
   * Verifies that a request without the required idempotency header is rejected.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenIdempotencyKeyIsMissingThen400IsReturnedWithoutPersistence() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validRequestJson()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Idempotency-Key header is required"));

    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class))
        .isEqualTo(0);
  }

  /**
   * Verifies that an outbox insert failure rolls back the payment insert in the same transaction.
   */
  @Test
  void whenOutboxInsertFailsThenPaymentInsertIsRolledBack() {
    PaymentEntity payment = new PaymentEntity();
    payment.setId(UUID.randomUUID());
    payment.setStatus("INIT");
    payment.setCardNumberLastFour(8877);
    payment.setExpiryMonth(12);
    payment.setExpiryYear(2030);
    payment.setCurrency("GBP");
    payment.setAmount(100);
    payment.setIdempotencyKey(UUID.randomUUID().toString());
    payment.setEncryptedCardNumber("encrypted-card");

    OutboxTask outboxTask = new OutboxTask();
    outboxTask.setPaymentId(payment.getId());
    outboxTask.setEncryptedCardNumber("encrypted-card");
    outboxTask.setExpiryDate("12/2030");
    outboxTask.setCurrency("GBP");
    outboxTask.setAmount(100);

    assertThatThrownBy(() -> paymentsRepository.addWithOutbox(payment, outboxTask))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payments", Integer.class))
        .isZero();
    assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM payment_outbox", Integer.class))
        .isZero();
  }

  /**
   * Builds a valid payment request JSON body with a future expiry date.
   *
   * @return the request body
   */
  private String validRequestJson() {
    YearMonth expiryDate = YearMonth.now().plusYears(1);
    return """
        {
          "card_number": "2222405343248877",
          "expiry_month": %d,
          "expiry_year": %d,
          "currency": "GBP",
          "amount": 100,
          "cvv": "123"
        }
        """.formatted(expiryDate.getMonthValue(), expiryDate.getYear());
  }
}
