package net.bombonato.olympus.auth.service;

import static net.bombonato.olympus.auth.AuthTestData.tenant;
import static net.bombonato.olympus.auth.AuthTestData.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import jakarta.mail.Session;
import jakarta.mail.Transport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.domain.AppUser;
import net.bombonato.olympus.auth.domain.RecordStatus;
import net.bombonato.olympus.auth.domain.Tenant;
import net.bombonato.olympus.auth.security.CryptoService;

class MailServiceDeliveryTest {

    private static final String LOOPBACK = InetAddress.getLoopbackAddress().getHostAddress();

    private final CryptoService crypto = new CryptoService(AuthProperties.DEV_ENCRYPTION_KEY);
    private final AuthProperties props = new AuthProperties();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(MailService.class);
    private FakeSmtp smtp;
    private MailService mail;

    @BeforeEach
    void setUp() throws IOException {
        smtp = new FakeSmtp();
        logs.start();
        logger.addAppender(logs);
        mail = new MailService(props, crypto);
    }

    @AfterEach
    void tearDown() throws Exception {
        logger.detachAppender(logs);
        mail.destroy();
        smtp.close();
    }

    /** Some sandboxes forbid even loopback sockets; SMTP round-trip tests are skipped there. */
    private void assumeLoopbackSockets() {
        try {
            Transport transport = Session.getInstance(new Properties()).getTransport("smtp");
            transport.connect(LOOPBACK, smtp.port(), null, null);
            transport.close();
        } catch (Exception ex) {
            assumeTrue(false, "loopback SMTP not permitted here: " + ex.getMessage());
        }
    }

    private Tenant smtpTenant() {
        Tenant t = tenant("acme", RecordStatus.ACTIVE);
        t.setEmailUseTenantConfig(true);
        t.setSmtpHost(LOOPBACK);
        t.setSmtpPort(smtp.port());
        t.setSmtpUsername("mailer");
        t.setSmtpPasswordEnc(crypto.encrypt("smtp-secret"));
        t.setEmailFrom("acme@example.com");
        t.setSendAuthEmail(true);
        return t;
    }

    private List<String> waitForLog(String fragment) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            List<String> messages = logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            if (messages.stream().anyMatch(m -> m.contains(fragment))) {
                return messages;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("log not found: " + fragment + " in " + logs.list);
    }

    @Test
    void signInMailGoesThroughTheTenantSmtpWithAuth() throws Exception {
        assumeLoopbackSockets();
        Tenant t = smtpTenant();
        AppUser ada = user("ada", t);

        mail.sendSignIn(t, ada, null);

        String session = smtp.nextMessage();
        assertThat(session).contains("AUTH").contains("MAIL FROM:<acme@example.com>")
                .contains("RCPT TO:<ada@example.com>").contains("Subject: New sign-in to Olympus")
                .contains("IP: unknown").contains("Tenant: acme");
    }

    @Test
    void tenantDefaultsFallBackToGlobalFromAndPort587() throws Exception {
        assumeLoopbackSockets();
        Tenant t = smtpTenant();
        t.setEmailFrom(" ");
        t.setSmtpPasswordEnc(null);
        t.setSmtpUsername(null);
        props.getSmtp().setFrom(null);

        mail.send(t, "bob@example.com", "Hello", "body", null);

        String session = smtp.nextMessage();
        assertThat(session).doesNotContain("AUTH").contains("MAIL FROM:<noreply@olympus.local>");

        t.setSmtpPort(null);
        t.setSmtpHost(LOOPBACK);
        mail.send(t, "bob@example.com", "Hello", "body", null);
        waitForLog("Failed to send email 'Hello'");
    }

    @Test
    void undecryptablePasswordFallsBackToTheGlobalServer() throws Exception {
        assumeLoopbackSockets();
        Tenant t = smtpTenant();
        t.setSmtpPasswordEnc("garbage");
        props.getSmtp().setHost(LOOPBACK);
        props.getSmtp().setPort(smtp.port());
        props.getSmtp().setFrom("global@example.com");
        props.getSmtp().setUsername("global");
        props.getSmtp().setPassword("pw");
        props.getSmtp().setTls(true);

        mail.send(t, "bob@example.com", "Fallback", "body", null);

        assertThat(smtp.nextMessage()).contains("MAIL FROM:<global@example.com>");
        assertThat(waitForLog("Could not decrypt SMTP password")).isNotEmpty();
    }

