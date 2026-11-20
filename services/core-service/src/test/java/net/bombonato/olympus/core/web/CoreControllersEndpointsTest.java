package net.bombonato.olympus.core.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.config.OlympusSecurityAutoConfiguration;
import net.bombonato.olympus.common.security.InternalKeyFilter;
import net.bombonato.olympus.common.security.OlympusAuthentication;
import net.bombonato.olympus.common.security.OlympusPrincipal;
import net.bombonato.olympus.common.web.PageResponse;
import net.bombonato.olympus.common.web.ProblemAdvice;
import net.bombonato.olympus.core.TestPrincipals;
import net.bombonato.olympus.core.audit.AuditController;
import net.bombonato.olympus.core.audit.AuditEventView;
import net.bombonato.olympus.core.audit.AuditStore;
import net.bombonato.olympus.core.audit.InternalAuditController;
import net.bombonato.olympus.core.fields.CustomFieldController;
import net.bombonato.olympus.core.fields.CustomFieldResponse;
import net.bombonato.olympus.core.fields.CustomFieldService;
import net.bombonato.olympus.core.fields.FieldType;
import net.bombonato.olympus.core.fields.FieldValueResponse;
import net.bombonato.olympus.core.files.FileController;
import net.bombonato.olympus.core.files.FileMetaResponse;
import net.bombonato.olympus.core.files.FileService;
import net.bombonato.olympus.core.files.StoredFileContent;

@WebMvcTest(
        controllers = {AuditController.class, InternalAuditController.class, CustomFieldController.class,
            FileController.class},
        properties = {"olympus.internal-key=test-internal-key", "olympus.public-paths=/files/*/content"})
