package com.paygate.domain.model;

import com.paygate.domain.exception.IllegalPaymentTransitionException;
import com.paygate.domain.exception.InvalidPaymentException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Currency;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Payment aggregate. All state changes go through the methods below, so an invalid
 * transition (e.g. settling a rejected payment) is impossible regardless of which
 * adapter (HTTP, Kafka, scheduler) triggered it.
 */
public final class Payment {

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z0-9_.:-]{3,64}$");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_.:-]{1,128}$");
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.99");

    private final String id;
    private final String idempotencyKey;
    private final BigDecimal amount;
    private final String currency;
    private final String requestFingerprint;
    private final String traceId;
    private final Instant createdAt;
    private final Long version;

    private PaymentStatus status;
    private String authorizationCode;
    private String failureReason;
    private Instant updatedAt;

    private Payment(String id, String idempotencyKey, BigDecimal amount, String currency,
                    String requestFingerprint, String traceId, PaymentStatus status,
                    String authorizationCode, String failureReason,
                    Instant createdAt, Instant updatedAt, Long version) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
        this.amount = amount;
        this.currency = currency;
        this.requestFingerprint = requestFingerprint;
        this.traceId = traceId;
        this.status = status;
        this.authorizationCode = authorizationCode;
        this.failureReason = failureReason;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.version = version;
    }

    /** Creates a brand-new payment in {@link PaymentStatus#PROCESSING}. */
    public static Payment request(String id, String idempotencyKey, BigDecimal amount, String currency,
                                  String requestFingerprint, String traceId, Instant now) {
        requireIdentifier(id);
        requireIdempotencyKey(idempotencyKey);
        BigDecimal normalizedAmount = normalizeAmount(amount);
        String normalizedCurrency = normalizeCurrency(currency);
        Objects.requireNonNull(requestFingerprint, "requestFingerprint");
        Objects.requireNonNull(now, "now");
        return new Payment(id, idempotencyKey, normalizedAmount, normalizedCurrency, requestFingerprint,
                traceId, PaymentStatus.PROCESSING, null, null, now, now, null);
    }

    /** Rebuilds a payment from storage. No validation: storage only holds valid payments. */
    public static Payment restore(String id, String idempotencyKey, BigDecimal amount, String currency,
                                  String requestFingerprint, String traceId, PaymentStatus status,
                                  String authorizationCode, String failureReason,
                                  Instant createdAt, Instant updatedAt, Long version) {
        return new Payment(id, idempotencyKey, amount, currency, requestFingerprint, traceId, status,
                authorizationCode, failureReason, createdAt, updatedAt, version);
    }

    /**
     * Stable hash of what the client asked for. Two requests with the same Idempotency-Key
     * must have the same fingerprint, otherwise the key is being reused for a different payment.
     */
    public static String fingerprint(String requestedPaymentId, BigDecimal amount, String currency) {
        String canonical = String.join("|",
                requestedPaymentId == null ? "-" : requestedPaymentId,
                normalizeAmount(amount).toPlainString(),
                normalizeCurrency(currency));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    public void authorize(String code, Instant now) {
        requireStatus(PaymentStatus.PROCESSING, "authorize");
        this.status = PaymentStatus.AUTHORIZED;
        this.authorizationCode = code;
        this.failureReason = null;
        this.updatedAt = now;
    }

    public void reject(String reason, Instant now) {
        requireStatus(PaymentStatus.PROCESSING, "reject");
        this.status = PaymentStatus.REJECTED;
        this.failureReason = reason;
        this.updatedAt = now;
    }

    /** Bank unavailable or circuit open: park the payment so the recovery job can retry it. */
    public void markPendingRetry(String reason, Instant now) {
        requireStatus(PaymentStatus.PROCESSING, "mark pending retry");
        this.status = PaymentStatus.PENDING_RETRY;
        this.failureReason = reason;
        this.updatedAt = now;
    }

    /** Moves a parked payment back to processing before a new authorization attempt. */
    public void requeue(Instant now) {
        requireStatus(PaymentStatus.PENDING_RETRY, "requeue");
        this.status = PaymentStatus.PROCESSING;
        this.updatedAt = now;
    }

    public void settle(Instant now) {
        requireStatus(PaymentStatus.AUTHORIZED, "settle");
        this.status = PaymentStatus.SETTLED;
        this.failureReason = null;
        this.updatedAt = now;
    }

    /** Settlement could not run now; the payment stays AUTHORIZED and the reason is recorded. */
    public void deferSettlement(String reason, Instant now) {
        requireStatus(PaymentStatus.AUTHORIZED, "defer settlement");
        this.failureReason = reason;
        this.updatedAt = now;
    }

    /** Records that the recovery job re-emitted an event for this payment. */
    public void touch(Instant now) {
        this.updatedAt = now;
    }

    public boolean isAwaitingAuthorization() {
        return status == PaymentStatus.PROCESSING;
    }

    public boolean isAwaitingSettlement() {
        return status == PaymentStatus.AUTHORIZED;
    }

    public boolean matchesRequest(String fingerprint) {
        return requestFingerprint.equals(fingerprint);
    }

    private void requireStatus(PaymentStatus expected, String action) {
        if (status != expected) {
            throw new IllegalPaymentTransitionException(id, status, action);
        }
    }

    private static void requireIdentifier(String id) {
        if (id == null || !IDENTIFIER.matcher(id).matches()) {
            throw new InvalidPaymentException("paymentId must match " + IDENTIFIER.pattern());
        }
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new InvalidPaymentException("Idempotency-Key must match " + IDEMPOTENCY_KEY.pattern());
        }
    }

    private static BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidPaymentException("amount must be greater than zero");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidPaymentException("amount must have at most 2 decimal places");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new InvalidPaymentException("amount is too large");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            throw new InvalidPaymentException("currency is required");
        }
        String upper = currency.trim().toUpperCase();
        try {
            return Currency.getInstance(upper).getCurrencyCode();
        } catch (IllegalArgumentException e) {
            throw new InvalidPaymentException("currency must be an ISO-4217 code, got " + currency);
        }
    }

    public String id() { return id; }
    public String idempotencyKey() { return idempotencyKey; }
    public BigDecimal amount() { return amount; }
    public String currency() { return currency; }
    public String requestFingerprint() { return requestFingerprint; }
    public String traceId() { return traceId; }
    public PaymentStatus status() { return status; }
    public String authorizationCode() { return authorizationCode; }
    public String failureReason() { return failureReason; }
    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }
    public Long version() { return version; }
}
