package com.paygate.adapter.in.scheduler;

import com.paygate.application.port.in.RecoverPaymentsUseCase;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentRecoverySchedulerTest {

    private final RecoverPaymentsUseCase recovery = mock(RecoverPaymentsUseCase.class);
    private final PaymentRecoveryScheduler scheduler = new PaymentRecoveryScheduler(recovery);

    @Test
    void eachTickRunsRecovery() {
        scheduler.run();
        scheduler.run();
        verify(recovery, times(2)).recoverStuckPayments();
    }

    @Test
    void failingRunDoesNotKillTheScheduler() {
        when(recovery.recoverStuckPayments()).thenThrow(new IllegalStateException("db down"));
        assertThatCode(scheduler::run).doesNotThrowAnyException();
    }
}
