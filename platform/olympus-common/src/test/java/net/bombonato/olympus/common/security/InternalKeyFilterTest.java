package net.bombonato.olympus.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalKeyFilterTest {

    private MockHttpServletResponse run(InternalKeyFilter filter, String uri, String key, MockFilterChain chain)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", uri);
        req.setRequestURI(uri);
        if (key != null) {
            req.addHeader(InternalKeyFilter.HEADER, key);
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, chain);
        return res;
    }

    @Test
    void passesInternalRequestWithMatchingKey() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse res = run(new InternalKeyFilter("s3cret"), "/internal/audit", "s3cret", chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void rejectsInternalRequestWithWrongOrMissingKey() throws Exception {
        MockFilterChain wrong = new MockFilterChain();
        MockHttpServletResponse res = run(new InternalKeyFilter("s3cret"), "/internal/audit", "nope", wrong);
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentType()).isEqualTo("application/problem+json");
        assertThat(res.getContentAsString()).contains("Invalid internal key");
        assertThat(wrong.getRequest()).isNull();

        MockFilterChain missing = new MockFilterChain();
        assertThat(run(new InternalKeyFilter("s3cret"), "/internal/audit", null, missing).getStatus()).isEqualTo(403);
        assertThat(missing.getRequest()).isNull();
    }

    @Test
    void emptyOrNullConfiguredKeyNeverAuthorizes() throws Exception {
        assertThat(run(new InternalKeyFilter(""), "/internal/x", "", new MockFilterChain()).getStatus()).isEqualTo(403);
        assertThat(run(new InternalKeyFilter(null), "/internal/x", "", new MockFilterChain()).getStatus()).isEqualTo(403);
    }

    @Test
    void ignoresNonInternalPaths() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse res = run(new InternalKeyFilter("s3cret"), "/users", null, chain);

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }
}
