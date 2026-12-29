package com.paygate.adapter.in.scheduler;

import com.paygate.application.port.in.RecoverPaymentsUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Inbound adapter: a clock tick drives the recovery use case. */
@Component
@ConditionalOnProperty(prefix = "paygate.recovery", name = "enabled", havingValue = "true", matchIfMissing = true)
class PaymentRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(PaymentRecoveryScheduler.class);

    private final RecoverPaymentsUseCase recovery;

    PaymentRecoveryScheduler(RecoverPaymentsUseCase recovery) {
        this.recovery = recovery;
    }

    @Scheduled(initialDelayString = "${paygate.recovery.initial-delay:15s}",
            fixedDelayString = "${paygate.recovery.fixed-delay:15s}")
    void run() {
        try {
            recovery.recoverStuckPayments();
        } catch (RuntimeException e) {
            // Never let one bad run kill the scheduler thread; the next tick tries again.
            log.error("Payment recovery run failed", e);
        }
    }
}
