package com.paygate.adapter.out.bank;

import com.paygate.domain.model.BankDecision;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stand-in for a real acquirer/bank HTTP client. Rules:
 * <ul>
 *   <li>mode DOWN: every call throws {@link BankUnavailableException};</li>
 *   <li>amount above the approval limit: declined with {@code LIMIT_EXCEEDED};</li>
 *   <li>otherwise approved with a random authorization code.</li>
 * </ul>
 */
@Component
public class SimulatedBankClient {

    private final BankLedger ledger;
    private final java.util.concurrent.atomic.AtomicBoolean dropReply = new java.util.concurrent.atomic.AtomicBoolean();

    public void loseNextApproval() {
        dropReply.set(true);
    }

    private final BankSimulation simulation;
    private final BigDecimal approvalLimit;

    SimulatedBankClient(BankSimulation simulation, BankSimulationProperties properties) {
        this(simulation, properties, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SimulatedBankClient(BankSimulation simulation, BankSimulationProperties properties, BankLedger ledger) {
        this.ledger = ledger;
        this.simulation = simulation;
        this.approvalLimit = properties.approvalLimit();
    }

    public BankDecision authorize(String paymentId, BigDecimal amount, String currency) {
        simulateNetwork();
        BankDecision proposed = amount.compareTo(approvalLimit) > 0
                ? BankDecision.declined("LIMIT_EXCEEDED")
                : BankDecision.approved("AUTH-%06d".formatted(ThreadLocalRandom.current().nextInt(1_000_000)));
        BankDecision result = ledger == null ? proposed : ledger.reconcile(paymentId, "AUTHORIZE",
                amount.stripTrailingZeros().toPlainString() + "|" + currency, proposed);
        if (result.outcome() == BankDecision.Outcome.APPROVED && dropReply.getAndSet(false)) {
            throw new BankUnavailableException("Approval recorded but reply lost");
        }
        return result;
    }

    public BankDecision settle(String paymentId, String authorizationCode) {
        simulateNetwork();
        BankDecision decision = BankDecision.approved(authorizationCode);
        return ledger == null ? decision : ledger.reconcile(paymentId, "SETTLE", authorizationCode, decision);
    }

    private void simulateNetwork() {
        BankSimulation.State state = simulation.current();
        sleep(state.latency());
        if (state.mode() == BankSimulation.Mode.DOWN) {
            throw new BankUnavailableException("Simulated bank is DOWN");
        }
    }

    private static void sleep(Duration latency) {
        if (latency.isZero() || latency.isNegative()) {
            return;
        }
        try {
            Thread.sleep(latency);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BankUnavailableException("Interrupted while calling the bank");
        }
    }
}
