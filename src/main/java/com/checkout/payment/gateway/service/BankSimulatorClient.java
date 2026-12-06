package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import java.net.SocketTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

/**
 * Client responsible for calling the acquiring bank simulator.
 */
@Component
public class BankSimulatorClient {

  private static final Logger LOG = LoggerFactory.getLogger(BankSimulatorClient.class);

  private final RestTemplate restTemplate;
  private final String bankSimulatorUrl;

  /**
   * Creates the bank simulator client.
   *
   * @param restTemplate the HTTP client used to call the simulator
   * @param bankSimulatorUrl the simulator payment endpoint
   */
  public BankSimulatorClient(RestTemplate restTemplate,
      @Value("${bank.url}") String bankSimulatorUrl) {
    this.restTemplate = restTemplate;
    this.bankSimulatorUrl = bankSimulatorUrl;
  }

  /**
   * Sends a payment authorization request to the bank simulator.
   *
   * @param paymentRequest the merchant payment request
   * @return the bank response
   * @throws BankSimulatorException when the simulator cannot be reached or returns no response
   */
  public BankPaymentResponse authorize(PostPaymentRequest paymentRequest) {
    return authorize(toBankRequest(paymentRequest));
  }

  /**
   * Sends a durable, decrypted bank request to the acquiring bank simulator.
   *
   * @param bankRequest the request restored from the outbox
   * @return the bank response
   * @throws BankSimulatorException when the simulator cannot be reached or returns no response
   */
  public BankPaymentResponse authorize(BankPaymentRequest bankRequest) {
    try {
      BankPaymentResponse bankResponse = restTemplate.postForObject(
          bankSimulatorUrl, bankRequest, BankPaymentResponse.class);
      if (bankResponse == null) {
        throw new BankSimulatorException("Bank simulator returned an empty response");
      }
      return bankResponse;
    } catch (ResourceAccessException ex) {
      if (isTimeout(ex)) {
        LOG.warn("Bank simulator timed out ({})", ex.getClass().getSimpleName());
        throw new BankSimulatorException("Bank simulator did not respond in time", ex);
      }
      LOG.warn("Bank simulator call failed ({})", ex.getClass().getSimpleName());
      throw new BankSimulatorException("Bank simulator is unavailable", ex);
    } catch (RestClientException ex) {
      LOG.warn("Bank simulator call failed ({})", ex.getClass().getSimpleName());
      throw new BankSimulatorException("Bank simulator is unavailable", ex);
    }
  }

  /**
   * Checks whether the exception chain contains a socket timeout.
   *
   * @param throwable the exception to inspect
   * @return true when a read or connect timeout occurred
   */
  private boolean isTimeout(Throwable throwable) {
    Throwable cause = throwable;
    while (cause != null) {
      if (cause instanceof SocketTimeoutException) {
        return true;
      }
      cause = cause.getCause();
    }
    return false;
  }

  /**
   * Maps the merchant request to the bank simulator request model.
   *
   * @param paymentRequest the merchant payment request
   * @return the generated bank request
   */
  public BankPaymentRequest toBankRequest(PostPaymentRequest paymentRequest) {
    BankPaymentRequest bankRequest = new BankPaymentRequest();
    bankRequest.setCardNumber(paymentRequest.getCardNumber());
    bankRequest.setExpiryDate(String.format("%02d/%d",
        paymentRequest.getExpiryMonth(), paymentRequest.getExpiryYear()));
    bankRequest.setCurrency(paymentRequest.getCurrency());
    bankRequest.setAmount(paymentRequest.getAmount());
    bankRequest.setCvv(paymentRequest.getCvv());
    return bankRequest;
  }
}
