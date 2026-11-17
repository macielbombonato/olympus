package net.bombonato.olympus.auth.service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.mail.internet.MimeMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.security.CryptoService;
import net.bombonato.olympus.auth.support.Texts;

/**
 * Sends mail through the tenant SMTP server when configured, otherwise the global SMTP_* settings.
 * When no host is available the subject, recipient and link are logged instead of sent.
 */
@Service
public class MailService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final AuthProperties props;
    private final CryptoService crypto;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public MailService(AuthProperties props, CryptoService crypto) {
        this.props = props;
        this.crypto = crypto;
    }

    public void sendSignIn(Tenant tenant, AppUser user, String ip) {
        if (tenant == null || !tenant.isSendAuthEmail() || user.getEmail() == null) {
            return;
        }
        String body = "A new sign-in to your Olympus account was detected.\n\n"
                + "Account: " + user.getUsername() + "\n"
                + "IP: " + (ip == null ? "unknown" : ip) + "\n"
                + "Tenant: " + tenant.getKey() + "\n\n"
                + "If this was not you, reset your password.";
        send(tenant, user.getEmail(), "New sign-in to Olympus", body, null);
    }

    public void send(Tenant tenant, String recipient, String subject, String body, String link) {
        if (Texts.blank(recipient)) {
            return;
        }
        Endpoint endpoint = select(tenant, link, recipient, subject);
        if (endpoint == null) {
            return;
        }
        executor.execute(() -> {
            try {
                deliver(endpoint, recipient, subject, body);
            } catch (Exception ex) {
                log.warn("Failed to send email '{}' to {}: {}", subject, recipient, ex.getMessage());
            }
        });
    }

    private Endpoint select(Tenant tenant, String link, String recipient, String subject) {
        if (tenant != null && tenant.isEmailUseTenantConfig() && !Texts.blank(tenant.getSmtpHost())) {
            String password = tenant.getSmtpPasswordEnc();
            if (!Texts.blank(password)) {
                try {
                    password = crypto.decrypt(password);
                } catch (RuntimeException ex) {
                    log.warn("Could not decrypt SMTP password for tenant {}", tenant.getKey());
                    password = null;
                    return globalOrLog(link, recipient, subject);
                }
            }
            int port = tenant.getSmtpPort() == null ? 587 : tenant.getSmtpPort();
            String from = Texts.blank(tenant.getEmailFrom()) ? props.getSmtp().getFrom() : tenant.getEmailFrom();
            return new Endpoint(tenant.getSmtpHost(), port, tenant.getSmtpUsername(), password, from, tenant.isSmtpTls());
        }
        return globalOrLog(link, recipient, subject);
    }

    private Endpoint globalOrLog(String link, String recipient, String subject) {
        AuthProperties.Smtp smtp = props.getSmtp();
        if (smtp == null || Texts.blank(smtp.getHost())) {
            if (link == null) {
                log.info("SMTP not configured; email not sent. subject='{}' recipient='{}'", subject, recipient);
            } else {
                log.info("SMTP not configured; email not sent. subject='{}' recipient='{}' link={}", subject, recipient, link);
            }
            return null;
        }
        return new Endpoint(smtp.getHost(), smtp.getPort(), smtp.getUsername(), smtp.getPassword(), smtp.getFrom(), smtp.isTls());
    }

    private static void deliver(Endpoint endpoint, String recipient, String subject, String body) throws Exception {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(endpoint.host());
        sender.setPort(endpoint.port());
        if (!Texts.blank(endpoint.username())) {
            sender.setUsername(endpoint.username());
        }
        if (!Texts.blank(endpoint.password())) {
            sender.setPassword(endpoint.password());
        }
        var properties = sender.getJavaMailProperties();
        properties.put("mail.transport.protocol", "smtp");
        properties.put("mail.smtp.auth", Boolean.toString(!Texts.blank(endpoint.username())));
        properties.put("mail.smtp.starttls.enable", Boolean.toString(endpoint.tls()));
        properties.put("mail.smtp.connectiontimeout", "5000");
        properties.put("mail.smtp.timeout", "5000");
        properties.put("mail.smtp.writetimeout", "5000");
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
        helper.setTo(recipient);
        helper.setFrom(Texts.blank(endpoint.from()) ? "noreply@olympus.local" : endpoint.from());
        helper.setSubject(subject);
        helper.setText(body, false);
        sender.send(message);
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }

    private record Endpoint(String host, int port, String username, String password, String from, boolean tls) {
    }
}
