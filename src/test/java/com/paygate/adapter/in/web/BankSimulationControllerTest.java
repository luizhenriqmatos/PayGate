package com.paygate.adapter.in.web;

import com.paygate.adapter.out.bank.BankSimulation;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.time.Duration;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = BankSimulationController.class, properties = "paygate.simulation.enabled=true")
@Import(TraceIdResolver.class)
class BankSimulationControllerTest {
    @Autowired MockMvc mvc;
    @MockitoBean BankSimulation simulation;
    @MockitoBean CircuitBreakerRegistry circuitBreakers;

    @Test
    void rejectsNegativeAndExcessiveLatencyWithoutMutatingState() throws Exception {
        for (long millis : new long[]{-1L, 5001L, Long.MAX_VALUE}) {
            mvc.perform(put("/api/v1/simulation/bank")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"mode\":\"DOWN\",\"latencyMs\":" + millis + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.latencyMs").exists());
        }
        verifyNoInteractions(simulation, circuitBreakers);
    }

    @Test
    void acceptsBoundedLatencyInLocalDemo() throws Exception {
        when(simulation.update(BankSimulation.Mode.HEALTHY, Duration.ofMillis(5000)))
                .thenReturn(new BankSimulation.State(BankSimulation.Mode.HEALTHY, Duration.ofMillis(5000)));
        when(circuitBreakers.circuitBreaker("bankAdapter")).thenReturn(CircuitBreaker.ofDefaults("bankAdapter"));
        mvc.perform(put("/api/v1/simulation/bank")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"HEALTHY\",\"latencyMs\":5000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("HEALTHY"))
                .andExpect(jsonPath("$.latencyMs").value(5000));
        verify(simulation).update(BankSimulation.Mode.HEALTHY, Duration.ofMillis(5000));
    }
}
