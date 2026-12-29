package com.paygate.adapter.in.web;

import com.paygate.application.port.in.CreatePaymentUseCase;
import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentCommand;
import com.paygate.application.port.in.CreatePaymentUseCase.CreatePaymentResult;
import com.paygate.application.port.in.GetPaymentUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@Validated
@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final CreatePaymentUseCase createPayment;
    private final GetPaymentUseCase getPayment;
    private final TraceIdResolver traceIdResolver;

    PaymentController(CreatePaymentUseCase createPayment, GetPaymentUseCase getPayment,
                      TraceIdResolver traceIdResolver) {
        this.createPayment = createPayment;
        this.getPayment = getPayment;
        this.traceIdResolver = traceIdResolver;
    }

    /**
     * 202 Accepted: the payment exists and processing continues asynchronously through Kafka.
     * 200 OK + {@code Idempotent-Replayed: true}: same key seen before, original answer returned.
     */
    @PostMapping
    ResponseEntity<PaymentResponse> create(
            @RequestHeader(IDEMPOTENCY_KEY)
            @Pattern(regexp = "^[A-Za-z0-9_.:-]{1,128}$", message = "must be 1-128 chars of letters, digits, _ . : -")
            String idempotencyKey,
            @Valid @RequestBody PaymentRequest request,
            UriComponentsBuilder uri) {

        CreatePaymentResult result = createPayment.create(new CreatePaymentCommand(idempotencyKey,
                request.paymentId(), request.amount(), request.currency(), traceIdResolver.currentTraceId()));

        PaymentResponse body = PaymentResponse.of(result.payment(), result.kafkaOffset(), result.replayed());
        ResponseEntity.BodyBuilder response = result.replayed()
                ? ResponseEntity.ok().header(REPLAYED_HEADER, "true")
                : ResponseEntity.status(HttpStatus.ACCEPTED);
        return response
                .location(uri.path("/api/v1/payments/{id}").buildAndExpand(result.payment().id()).toUri())
                .body(body);
    }

    @GetMapping("/{paymentId}")
    PaymentResponse get(@PathVariable
                        @Pattern(regexp = "^[A-Za-z0-9_.:-]{3,64}$", message = "must be 3-64 chars of letters, digits, _ . : -")
                        String paymentId) {
        return PaymentResponse.of(getPayment.get(paymentId));
    }
}
