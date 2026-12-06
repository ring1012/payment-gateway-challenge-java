package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.exception.EventProcessingException;
import com.checkout.payment.gateway.exception.InvalidPaymentRequestException;
import com.checkout.payment.gateway.bank.model.BankPaymentRequest;
import com.checkout.payment.gateway.currency.CurrencySupport;
import com.checkout.payment.gateway.model.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.PostPaymentResponse;
import com.checkout.payment.gateway.repository.PaymentEntityMapper;
import com.checkout.payment.gateway.repository.PaymentEntity;
import com.checkout.payment.gateway.repository.OutboxTask;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.neovisionaries.i18n.CurrencyCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.http.HttpServletRequest;
import java.time.YearMonth;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Application service that processes and retrieves card payments.
 */
@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);
  private static final String MOCK_OUTBOX_DELAY_HEADER = "X-Mock-Outbox-Delay";

  private final PaymentsRepository paymentsRepository;
  private final BankSimulatorClient bankSimulatorClient;
  private final MeterRegistry meterRegistry;
  private final PaymentEntityMapper paymentEntityMapper;
  private final OutboxPayloadCipher outboxPayloadCipher;
  private final PaymentOutboxProcessor paymentOutboxProcessor;
  private final HttpServletRequest httpServletRequest;
  private final Timer processPaymentTimer;

  /**
   * Creates the payment gateway service.
   *
   * @param paymentsRepository the payment storage
   * @param bankSimulatorClient the acquiring bank client
   * @param meterRegistry the metrics registry
   * @param paymentEntityMapper the generated API/persistence model mapper
   * @param outboxPayloadCipher encrypts the request retained for retry
   * @param paymentOutboxProcessor authorizes the task immediately for non-delayed requests
   * @param httpServletRequest the current merchant request, used to detect the demo delay header
   */
  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      BankSimulatorClient bankSimulatorClient,
      MeterRegistry meterRegistry,
      PaymentEntityMapper paymentEntityMapper,
      OutboxPayloadCipher outboxPayloadCipher,
      PaymentOutboxProcessor paymentOutboxProcessor,
      HttpServletRequest httpServletRequest) {
    this.paymentsRepository = paymentsRepository;
    this.bankSimulatorClient = bankSimulatorClient;
    this.meterRegistry = meterRegistry;
    this.paymentEntityMapper = paymentEntityMapper;
    this.outboxPayloadCipher = outboxPayloadCipher;
    this.paymentOutboxProcessor = paymentOutboxProcessor;
    this.httpServletRequest = httpServletRequest;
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
   * Validates and atomically records an initial payment and its bank authorization task.
   *
   * @param paymentRequest the merchant payment request
   * @param idempotencyKey the merchant key that makes request retries safe
   * @return the initial payment, or the payment previously created for this key
   * @throws InvalidPaymentRequestException when the request fails business validation
   */
  public PostPaymentResponse processPayment(PostPaymentRequest paymentRequest,
      String idempotencyKey) {
    return processPaymentTimer.record(() -> {
      CurrencyCode currency;
      try {
        currency = validateBusinessRules(paymentRequest);
        validateIdempotencyKey(idempotencyKey);
      } catch (InvalidPaymentRequestException ex) {
        recordOutcome("validation-error");
        throw ex;
      }

      var existing = paymentsRepository.getByIdempotencyKey(idempotencyKey);
      if (existing.isPresent()) {
        return paymentEntityMapper.toResponse(existing.get());
      }

      PaymentEntity entity = createInitialPayment(paymentRequest, idempotencyKey);
      BankPaymentRequest bankRequest = bankSimulatorClient.toBankRequest(paymentRequest);
      boolean delayed = isDemoDelayRequested();
      OutboxTask outboxTask = createOutboxTask(entity.getId(), bankRequest,
          outboxPayloadCipher.encrypt(paymentRequest.getCvv()), delayed);
      try {
        paymentsRepository.addWithOutbox(entity, outboxTask);
      } catch (DuplicateKeyException ex) {
        return paymentsRepository.getByIdempotencyKey(idempotencyKey)
            .map(paymentEntityMapper::toResponse)
            .orElseThrow(() -> ex);
      }

      PaymentStatus status = delayed
          ? PaymentStatus.INIT
          : paymentOutboxProcessor.processImmediately(outboxTask);
      if (status == PaymentStatus.INIT) {
        recordOutcome("init");
      }
      LOG.info("Payment {} accepted for authorization amount={} {} ({} minor units), status={}",
          entity.getId(),
          CurrencySupport.toMajorUnits(entity.getAmount(), currency).toPlainString(),
          currency.name(), entity.getAmount(), status);
      PostPaymentResponse response = paymentEntityMapper.toResponse(entity);
      response.setStatus(status);
      return response;
    });
  }

  /**
   * Persists a rejected payment when the card number alone fails its format constraints.
   *
   * @param paymentRequest the otherwise valid merchant payment request
   * @param idempotencyKey the merchant key that makes request retries safe
   * @return the rejected payment, or the payment already associated with this key
   */
  public PostPaymentResponse recordRejectedCardPayment(PostPaymentRequest paymentRequest,
      String idempotencyKey) {
    validateBusinessRules(paymentRequest);
    validateIdempotencyKey(idempotencyKey);

    var existing = paymentsRepository.getByIdempotencyKey(idempotencyKey);
    if (existing.isPresent()) {
      return paymentEntityMapper.toResponse(existing.get());
    }

    PaymentEntity rejected = createInitialPayment(paymentRequest, idempotencyKey,
        PaymentStatus.REJECTED);
    try {
      paymentsRepository.add(rejected);
    } catch (DuplicateKeyException ex) {
      return paymentsRepository.getByIdempotencyKey(idempotencyKey)
          .map(paymentEntityMapper::toResponse)
          .orElseThrow(() -> ex);
    }
    recordOutcome("rejected");
    LOG.info("Payment {} rejected because the card number format was invalid", rejected.getId());
    return paymentEntityMapper.toResponse(rejected);
  }

  /**
   * Builds a durable bank request with separately encrypted card and CVV values.
   *
   * @param paymentId the associated payment identifier
   * @param bankRequest the request mapped to the bank's contract
   * @param encryptedCvv the encrypted card verification value
   * @param delayed whether the demo header asked to defer processing
   * @return the outbox task ready for atomic persistence
   */
  private OutboxTask createOutboxTask(UUID paymentId, BankPaymentRequest bankRequest,
      String encryptedCvv, boolean delayed) {
    OutboxTask task = new OutboxTask();
    task.setPaymentId(paymentId);
    task.setEncryptedCardNumber(outboxPayloadCipher.encrypt(bankRequest.getCardNumber()));
    task.setEncryptedCvv(encryptedCvv);
    task.setExpiryDate(bankRequest.getExpiryDate());
    task.setCurrency(bankRequest.getCurrency());
    task.setAmount(bankRequest.getAmount());
    task.setAttempts(0);
    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
    task.setAvailableAt(delayed ? now.plusMinutes(1) : now);
    return task;
  }

  /**
   * Detects the console demo header that simulates a delayed bank call.
   *
   * <p>When present, the payment and outbox are still committed together, but the worker cannot
   * claim the task until one minute has elapsed, so the caller only ever sees the initial state.
   *
   * @return true when the current merchant request asks for the demo delay
   */
  private boolean isDemoDelayRequested() {
    return httpServletRequest != null
        && "true".equalsIgnoreCase(httpServletRequest.getHeader(MOCK_OUTBOX_DELAY_HEADER));
  }

  /**
   * Builds the accepted payment state with encrypted card data and a masked response value.
   *
   * @param paymentRequest the validated merchant request
   * @param idempotencyKey the unique merchant request key
   * @return a payment entity ready for transactional persistence
   */
  private PaymentEntity createInitialPayment(PostPaymentRequest paymentRequest,
      String idempotencyKey) {
    return createInitialPayment(paymentRequest, idempotencyKey, PaymentStatus.INIT);
  }

  /**
   * Creates a payment row with a masked card number and a chosen lifecycle state.
   *
   * @param paymentRequest the merchant payment request
   * @param idempotencyKey the unique merchant request key
   * @param status the initial payment state
   * @return a payment entity ready for persistence
   */
  private PaymentEntity createInitialPayment(PostPaymentRequest paymentRequest,
      String idempotencyKey, PaymentStatus status) {
    PaymentEntity entity = new PaymentEntity();
    entity.setId(UUID.randomUUID());
    entity.setStatus(status.name());
    entity.setCardNumberLastFour(extractSafeLastFourDigits(paymentRequest.getCardNumber()));
    entity.setExpiryMonth(paymentRequest.getExpiryMonth());
    entity.setExpiryYear(paymentRequest.getExpiryYear());
    entity.setCurrency(paymentRequest.getCurrency());
    entity.setAmount(paymentRequest.getAmount());
    entity.setIdempotencyKey(idempotencyKey);
    if (status != PaymentStatus.REJECTED) {
      entity.setEncryptedCardNumber(outboxPayloadCipher.encrypt(paymentRequest.getCardNumber()));
    }
    return entity;
  }

  /**
   * Ensures each payment submission has a bounded, non-empty idempotency key.
   *
   * @param idempotencyKey the merchant request header value
   * @throws InvalidPaymentRequestException when the key is missing or too long
   */
  private void validateIdempotencyKey(String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      throw new InvalidPaymentRequestException("Idempotency-Key header is required");
    }
    if (idempotencyKey.length() > 128) {
      throw new InvalidPaymentRequestException(
          "Idempotency-Key must not exceed 128 characters");
    }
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
  private int extractSafeLastFourDigits(String cardNumber) {
    if (cardNumber == null || cardNumber.length() < 4
        || !cardNumber.substring(cardNumber.length() - 4).matches("\\d{4}")) {
      return 0;
    }
    return Integer.parseInt(cardNumber.substring(cardNumber.length() - 4));
  }

  /**
   * Records a bounded payment processing outcome for operational monitoring.
   *
   * @param outcome the outcome label
   */
  private void recordOutcome(String outcome) {
    Counter.builder("payment.process.outcome")
        .description("Payment processing outcomes")
        .tag("outcome", outcome)
        .register(meterRegistry)
        .increment();
  }
}
