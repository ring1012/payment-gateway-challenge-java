package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Application service that processes and retrieves card payments.
 */
@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);

  private static final Set<String> SUPPORTED_CURRENCIES = Set.of("GBP", "USD", "EUR");

  private final PaymentsRepository paymentsRepository;
  private final BankSimulatorClient bankSimulatorClient;
  private final MeterRegistry meterRegistry;
  private final Timer processPaymentTimer;

  /**
   * Creates the payment gateway service.
   *
   * @param paymentsRepository the payment storage
   * @param bankSimulatorClient the acquiring bank client
   * @param meterRegistry the metrics registry
   */
  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      BankSimulatorClient bankSimulatorClient,
      MeterRegistry meterRegistry) {
    this.paymentsRepository = paymentsRepository;
    this.bankSimulatorClient = bankSimulatorClient;
    this.meterRegistry = meterRegistry;
    this.processPaymentTimer = Timer.builder("payment.process.duration")
        .description("Time spent processing a payment request")
        .register(meterRegistry);
  }

  /**
   * Retrieves a stored payment by its identifier.
   *
   * @param id the payment identifier
   * @return the stored payment
   * @throws EventProcessingException when no payment exists for the identifier
   */
  public PostPaymentResponse getPaymentById(UUID id) {
    LOG.debug("Requesting access to payment with ID {}", id);
    return paymentsRepository.get(id).orElseThrow(() -> new EventProcessingException("Invalid ID"));
  }

  /**
   * Validates, authorizes and stores a card payment.
   *
   * @param paymentRequest the merchant payment request
   * @return the processed payment
   * @throws InvalidPaymentRequestException when the request fails business validation
   */
  public PostPaymentResponse processPayment(PostPaymentRequest paymentRequest) {
    return processPaymentTimer.record(() -> {
      try {
        validateBusinessRules(paymentRequest);

        BankPaymentResponse bankResponse = bankSimulatorClient.authorize(paymentRequest);
        PaymentStatus status = Boolean.TRUE.equals(bankResponse.getAuthorized())
            ? PaymentStatus.AUTHORIZED
            : PaymentStatus.DECLINED;

        PostPaymentResponse payment = new PostPaymentResponse();
        payment.setId(UUID.randomUUID());
        payment.setStatus(status);
        payment.setCardNumberLastFour(extractLastFourDigits(paymentRequest.getCardNumber()));
        payment.setExpiryMonth(paymentRequest.getExpiryMonth());
        payment.setExpiryYear(paymentRequest.getExpiryYear());
        payment.setCurrency(paymentRequest.getCurrency());
        payment.setAmount(paymentRequest.getAmount());

        paymentsRepository.add(payment);
        recordOutcome(status.getValue().toLowerCase());
        LOG.info("Payment {} processed with status {} currency={} amount={}",
            payment.getId(), status, payment.getCurrency(), payment.getAmount());
        return payment;
      } catch (InvalidPaymentRequestException ex) {
        recordOutcome("rejected");
        throw ex;
      } catch (Exception ex) {
        recordOutcome("error");
        throw ex;
      }
    });
  }

  /**
   * Applies the rules that cannot be expressed with standard field annotations.
   *
   * @param paymentRequest the merchant payment request
   * @throws InvalidPaymentRequestException when the expiry date is in the past or the
   *     currency is not supported
   */
  private void validateBusinessRules(PostPaymentRequest paymentRequest) {
    Integer expiryMonth = paymentRequest.getExpiryMonth();
    Integer expiryYear = paymentRequest.getExpiryYear();
    if (expiryMonth == null || expiryYear == null
        || expiryMonth < 1 || expiryMonth > 12) {
      throw new InvalidPaymentRequestException("expiry date is invalid");
    }

    YearMonth expiryDate = YearMonth.of(expiryYear, expiryMonth);
    if (expiryDate.isBefore(YearMonth.now())) {
      throw new InvalidPaymentRequestException("card has expired");
    }

    String currency = paymentRequest.getCurrency();
    if (currency == null || !SUPPORTED_CURRENCIES.contains(currency)) {
      throw new InvalidPaymentRequestException(
          "currency must be one of GBP, USD or EUR");
    }
  }

  /**
   * Extracts the last four digits from a card number.
   *
   * @param cardNumber the full card number
   * @return the last four digits as an integer
   */
  private int extractLastFourDigits(String cardNumber) {
    return Integer.parseInt(cardNumber.substring(cardNumber.length() - 4));
  }

  private void recordOutcome(String outcome) {
    Counter.builder("payment.process.outcome")
        .description("Payment processing outcomes")
        .tag("outcome", outcome)
        .register(meterRegistry)
        .increment();
  }
}
