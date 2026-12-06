package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.exception.BankSimulatorException;
import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentResponse;
import com.checkout.payment.gateway.currency.CurrencySupport;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentEntityMapper;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.neovisionaries.i18n.CurrencyCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.YearMonth;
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

  private final PaymentsRepository paymentsRepository;
  private final BankSimulatorClient bankSimulatorClient;
  private final MeterRegistry meterRegistry;
  private final PaymentEntityMapper paymentEntityMapper;
  private final Timer processPaymentTimer;

  /**
   * Creates the payment gateway service.
   *
   * @param paymentsRepository the payment storage
   * @param bankSimulatorClient the acquiring bank client
   * @param meterRegistry the metrics registry
   * @param paymentEntityMapper the generated API/persistence model mapper
   */
  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      BankSimulatorClient bankSimulatorClient,
      MeterRegistry meterRegistry,
      PaymentEntityMapper paymentEntityMapper) {
    this.paymentsRepository = paymentsRepository;
    this.bankSimulatorClient = bankSimulatorClient;
    this.meterRegistry = meterRegistry;
    this.paymentEntityMapper = paymentEntityMapper;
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
    return paymentsRepository.get(id)
        .map(paymentEntityMapper::toResponse)
        .orElseThrow(() -> new EventProcessingException("Invalid ID"));
  }

  /**
   * Validates, authorizes and stores a card payment.
   *
   * @param paymentRequest the merchant payment request
   * @return the processed payment
   * @throws InvalidPaymentRequestException when the request fails business validation
   * @throws BankSimulatorException when the bank simulator is unavailable or fails
   */
  public PostPaymentResponse processPayment(PostPaymentRequest paymentRequest) {
    return processPaymentTimer.record(() -> {
      try {
        CurrencyCode currency = validateBusinessRules(paymentRequest);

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

        paymentsRepository.add(paymentEntityMapper.toEntity(payment));
        recordOutcome(status.getValue().toLowerCase());
        LOG.info("Payment {} processed with status {} amount={} {} ({} minor units)",
            payment.getId(), status,
            CurrencySupport.toMajorUnits(payment.getAmount(), currency).toPlainString(),
            currency.name(), payment.getAmount());
        return payment;
      } catch (InvalidPaymentRequestException ex) {
        recordOutcome("rejected");
        throw ex;
      } catch (BankSimulatorException ex) {
        recordOutcome("bank-error");
        throw ex;
      }
    });
  }

  /**
   * Applies the rules that cannot be expressed with standard field annotations.
   *
   * @param paymentRequest the merchant payment request
   * @return the resolved ISO 4217 currency
   * @throws InvalidPaymentRequestException when the expiry date is in the past or the
   *     currency is not a payable ISO 4217 currency
   */
  private CurrencyCode validateBusinessRules(PostPaymentRequest paymentRequest) {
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

    return CurrencySupport.find(paymentRequest.getCurrency())
        .orElseThrow(() -> new InvalidPaymentRequestException(
            "currency must be a valid ISO 4217 currency code"));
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
