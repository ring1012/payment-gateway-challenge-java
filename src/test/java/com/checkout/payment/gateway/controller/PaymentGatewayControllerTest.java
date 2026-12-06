package com.checkout.payment.gateway.controller;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentEntityMapper;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.service.BankSimulatorClient;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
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
  private PaymentEntityMapper paymentEntityMapper;

  @MockBean
  private BankSimulatorClient bankSimulatorClient;

  @Autowired
  private ObjectMapper objectMapper;

  @Autowired
  private MeterRegistry meterRegistry;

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

    paymentsRepository.add(paymentEntityMapper.toEntity(payment));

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
   * Verifies that an authorized payment is stored and returned with 201.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentIsAuthorizedThen201AndPaymentAreReturned() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    bankResponse.setAuthorizationCode("authorization-code");
    when(bankSimulatorClient.authorize(any(PostPaymentRequest.class))).thenReturn(bankResponse);

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validRequestJson()))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id").isNotEmpty())
        .andExpect(jsonPath("$.status").value("Authorized"))
        .andExpect(jsonPath("$.cardNumberLastFour").value(8877))
        .andExpect(jsonPath("$.currency").value("GBP"))
        .andExpect(jsonPath("$.amount").value(100));
  }

  /**
   * Verifies that a payment created through POST can be retrieved through GET.
   *
   * @throws Exception when the requests cannot be performed
   */
  @Test
  void whenPaymentIsCreatedThenItCanBeRetrievedById() throws Exception {
    BankPaymentResponse bankResponse = new BankPaymentResponse();
    bankResponse.setAuthorized(true);
    bankResponse.setAuthorizationCode("authorization-code");
    when(bankSimulatorClient.authorize(any(PostPaymentRequest.class))).thenReturn(bankResponse);

    MvcResult createResult = mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validRequestJson()))
        .andExpect(status().isCreated())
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
  }

  /**
   * Verifies that invalid payment details return 400 without calling the bank.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenPaymentRequestIsInvalidThen400IsReturnedAndBankIsNotCalled() throws Exception {
    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {
                  "card_number": "123",
                  "expiry_month": 12,
                  "expiry_year": 2030,
                  "currency": "GBP",
                  "amount": 100,
                  "cvv": "123"
                }
                """))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").isNotEmpty());

    verifyNoInteractions(bankSimulatorClient);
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
   * Verifies that a non-integer amount returns 400 without calling the bank.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenAmountIsNotAnIntegerThen400IsReturnedAndBankIsNotCalled() throws Exception {
    String requestBody = validRequestJson().replace("\"amount\": 100", "\"amount\": 10.5");

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(requestBody))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Invalid request body"));

    verifyNoInteractions(bankSimulatorClient);
  }

  /**
   * Verifies that a bank simulator failure returns 502.
   *
   * @throws Exception when the request cannot be performed
   */
  @Test
  void whenBankSimulatorFailsThen502IsReturned() throws Exception {
    when(bankSimulatorClient.authorize(any(PostPaymentRequest.class)))
        .thenThrow(new BankSimulatorException("Bank simulator is unavailable"));

    mvc.perform(MockMvcRequestBuilders.post("/payment")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validRequestJson()))
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.message").value("Bank simulator is unavailable"));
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
