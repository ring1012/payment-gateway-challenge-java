package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

/**
 * Unit tests for the acquiring bank client.
 */
@ExtendWith(MockitoExtension.class)
class BankSimulatorClientTest {

  private static final String BANK_URL = "http://localhost:8080/payments";

  @Mock
  private RestTemplate restTemplate;

  /**
   * Verifies that the card details are mapped to the bank request format.
   */
  @Test
  void authorize_mapsPaymentRequestToBankRequest() {
    BankPaymentResponse expectedResponse = new BankPaymentResponse();
    expectedResponse.setAuthorized(true);
    expectedResponse.setAuthorizationCode("authorization-code");
    when(restTemplate.postForObject(anyString(), any(BankPaymentRequest.class),
        eq(BankPaymentResponse.class))).thenReturn(expectedResponse);

    BankSimulatorClient client = new BankSimulatorClient(restTemplate, BANK_URL);
    BankPaymentResponse actualResponse = client.authorize(validRequest());

    assertThat(actualResponse).isSameAs(expectedResponse);

    ArgumentCaptor<BankPaymentRequest> requestCaptor =
        ArgumentCaptor.forClass(BankPaymentRequest.class);
    verify(restTemplate).postForObject(eq(BANK_URL), requestCaptor.capture(),
        eq(BankPaymentResponse.class));
    BankPaymentRequest bankRequest = requestCaptor.getValue();
    assertThat(bankRequest.getCardNumber()).isEqualTo("2222405343248877");
    assertThat(bankRequest.getExpiryDate()).isEqualTo("04/2030");
    assertThat(bankRequest.getCurrency()).isEqualTo("GBP");
    assertThat(bankRequest.getAmount()).isEqualTo(100);
    assertThat(bankRequest.getCvv()).isEqualTo("123");
  }

  /**
   * Verifies that HTTP failures are translated into a bank simulator exception.
   */
  @Test
  void authorize_whenRestTemplateFails_throwsBankSimulatorException() {
    when(restTemplate.postForObject(anyString(), any(BankPaymentRequest.class),
        eq(BankPaymentResponse.class))).thenThrow(new ResourceAccessException("timeout"));

    BankSimulatorClient client = new BankSimulatorClient(restTemplate, BANK_URL);

    assertThatThrownBy(() -> client.authorize(validRequest()))
        .isInstanceOf(BankSimulatorException.class)
        .hasMessage("Bank simulator is unavailable");
  }

  /**
   * Verifies that a read timeout is reported as a bank that did not respond.
   */
  @Test
  void authorize_whenRequestTimesOut_throwsBankSimulatorException() {
    when(restTemplate.postForObject(anyString(), any(BankPaymentRequest.class),
        eq(BankPaymentResponse.class))).thenThrow(
            new ResourceAccessException("Read timed out",
                new SocketTimeoutException("Read timed out")));

    BankSimulatorClient client = new BankSimulatorClient(restTemplate, BANK_URL);

    assertThatThrownBy(() -> client.authorize(validRequest()))
        .isInstanceOf(BankSimulatorException.class)
        .hasMessage("Bank simulator did not respond in time");
  }

  /**
   * Creates a valid payment request.
   *
   * @return a valid payment request
   */
  private PostPaymentRequest validRequest() {
    PostPaymentRequest request = new PostPaymentRequest();
    request.setCardNumber("2222405343248877");
    request.setExpiryMonth(4);
    request.setExpiryYear(2030);
    request.setCurrency("GBP");
    request.setAmount(100);
    request.setCvv("123");
    return request;
  }
}
