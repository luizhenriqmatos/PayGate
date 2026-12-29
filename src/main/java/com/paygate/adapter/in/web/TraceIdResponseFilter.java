package com.paygate.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Adds {@code X-Trace-Id} to every response so a client can quote it when reporting a problem. */
@Component
class TraceIdResponseFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Trace-Id";

    private final TraceIdResolver traceIdResolver;

    TraceIdResponseFilter(TraceIdResolver traceIdResolver) {
        this.traceIdResolver = traceIdResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = traceIdResolver.currentTraceId();
        request.setAttribute(HEADER, traceId);
        response.setHeader(HEADER, traceId);
        chain.doFilter(request, response);
    }
}
