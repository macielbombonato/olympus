package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.security.CryptoService;

class MailServiceCoverageTest {

    @Test
    void skipsSilentCasesAndLogsWhenDeliveryCannotConnect() throws Exception {
        AuthProperties props = new AuthProperties();
        props.getSmtp().setHost("");
        props.getSmtp().setFrom(" ");
        CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
        MailService mail = new MailService(props, crypto);
        Logger logger = (Logger) LoggerFactory.getLogger(MailService.class);
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Tenant quiet = new Tenant();
            quiet.setSendAuthEmail(false);
            AppUser user = new AppUser();
            user.setUsername("ada");
            user.setEmail("ada@example.com");
            mail.sendSignIn(null, user, "10.0.0.1");
            mail.sendSignIn(quiet, user, null);
            quiet.setSendAuthEmail(true);
            user.setEmail(null);
            mail.sendSignIn(quiet, user, "10.0.0.1");
            mail.send(quiet, "  ", "subject", "body", null);

            user.setEmail("ada@example.com");
            quiet.setKey("acme");
            quiet.setEmailUseTenantConfig(true);
            quiet.setSmtpHost("127.0.0.1");
            quiet.setSmtpPasswordEnc("%%%");
            mail.send(quiet, "ada@example.com", "broken-secret", "body", null);
            assertEventually(appender, "Could not decrypt SMTP password");

            quiet.setSmtpPasswordEnc(crypto.encrypt("secret"));
            quiet.setSmtpPort(1);
            quiet.setEmailFrom(" ");
            quiet.setSmtpUsername("mailer");
            quiet.setSmtpTls(true);
            mail.send(quiet, "ada@example.com", "tenant-smtp", "body", null);
            quiet.setSmtpPort(null);
            quiet.setSmtpUsername(null);
            quiet.setSmtpPasswordEnc(null);
            mail.send(quiet, "ada@example.com", "tenant-open", "body", "http://localhost/reset");

            props.getSmtp().setHost("127.0.0.1");
            props.getSmtp().setPort(1);
            props.getSmtp().setUsername("global");
            props.getSmtp().setPassword("pw");
            props.getSmtp().setFrom("from@olympus.local");
            props.getSmtp().setTls(true);
            quiet.setEmailUseTenantConfig(false);
            mail.send(quiet, "ada@example.com", "global-smtp", "body", null);
            mail.send(null, "ada@example.com", "no-link", "body", null);
            assertEventually(appender, "Failed to send email 'tenant-smtp'");
            assertEventually(appender, "Failed to send email 'global-smtp'");

            props.getSmtp().setHost(" ");
            mail.send(null, "ada@example.com", "logged-only", "body", null);
            assertEventually(appender, "subject='logged-only'");
            mail.sendSignIn(quiet, user, "10.2.2.2");
            assertEventually(appender, "subject='New sign-in to Olympus'");
        } finally {
            mail.destroy();
            logger.detachAppender(appender);
            logger.setLevel(previous);
        }
    }

    private static void assertEventually(ListAppender<ILoggingEvent> appender, String fragment) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (System.nanoTime() < deadline) {
            List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            if (messages.stream().anyMatch(message -> message.contains(fragment))) {
                assertThat(messages).anyMatch(message -> message.contains(fragment));
                return;
            }
            Thread.sleep(20);
        }
        assertThat(appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList()).anyMatch(message -> message.contains(fragment));
    }
}
