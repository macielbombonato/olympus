package net.bombonato.olympus.sdk.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PageResponseTest {

    @Test
    void mapsAndCopiesPageContent() {
        Page<Integer> page = new PageImpl<>(List.of(1, 2), PageRequest.of(1, 2), 5);
        PageResponse<String> mapped = PageResponse.of(page, Object::toString);
        assertThat(mapped.content()).containsExactly("1", "2");
        assertThat(mapped.page()).isEqualTo(1);
        assertThat(mapped.size()).isEqualTo(2);
        assertThat(mapped.totalElements()).isEqualTo(5);
        assertThat(mapped.totalPages()).isEqualTo(3);

        PageResponse<Integer> identity = PageResponse.of(page);
        assertThat(identity.content()).containsExactly(1, 2);

        PageResponse<String> empty = new PageResponse<>(null, 0, 10, 0, 0);
        assertThat(empty.content()).isEmpty();
    }
}
