package net.bombonato.olympus.auth.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.junit.jupiter.api.Test;

class TenantHierarchyMigrationTest {

    private static String sql(String name) throws IOException {
        try (InputStream in = TenantHierarchyMigrationTest.class.getClassLoader().getResourceAsStream("db/migration/" + name)) {
            assertThat(in).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        }
    }

    @Test
    void v4AddsAnOptionalSelfSafeMasterAndBackfillsTheHomeTenantOfEveryUser() throws IOException {
        String v4 = sql("V4__tenant_hierarchy_and_user_tenants.sql");
        assertThat(v4).contains("alter table tenant add column parent_tenant_id uuid;");
        assertThat(v4).contains("references tenant (id) deferrable initially deferred");
        assertThat(v4).contains("check (parent_tenant_id is null or parent_tenant_id <> id)");
        assertThat(v4).contains("create table user_tenant");
        assertThat(v4).contains("user_id uuid not null references app_user (id) on delete cascade");
        assertThat(v4).contains("tenant_id uuid not null references tenant (id) on delete cascade");
        assertThat(v4).contains("primary key (user_id, tenant_id)");
        assertThat(v4).contains("insert into user_tenant (user_id, tenant_id) select id, tenant_id from app_user;");
    }
}