@ImportAutoConfiguration(OlympusSecurityAutoConfiguration.class)
@Import(ProblemAdvice.class)
class CoreControllersEndpointsTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    AuditStore auditStore;
    @MockitoBean
    CustomFieldService customFields;
    @MockitoBean
    FileService files;
    @MockitoBean
    JwtDecoder jwtDecoder;
    @MockitoBean
    AuditPublisher auditPublisher;

    @TempDir
    Path dir;

    private final UUID userId = UUID.randomUUID();

    private RequestPostProcessor as(String... perms) {
        OlympusPrincipal p = TestPrincipals.of(userId, "acme", false, perms);
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject(userId.toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        return authentication(new OlympusAuthentication(p, jwt, List.of()));
    }

    private static AuditEventView view() {
        return new AuditEventView(1L, "auth", "user", "1", "CREATE", "acme", "u", "ada", null, Instant.now());
    }

    @Test
    void auditListRequiresPermission() throws Exception {
        when(auditStore.search(any(), anyInt(), anyInt(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(view()), 0, 20, 1, 1));

        mvc.perform(get("/audit").param("q", "x").with(as("AUDIT_LIST")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].service").value("auth"));
        mvc.perform(get("/audit").with(as())).andExpect(status().isForbidden());
        mvc.perform(get("/audit")).andExpect(status().isUnauthorized());
    }

    @Test
    void internalAuditNeedsTheSharedKey() throws Exception {
        when(auditStore.save(any())).thenReturn(view());
        String body = "{\"service\":\"auth\",\"entity\":\"user\",\"action\":\"CREATE\"}";

        mvc.perform(post("/internal/audit").header(InternalKeyFilter.HEADER, "test-internal-key")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated());
        mvc.perform(post("/internal/audit").header(InternalKeyFilter.HEADER, "wrong")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test
    void customFieldEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        CustomFieldResponse field = new CustomFieldResponse(id, "nick", "Nick", FieldType.TEXT, null, false, 0,
                List.of());
        when(customFields.list(any())).thenReturn(List.of(field));
        when(customFields.create(any(), any())).thenReturn(field);
        when(customFields.update(any(), eq(id), any())).thenReturn(field);
        when(customFields.readValues(any(), eq(userId))).thenReturn(List.of(new FieldValueResponse(id, "Ada")));
        when(customFields.writeValues(any(), eq(userId), any())).thenReturn(List.of(new FieldValueResponse(id, "B")));
        String body = "{\"name\":\"nick\",\"label\":\"Nick\",\"type\":\"TEXT\",\"required\":false}";

        mvc.perform(get("/custom-fields").with(as())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("nick"));
        mvc.perform(post("/custom-fields").with(as("CUSTOM_FIELD_MANAGE")).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isCreated());
        mvc.perform(post("/custom-fields").with(as()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put("/custom-fields/{id}", id).with(as("CUSTOM_FIELD_MANAGE"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mvc.perform(delete("/custom-fields/{id}", id).with(as("CUSTOM_FIELD_MANAGE")))
                .andExpect(status().isNoContent());
        verify(customFields).delete(any(), eq(id));

        mvc.perform(get("/custom-fields/values/{u}", userId).with(as())).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].value").value("Ada"));
        mvc.perform(put("/custom-fields/values/{u}", userId).with(as()).contentType(MediaType.APPLICATION_JSON)
                .content("[{\"fieldId\":\"" + id + "\",\"value\":\"B\"}]")).andExpect(status().isOk());
        mvc.perform(get("/custom-fields/values/{u}", UUID.randomUUID()).with(as()))
                .andExpect(status().isForbidden());
    }

    @Test
    void fileMetadataEndpoints() throws Exception {
        UUID id = UUID.randomUUID();
        FileMetaResponse meta = new FileMetaResponse(id, "acme", "user", userId.toString(), "a.png", "image/png", 3,
                false, "/api/files/" + id + "/content", userId, Instant.now());
        when(files.upload(any(), any(), eq("user"), eq(userId.toString()), eq(true))).thenReturn(meta);
        when(files.list(any(), eq("user"), eq(userId.toString()))).thenReturn(List.of(meta));
        when(files.get(any(), eq(id))).thenReturn(meta);

        mvc.perform(multipart("/files").file(new MockMultipartFile("file", "a.png", "image/png", new byte[] {1}))
                .param("entity", "user").param("entityId", userId.toString()).param("publicRead", "true")
                .with(as())).andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(id.toString()));
        mvc.perform(get("/files").param("entity", "user").param("entityId", userId.toString()).with(as()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].originalName").value("a.png"));
        mvc.perform(get("/files/{id}", id).with(as())).andExpect(status().isOk());
        mvc.perform(delete("/files/{id}", id).with(as())).andExpect(status().isNoContent());
        verify(files).delete(any(), eq(id));
        mvc.perform(get("/files/{id}", id)).andExpect(status().isUnauthorized());
    }

    @Test
    void contentIsServedWithCacheHeadersForPublicAndPrivateFiles() throws Exception {
        Path png = Files.write(dir.resolve("a.png"), new byte[] {1, 2, 3});
        UUID open = UUID.randomUUID();
        UUID priv = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        when(files.open(isNull(), eq(open))).thenReturn(new StoredFileContent(png, "image/png", "a.png", true, 3));
        when(files.open(any(OlympusPrincipal.class), eq(priv)))
                .thenReturn(new StoredFileContent(png, "image/png", "a.png", false, 3));
        when(files.open(any(), eq(missing)))
                .thenReturn(new StoredFileContent(dir.resolve("gone.png"), "image/png", "gone.png", true, 3));

        var anon = mvc.perform(get("/files/{id}/content", open)).andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", "inline; filename*=UTF-8''a%2Epng"))
                .andReturn().getResponse();
        assertThat(anon.getHeader("Cache-Control")).contains("public");
        assertThat(anon.getContentAsByteArray()).containsExactly(1, 2, 3);

        var mine = mvc.perform(get("/files/{id}/content", priv).with(as())).andExpect(status().isOk())
                .andReturn().getResponse();
        assertThat(mine.getHeader("Cache-Control")).contains("no-store");

        mvc.perform(get("/files/{id}/content", missing)).andExpect(status().isNotFound());
        UUID directory = UUID.randomUUID();
        when(files.open(any(), eq(directory))).thenReturn(new StoredFileContent(dir, "image/png", "d", true, 0));
        mvc.perform(get("/files/{id}/content", directory)).andExpect(status().isNotFound());
    }
}
