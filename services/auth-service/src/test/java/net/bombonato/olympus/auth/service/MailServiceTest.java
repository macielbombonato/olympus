package net.bombonato.olympus.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.security.CryptoService;

class MailServiceTest {

    @Test
    void logsTheResetLinkWhenSmtpIsNotConfigured() {
        AuthProperties props = new AuthProperties();
        props.getSmtp().setHost(" ");
        MailService mail = new MailService(props, new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY));
        Logger logger = (Logger) LoggerFactory.getLogger(MailService.class);
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String link = "http://localhost:3000/reset-password?token=abc";
            mail.send(null, "ada@example.com", "Reset your Olympus password", "body", link);
            List<String> messages = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(messages).anyMatch(message -> message.contains("subject='Reset your Olympus password'")
                    && message.contains("recipient='ada@example.com'")
                    && message.contains("link=" + link));
            assertThat(String.join("\n", messages)).doesNotContain(AuthProperties.DEV_ENCRYPTION_KEY);
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previous);
            mail.destroy();
        }
    }
}
