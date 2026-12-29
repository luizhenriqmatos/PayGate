package com.paygate.adapter.in.web;

import com.paygate.application.port.in.CreatePaymentUseCase;
import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentCommand;
import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentResult;
import com.paygate.application.port.in.GetPaymentUseCase;
import com.paygate.domain.exception.IdempotencyConflictException;
import com.paygate.domain.exception.InvalidPaymentException;
import com.paygate.domain.exception.PaymentNotFoundException;
import com.paygate.domain.model.Payment;
import com.paygate.domain.model.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentController.class)
@Import(TraceIdResolver.class)
class PaymentControllerTest {

    private static final String BODY = """
            {"paymentId":"pay_1","amount":249.90,"currency":"BRL"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean CreatePaymentUseCase createPayment;
    @MockitoBean GetPaymentUseCase getPayment;

    private static Payment payment(PaymentStatus status) {
        Instant now = Instant.parse("2026-11-06T12:00:00Z");
        return Payment.restore("pay_1", "key-1", new BigDecimal("249.90"), "BRL", "fp", "trace-abc", status,
                status == PaymentStatus.SETTLED ? "AUTH-1" : null, null, now, now, 0L);
    }

    @Test
    void newPaymentIsAccepted() throws Exception {
        when(createPayment.create(any())).thenReturn(CreatePaymentResult.accepted(payment(PaymentStatus.PROCESSING), 12L));

        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "http://localhost/api/v1/payments/pay_1"))
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.paymentId").value("pay_1"))
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andExpect(jsonPath("$.kafkaOffset").value(12))
                .andExpect(jsonPath("$.replayed").value(false))
                .andExpect(jsonPath("$.authorizationCode").doesNotExist());

        ArgumentCaptor<CreatePaymentCommand> command = ArgumentCaptor.forClass(CreatePaymentCommand.class);
        verify(createPayment).create(command.capture());
        assertThat(command.getValue().idempotencyKey()).isEqualTo("key-1");
        assertThat(command.getValue().amount()).isEqualByComparingTo("249.90");
        assertThat(command.getValue().traceId()).isNotBlank();
    }

    @Test
    void replayIsOkWithHeader() throws Exception {
        when(createPayment.create(any())).thenReturn(CreatePaymentResult.replayed(payment(PaymentStatus.SETTLED)));

        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andExpect(jsonPath("$.authorizationCode").value("AUTH-1"))
                .andExpect(jsonPath("$.replayed").value(true));
    }

    @Test
    void missingIdempotencyKeyIsBadRequest() throws Exception {
        mvc.perform(post("/api/v1/payments").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/missing-header"))
                .andExpect(jsonPath("$.detail").value("Header Idempotency-Key is required"));
        verifyNoInteractions(createPayment);
    }

    @Test
    void malformedIdempotencyKeyIsBadRequest() throws Exception {
        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "has spaces")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/validation-error"));
        verifyNoInteractions(createPayment);
    }

    @Test
    void invalidBodyListsFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":\"a b\",\"amount\":-1,\"currency\":\"REAL\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").exists())
                .andExpect(jsonPath("$.errors.currency").exists())
                .andExpect(jsonPath("$.errors.paymentId").exists());
        verifyNoInteractions(createPayment);
    }

    @Test
    void domainValidationIsUnprocessable() throws Exception {
        when(createPayment.create(any())).thenThrow(new InvalidPaymentException("currency must be an ISO-4217 code"));

        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1,\"currency\":\"ZZZ\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/invalid-payment"));
    }

    @Test
    void keyReuseIsConflict() throws Exception {
        when(createPayment.create(any())).thenThrow(new IdempotencyConflictException("reused"));

        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/idempotency-conflict"))
                .andExpect(jsonPath("$.detail").value("reused"));
    }

    @Test
    void concurrentUpdateIsConflict() throws Exception {
        when(createPayment.create(any())).thenThrow(new ObjectOptimisticLockingFailureException(Payment.class, "pay_1"));

        mvc.perform(post("/api/v1/payments").header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/concurrent-update"));
    }

    @Test
    void getReturnsCurrentState() throws Exception {
        when(getPayment.get("pay_1")).thenReturn(payment(PaymentStatus.SETTLED));

        mvc.perform(get("/api/v1/payments/pay_1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andExpect(jsonPath("$.traceId").value("trace-abc"))
                .andExpect(jsonPath("$.kafkaOffset").doesNotExist());
    }

    @Test
    void malformedReadIdsAreRejectedBeforeRepositoryLookup() throws Exception {
        for (String badId : new String[]{"x", "invalid!id", "x".repeat(65)}) {
            mvc.perform(get("/api/v1/payments/{id}", badId))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("https://paygate.dev/problems/validation-error"));
        }
        verifyNoInteractions(getPayment);
    }

    @Test
    void unknownPaymentIsNotFound() throws Exception {
        when(getPayment.get("nope")).thenThrow(new PaymentNotFoundException("nope"));

        mvc.perform(get("/api/v1/payments/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not Found"))
                .andExpect(jsonPath("$.detail").value("Payment nope not found"));
    }
}
