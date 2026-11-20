package net.bombonato.olympus.common.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = SecurityTestApp.class, properties = "olympus.audit-enabled=false")
@AutoConfigureMockMvc
class NoPublicGetPathsTest {

    @Autowired
    MockMvc mvc;

    @Test
    void withoutPublicGetPathsEverythingButHealthNeedsAuth() throws Exception {
        mvc.perform(get("/catalog")).andExpect(status().isUnauthorized());
        mvc.perform(get("/open/ping")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
