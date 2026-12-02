package com.esolutions.massmailer.brevo;

import com.esolutions.massmailer.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BrevoWebhookControllerTest {

    private static final String TOKEN = "s3cret-webhook-token";
    private static final String BODY = """
            {"event":"delivered","email":"john@example.com","message-id":"<m@relay>"}""";

    private final BrevoDeliveryEventService events = mock(BrevoDeliveryEventService.class);

    private BrevoWebhookController controller(String token) {
        return new BrevoWebhookController(events, new ObjectMapper(), token);
    }

    @Test
    void pingReturnsOkWhenConfigured() {
        var resp = controller(TOKEN).ping();
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("status", "ok");
        assertThat(resp.getBody()).containsEntry("service", "brevo-transactional-webhook");
        assertThat(resp.getBody()).containsEntry("configured", true);
    }

    @Test
    void pingReturnsOkWhenNotConfigured() {
        var resp = controller("").ping();
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("status", "ok");
        assertThat(resp.getBody()).containsEntry("service", "brevo-transactional-webhook");
        assertThat(resp.getBody()).containsEntry("configured", false);
    }

    @Test
    void rejectsEverythingWhenTokenNotConfigured() {
        var resp = controller("").transactional("Bearer " + TOKEN, null, BODY);
        assertThat(resp.getStatusCode().value()).isEqualTo(503);
        verifyNoInteractions(events);
    }

    @Test
    void rejectsMissingOrWrongToken() {
        assertThat(controller(TOKEN).transactional(null, null, BODY).getStatusCode().value()).isEqualTo(401);
        assertThat(controller(TOKEN).transactional("Bearer nope", null, BODY).getStatusCode().value()).isEqualTo(401);
        assertThat(controller(TOKEN).transactional(null, "nope", BODY).getStatusCode().value()).isEqualTo(401);
        verifyNoInteractions(events);
    }

    @Test
    void acceptsBearerToken() {
        when(events.handle(any(JsonNode.class))).thenReturn(1);
        var resp = controller(TOKEN).transactional("Bearer " + TOKEN, null, BODY);
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getBody()).containsEntry("received", 1);
        verify(events).handle(any(JsonNode.class));
    }

    @Test
    void acceptsQueryToken() {
        var resp = controller(TOKEN).transactional(null, TOKEN, BODY);
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void rejectsInvalidJson() {
        var resp = controller(TOKEN).transactional("Bearer " + TOKEN, null, "{not json");
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        verifyNoInteractions(events);
    }

    @Test
    void mockMvcGetReturnsOk() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(TOKEN))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/webhooks/brevo/transactional"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.service").value("brevo-transactional-webhook"))
                .andExpect(jsonPath("$.configured").value(true));
    }

    @Test
    void mockMvcUnsupportedMethodReturns405() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller(TOKEN))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(put("/webhooks/brevo/transactional"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", containsString("POST")))
                .andExpect(header().string("Allow", containsString("GET")))
                .andExpect(jsonPath("$.status").value(405))
                .andExpect(jsonPath("$.error").value("Method Not Allowed"))
                .andExpect(jsonPath("$.path").value("/webhooks/brevo/transactional"));
    }
}