    @Test
    void notConfiguredLogsWithoutLinkAndSkipsBlankRecipients() throws Exception {
        props.getSmtp().setHost(null);
        Tenant t = smtpTenant();
        t.setEmailUseTenantConfig(false);

        mail.send(t, "bob@example.com", "Plain", "body", null);
        mail.send(t, " ", "Skipped", "body", null);

        List<String> messages = waitForLog("subject='Plain'");
        assertThat(messages).noneMatch(m -> m.contains("Skipped"));
        assertThat(messages).filteredOn(m -> m.contains("Plain")).allMatch(m -> !m.contains("link="));

        Tenant noHost = smtpTenant();
        noHost.setSmtpHost(" ");
        mail.send(noHost, "bob@example.com", "NoHost", "body", null);
        waitForLog("subject='NoHost'");
        mail.send(null, "bob@example.com", "NoTenant", "body", null);
        waitForLog("subject='NoTenant'");
    }

    @Test
    void signInMailIsSkippedWhenDisabled() throws Exception {
        Tenant t = smtpTenant();
        AppUser ada = user("ada", t);
        t.setSendAuthEmail(false);
        mail.sendSignIn(t, ada, "1.1.1.1");
        mail.sendSignIn(null, ada, "1.1.1.1");
        t.setSendAuthEmail(true);
        ada.setEmail(null);
        mail.sendSignIn(t, ada, "1.1.1.1");
        assertThat(smtp.messages.poll(300, TimeUnit.MILLISECONDS)).isNull();
    }

    /** Minimal SMTP server: accepts AUTH, records each session's commands and DATA. */
    static final class FakeSmtp implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private final Thread acceptor;

        FakeSmtp() throws IOException {
            acceptor = Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket s = server.accept();
                        sockets.add(s);
                        Thread.ofVirtual().start(() -> serve(s));
                    } catch (IOException ex) {
                        return;
                    }
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        String nextMessage() throws InterruptedException {
            String m = messages.poll(10, TimeUnit.SECONDS);
            assertThat(m).as("SMTP message").isNotNull();
            return m;
        }

        private void serve(Socket s) {
            StringBuilder session = new StringBuilder();
            try (s; var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    var out = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8)) {
                out.print("220 fake\r\n");
                out.flush();
                String line;
                while ((line = in.readLine()) != null) {
                    session.append(line).append('\n');
                    String cmd = line.toUpperCase();
                    if (cmd.startsWith("EHLO")) {
                        out.print("250-fake\r\n250-AUTH PLAIN LOGIN\r\n250 OK\r\n");
                    } else if (cmd.startsWith("AUTH")) {
                        if (line.trim().split(" ").length < 3) {
                            out.print("334 \r\n");
                            out.flush();
                            session.append(in.readLine()).append('\n');
                        }
                        out.print("235 ok\r\n");
                    } else if (cmd.startsWith("DATA")) {
                        out.print("354 go\r\n");
                        out.flush();
                        String data;
                        while ((data = in.readLine()) != null && !data.equals(".")) {
                            session.append(data).append('\n');
                        }
                        out.print("250 queued\r\n");
                    } else if (cmd.startsWith("QUIT")) {
                        out.print("221 bye\r\n");
                        out.flush();
                        break;
                    } else {
                        out.print("250 OK\r\n");
                    }
                    out.flush();
                }
            } catch (IOException ignored) {
                // client went away
            }
            if (session.indexOf("DATA") >= 0) {
                messages.add(session.toString());
            }
        }

        @Override
        public void close() throws Exception {
            server.close();
            for (Socket s : sockets) {
                s.close();
            }
            acceptor.join(1000);
        }
    }
}
