package net.bombonato.olympus.gateway.routes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class RoutesSnapshotTest {

    private static final ModuleRoute A = new ModuleRoute("a-mod", "aye", "http://a:8090", List.of("/ui/**"));
    private static final ModuleRoute B = new ModuleRoute("b-mod", "bee", "http://b:8090", List.of());

    @Test
    void firstNonEmptyUpdateIsAChange() {
        RoutesSnapshot snapshot = new RoutesSnapshot();

        assertThat(snapshot.update(List.of(A))).isTrue();
        assertThat(snapshot.routes()).containsExactly(A);
        assertThat(snapshot.lastUpdatedAt()).isNotNull();
    }

    @Test
    void sameRoutesInAnotherOrderAreNotAChange() {
        RoutesSnapshot snapshot = new RoutesSnapshot();
        snapshot.update(List.of(A, B));

        assertThat(snapshot.update(List.of(B, A))).isFalse();
        assertThat(snapshot.update(List.of(
                new ModuleRoute("b-mod", "bee", "http://b:8090/", null),
                new ModuleRoute("a-mod", "aye", "http://a:8090", List.of("/ui/**", "/ui/**"))))).isFalse();
    }

    @Test
    void anyFieldChangeIsDetected() {
        RoutesSnapshot snapshot = new RoutesSnapshot();
        snapshot.update(List.of(A, B));

        assertThat(snapshot.update(List.of(A))).isTrue();
        assertThat(snapshot.update(List.of(new ModuleRoute("a-mod", "aye", "http://a2:8090", List.of("/ui/**")))))
                .isTrue();
        assertThat(snapshot.update(List.of(new ModuleRoute("a-mod", "aye", "http://a2:8090", List.of())))).isTrue();
        assertThat(snapshot.update(List.of())).isTrue();
        assertThat(snapshot.update(null)).isFalse();
    }

    @Test
    void invalidAndDuplicateEntriesAreDropped() {
        List<ModuleRoute> sanitized = RoutesSnapshot.sanitize(List.of(
                A,
                new ModuleRoute("dup", "aye", "http://dup:1", null),
                new ModuleRoute("Bad Key", "bad", "http://x:1", null),
                new ModuleRoute("ftp-mod", "ftp", "ftp://x", null),
                new ModuleRoute("nourl", "nourl", null, null),
                new ModuleRoute("rel", "rel", "relative/path", null)));

        assertThat(sanitized).containsExactly(A);
    }
}
