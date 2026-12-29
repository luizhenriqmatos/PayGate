package com.paygate.adapter.out.messaging;

import com.paygate.application.port.out.PaymentEventPublisher;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxTest {
    @Test
    void failedTransactionForOneRowDoesNotStopOtherEligibleRows() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        PaymentEventCodec codec = mock(PaymentEventCodec.class);
        PaymentEventPublisher broker = mock(PaymentEventPublisher.class);
        when(db.queryForList(anyString(), eq(String.class))).thenReturn(List.of("failed", "healthy"));
        when(tx.execute(any()))
                .thenThrow(new TransientDataAccessResourceException("simulated transaction failure"))
                .thenReturn(7L);

        Outbox outbox = new Outbox(db, tx, codec, broker);
        assertThatCode(outbox::drain).doesNotThrowAnyException();
        verify(tx, times(2)).execute(any());
        // The transaction mock has not executed any write or broker call.
        // A failed transaction must not fabricate a broker acknowledgement.
        verifyNoInteractions(codec, broker);
    }
}
