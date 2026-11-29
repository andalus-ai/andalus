package tech.kayys.andalus.model.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Transactional persistence contract for model usage and monetary budget
 * reservations. Implementations must provide durable, cross-process
 * idempotency and atomic updates across every scope in a reservation.
 *
 * <p>This contract deliberately does not prescribe a database or ORM.
 * A process-local map is not a production implementation.</p>
 */
public interface UsageAccountingStore {
    ReservationResult reserve(ReservationRequest request);
    ReconciliationResult reconcile(ReconciliationRequest request);
    UnpricedUsageResult recordUnpricedUsage(UnpricedUsageRequest request);
    ReleaseResult release(ReleaseRequest request);
    Optional<ReservationSnapshot> findReservation(String reservationId);

    record BudgetScope(Level level, String scopeId) {
        public BudgetScope {
            level = Objects.requireNonNull(level, "level is required");
            scopeId = requireText(scopeId, "scopeId");
        }
        public enum Level { ORGANIZATION, TENANT, PROJECT, APPLICATION, AGENT, SESSION, TASK }
    }

    record ReservationRequest(String reservationId, String invocationId, String currency,
            BigDecimal amount, List<BudgetScope> scopes, Instant createdAt) {
        public ReservationRequest {
            reservationId = requireText(reservationId, "reservationId");
            invocationId = requireText(invocationId, "invocationId");
            currency = requireCurrency(currency);
            amount = requirePositive(amount, "amount");
            scopes = Objects.requireNonNull(scopes, "scopes are required").stream()
                    .sorted(Comparator.comparing(BudgetScope::level)).toList();
            if (scopes.isEmpty()) throw new IllegalArgumentException("at least one budget scope is required");
            if (scopes.stream().distinct().count() != scopes.size()
                    || scopes.stream().map(BudgetScope::level).distinct().count() != scopes.size()) {
                throw new IllegalArgumentException("duplicate scope or hierarchy level is not allowed");
            }
            createdAt = Objects.requireNonNull(createdAt, "createdAt is required");
        }
    }

    record ReservationResult(ReservationStatus status, String reservationId, String currency,
            BigDecimal reservedAmount, Optional<String> rejectedScope) {
        public ReservationResult {
            status = Objects.requireNonNull(status, "status is required");
            reservationId = requireText(reservationId, "reservationId");
            currency = requireCurrency(currency);
            reservedAmount = requireNonNegative(reservedAmount, "reservedAmount");
            rejectedScope = Objects.requireNonNull(rejectedScope, "rejectedScope is required");
            if (status == ReservationStatus.REJECTED_BUDGET && rejectedScope.isEmpty()) {
                throw new IllegalArgumentException("budget rejection must identify the rejecting scope");
            }
        }
    }
    enum ReservationStatus { RESERVED, REPLAYED, REJECTED_BUDGET, IDEMPOTENCY_CONFLICT }

    record ReconciliationRequest(String reservationId, String eventId, String invocationId,
            ModelUsage usage, String currency, BigDecimal actualCost, Instant reconciledAt) {
        public ReconciliationRequest {
            reservationId = requireText(reservationId, "reservationId");
            eventId = requireText(eventId, "eventId");
            invocationId = requireText(invocationId, "invocationId");
            usage = Objects.requireNonNull(usage, "usage is required");
            currency = requireCurrency(currency);
            actualCost = requireNonNegative(actualCost, "actualCost");
            reconciledAt = Objects.requireNonNull(reconciledAt, "reconciledAt is required");
        }
    }
    record ReconciliationResult(ReconciliationStatus status, String reservationId, String eventId,
            BigDecimal actualCost, BigDecimal reservationOverrun) {
        public ReconciliationResult {
            status = Objects.requireNonNull(status, "status is required");
            reservationId = requireText(reservationId, "reservationId");
            eventId = requireText(eventId, "eventId");
            actualCost = requireNonNegative(actualCost, "actualCost");
            reservationOverrun = requireNonNegative(reservationOverrun, "reservationOverrun");
        }
    }
    enum ReconciliationStatus { RECONCILED, REPLAYED, RESERVATION_NOT_FOUND, IDEMPOTENCY_CONFLICT }

    record UnpricedUsageRequest(String reservationId, String eventId, String invocationId,
            ModelUsage usage, UsageCostEstimate estimate, Instant observedAt) {
        public UnpricedUsageRequest {
            reservationId = requireText(reservationId, "reservationId");
            eventId = requireText(eventId, "eventId");
            invocationId = requireText(invocationId, "invocationId");
            usage = Objects.requireNonNull(usage, "usage is required");
            estimate = Objects.requireNonNull(estimate, "estimate is required");
            if (estimate.status() == UsageCostEstimate.Status.KNOWN) {
                throw new IllegalArgumentException("unpriced usage requires an unknown/incomplete estimate");
            }
            observedAt = Objects.requireNonNull(observedAt, "observedAt is required");
        }
    }
    record UnpricedUsageResult(boolean recorded, boolean reservationHeld, String eventId) {
        public UnpricedUsageResult {
            eventId = requireText(eventId, "eventId");
            if (recorded && !reservationHeld) {
                throw new IllegalArgumentException("unpriced usage must keep its reservation held");
            }
        }
    }

    record ReleaseRequest(String reservationId, String reason, Instant releasedAt) {
        public ReleaseRequest {
            reservationId = requireText(reservationId, "reservationId");
            reason = requireText(reason, "reason");
            releasedAt = Objects.requireNonNull(releasedAt, "releasedAt is required");
        }
    }
    record ReleaseResult(boolean released, boolean replayed, String reservationId) {
        public ReleaseResult { reservationId = requireText(reservationId, "reservationId"); }
    }

    record ReservationSnapshot(String reservationId, String invocationId, String currency,
            BigDecimal originalAmount, BigDecimal remainingReserved, ReservationState state,
            List<BudgetScope> scopes) {
        public ReservationSnapshot {
            reservationId = requireText(reservationId, "reservationId");
            invocationId = requireText(invocationId, "invocationId");
            currency = requireCurrency(currency);
            originalAmount = requireNonNegative(originalAmount, "originalAmount");
            remainingReserved = requireNonNegative(remainingReserved, "remainingReserved");
            state = Objects.requireNonNull(state, "state is required");
            scopes = List.copyOf(Objects.requireNonNull(scopes, "scopes are required"));
        }
    }
    enum ReservationState { HELD, RECONCILED, RELEASED, REQUIRES_REVIEW }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
    private static String requireCurrency(String value) {
        String currency = requireText(value, "currency").toUpperCase(java.util.Locale.ROOT);
        if (!currency.matches("[A-Z]{3}")) throw new IllegalArgumentException("currency must be a three-letter ISO code");
        return currency;
    }
    private static BigDecimal requirePositive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " is required");
        if (value.signum() <= 0) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    private static BigDecimal requireNonNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " is required");
        if (value.signum() < 0) throw new IllegalArgumentException(name + " must not be negative");
        return value;
    }
}