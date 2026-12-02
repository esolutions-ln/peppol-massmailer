package com.esolutions.massmailer.service;

import com.esolutions.massmailer.brevo.BrevoEmailClient;
import com.esolutions.massmailer.brevo.BrevoEmailClient.BrevoApiException;
import com.esolutions.massmailer.brevo.BrevoSenderResolver;
import com.esolutions.massmailer.config.MailerProperties;
import com.esolutions.massmailer.customer.service.ContactService;
import com.esolutions.massmailer.model.DeliveryResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.retry.support.RetryTemplate;

import java.io.IOException;
import java.util.concurrent.Semaphore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins that {@code sendWithFallback} retries transient Brevo failures. It calls
 * {@code send} on {@code this}, so a proxy-based {@code @Retryable} would never fire.
 */
class SmtpSendServiceRetryTest {

    private BrevoEmailClient brevo;
    private SmtpSendService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        brevo = mock(BrevoEmailClient.class);
        var resolver = mock(BrevoSenderResolver.class);
        when(resolver.resolve(any(), any(), any()))
                .thenReturn(new BrevoSenderResolver.Sender("from@org.test", "Org", null));
        ObjectProvider<BrevoEmailClient> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(brevo);
        var props = new MailerProperties("noreply@x.test", "X", 10, 10, 3, 1L, false, "", 0L,
                new MailerProperties.Brevo(true, "key", null, 5));

        service = new SmtpSendService(mock(JavaMailSender.class), props, new Semaphore(5),
                resolver, provider, mock(ContactService.class));
        service.setRetryTemplate(RetryTemplate.builder()
                .maxAttempts(3).fixedBackoff(1).retryOn(jakarta.mail.MessagingException.class).build());
    }

    private DeliveryResult sendWithFallback() {
        return service.sendWithFallback("to@x.test", "To", "Subj", "<p>hi</p>", "INV-1",
                null, null, "ACC1", null);
    }

    @Test
    void transient5xxIsRetriedThroughSendWithFallback() throws Exception {
        when(brevo.sendTransactional(any()))
                .thenThrow(new BrevoApiException(503, "unavailable"))
                .thenReturn("msg-1");

        var result = sendWithFallback();

        assertThat(result).isInstanceOf(DeliveryResult.Delivered.class);
        verify(brevo, times(2)).sendTransactional(any());
    }

    @Test
    void persistentFailureStopsAfterThreeAttempts() throws Exception {
        when(brevo.sendTransactional(any())).thenThrow(new BrevoApiException(429, "rate limited"));

        var result = sendWithFallback();

        assertThat(result).isInstanceOf(DeliveryResult.Failed.class);
        verify(brevo, times(3)).sendTransactional(any());
    }

    @Test
    void ioErrorIsAlsoRetried() throws Exception {
        when(brevo.sendTransactional(any()))
                .thenThrow(new IOException("connection reset"))
                .thenReturn("msg-2");

        assertThat(sendWithFallback()).isInstanceOf(DeliveryResult.Delivered.class);
        verify(brevo, times(2)).sendTransactional(any());
    }
}
