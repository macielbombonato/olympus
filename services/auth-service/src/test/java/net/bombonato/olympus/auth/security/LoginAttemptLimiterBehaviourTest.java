package net.bombonato.olympus.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class LoginAttemptLimiterBehaviourTest {

    @Test
    void blocksAfterTheConfiguredFailuresAndReportsRetryAfter() {
        MutableClock clock = new MutableClock(Instant.parse("2026-04-01T00:00:00Z"));
        LoginAttemptLimiter limiter = limiter(2, Duration.ofSeconds(90), 100, clock);

        limiter.recordFailure(" Alice ", " 203.0.113.8 ");
        limiter.checkAllowed("alice", "203.0.113.8");
        limiter.recordFailure("ALICE", "203.0.113.8");

        assertThatThrownBy(() -> limiter.checkAllowed("alice", "203.0.113.8"))
                .isInstanceOfSatisfying(LoginRateLimitedException.class, ex -> {
                    assertThat(ex.retryAfterSeconds()).isEqualTo(90);
                    assertThat(ex).hasMessage("Too many failed login attempts");
                });
        limiter.checkAllowed("alice", "203.0.113.9");
        limiter.checkAllowed("bob", "203.0.113.8");
    }

    @Test
    void successResetsAndExpiredFailuresDropOutOfTheWindow() {
        MutableClock clock = new MutableClock(Instant.parse("2026-04-01T00:00:00Z"));
        LoginAttemptLimiter limiter = limiter(2, Duration.ofMinutes(5), 100, clock);

        limiter.recordFailure("alice", "10.0.0.1");
        limiter.reset("Alice", "10.0.0.1");
        limiter.checkAllowed("alice", "10.0.0.1");
        assertThat(limiter.trackedKeys()).isZero();

        limiter.recordFailure("alice", "10.0.0.1");
        limiter.recordFailure("alice", "10.0.0.1");
        assertThatThrownBy(() -> limiter.checkAllowed("alice", "10.0.0.1"))
                .isInstanceOf(LoginRateLimitedException.class);

        clock.plus(Duration.ofMinutes(5).plusSeconds(1));
        limiter.checkAllowed("alice", "10.0.0.1");
        assertThat(limiter.trackedKeys()).isZero();
    }

    @Test
    void blankIdentitySharesOneBucketAndSubSecondWindowsRoundUp() {
        MutableClock clock = new MutableClock(Instant.parse("2026-04-01T00:00:00Z"));
        LoginAttemptLimiter limiter = limiter(1, Duration.ofMillis(400), 100, clock);

        limiter.recordFailure("  ", null);
        assertThatThrownBy(() -> limiter.checkAllowed(null, " "))
                .isInstanceOfSatisfying(LoginRateLimitedException.class,
                        ex -> assertThat(ex.retryAfterSeconds()).isEqualTo(1));
        assertThat(LoginAttemptLimiter.key(" Ada ", " 10.1.1.1 ")).isEqualTo("ada|10.1.1.1");
    }

    @Test
    void mapStaysBoundedWhenManyKeysFail() {
        MutableClock clock = new MutableClock(Instant.parse("2026-04-01T00:00:00Z"));
        LoginAttemptLimiter limiter = limiter(3, Duration.ofMinutes(5), 2, clock);

        for (int i = 0; i < 6; i++) {
            limiter.recordFailure("user-" + i, "10.0.0." + i);
        }

        assertThat(limiter.trackedKeys()).isLessThanOrEqualTo(2);
    }

    @Test
    void rejectsNonPositiveConfiguration() {
        Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        assertThatThrownBy(() -> new LoginAttemptLimiter(0, Duration.ofMinutes(1), 1, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(1, Duration.ZERO, 1, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(1, Duration.ofMinutes(-1), 1, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(1, null, 1, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(1, Duration.ofMinutes(1), 0, clock))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginAttemptLimiter(1, Duration.ofMinutes(1), 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        LoginAttemptLimiter defaults = new LoginAttemptLimiter(
                LoginAttemptLimiter.DEFAULT_MAX_ATTEMPTS, LoginAttemptLimiter.DEFAULT_WINDOW);
        defaults.checkAllowed("ada", "127.0.0.1");
    }

    private static LoginAttemptLimiter limiter(int maxAttempts, Duration window, int maxKeys, Clock clock) {
        return new LoginAttemptLimiter(maxAttempts, window, maxKeys, clock);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void plus(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
