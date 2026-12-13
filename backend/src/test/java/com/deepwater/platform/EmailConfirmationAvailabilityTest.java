package com.deepwater.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class EmailConfirmationAvailabilityTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final VerificationMailer mailer = mock(VerificationMailer.class);
    private final EmailSender sender = mock(EmailSender.class);
    private final EmailVerificationService service = new EmailVerificationService(db, mailer, sender);

    @Test
    void deliveryAvailableMirrorsTheSender() {
        when(sender.isConfigured()).thenReturn(false);
        assertThat(service.deliveryAvailable()).isFalse();
        when(sender.isConfigured()).thenReturn(true);
        assertThat(service.deliveryAvailable()).isTrue();
    }

    @Test
    void resendWithoutMailIsRefusedAndCreatesNoLink() {
        when(sender.isConfigured()).thenReturn(false);
        assertThatThrownBy(() -> service.resend("account-1"))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).isEqualTo("Email confirmation is not switched on yet.");
                });
        verifyNoInteractions(db, mailer);
    }
}
