package com.paygate.adapter.in.web;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Current trace id from Micrometer Tracing (W3C/B3 compatible, propagated into Kafka headers).
 * Falls back to a random id when tracing is disabled so the API contract never breaks.
 */
@Component
public class TraceIdResolver {

    private final ObjectProvider<Tracer> tracer;

    public TraceIdResolver(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    public String currentTraceId() {
        Tracer t = tracer.getIfAvailable();
        Span span = t == null ? null : t.currentSpan();
        if (span != null && span.context().traceId() != null && !span.context().traceId().isBlank()) {
            return span.context().traceId();
        }
        return UUID.randomUUID().toString().replace("-", "");
    }
}
