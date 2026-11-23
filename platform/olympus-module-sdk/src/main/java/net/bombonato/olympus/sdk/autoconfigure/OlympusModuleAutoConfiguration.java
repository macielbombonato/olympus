package net.bombonato.olympus.sdk.autoconfigure;

import java.time.Clock;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.core.task.TaskDecorator;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.sdk.audit.LoggingModuleAuditPublisher;
import net.bombonato.olympus.sdk.audit.ModuleAuditPublisher;
import net.bombonato.olympus.sdk.audit.ModuleAuditRecorder;
import net.bombonato.olympus.sdk.manifest.ModuleManifest;
import net.bombonato.olympus.sdk.manifest.ModuleManifestController;
import net.bombonato.olympus.sdk.manifest.ModuleManifestProvider;
import net.bombonato.olympus.sdk.platform.HttpPlatformClient;
import net.bombonato.olympus.sdk.platform.PlatformClient;
import net.bombonato.olympus.sdk.security.EndpointPermissionVerifier;
import net.bombonato.olympus.sdk.security.PermissionChecker;
import net.bombonato.olympus.sdk.security.RequiresPermissionInterceptor;
import net.bombonato.olympus.sdk.tenant.TenantTaskDecorator;
import net.bombonato.olympus.sdk.web.ModuleProblemAdvice;

/** Manifest endpoint, permission enforcement, problem JSON, platform client, async tenant propagation and audit. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(OlympusModuleProperties.class)
public class OlympusModuleAutoConfiguration {

    @Bean
    public ModuleManifest olympusModuleManifest(ObjectProvider<ModuleManifestProvider> provider) {
        ModuleManifestProvider source = provider.getIfUnique();
        if (source == null) {
            throw new IllegalStateException("An Olympus module must declare exactly one ModuleManifestProvider bean");
        }
        return source.manifest();
    }

    @Bean
    public ModuleManifestController olympusModuleManifestController(ModuleManifest manifest) {
        return new ModuleManifestController(manifest);
    }

    @Bean
    public ModuleProblemAdvice olympusModuleProblemAdvice() {
        return new ModuleProblemAdvice();
    }

    @Bean
    public ModuleStartupLogger olympusModuleStartupLogger(ModuleManifest manifest, OlympusModuleProperties props) {
        return new ModuleStartupLogger(manifest, props);
    }

    @Bean("perm")
    @ConditionalOnMissingBean(name = "perm")
    public PermissionChecker perm() {
        return new PermissionChecker();
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public static Advisor olympusRequiresPermissionAdvisor() {
        return new DefaultPointcutAdvisor(RequiresPermissionInterceptor.pointcut(), new RequiresPermissionInterceptor());
    }

    @Bean
    public EndpointPermissionVerifier olympusEndpointPermissionVerifier(ApplicationContext context, ModuleManifest manifest) {
        return new EndpointPermissionVerifier(context, manifest, OlympusModuleSecurityAutoConfiguration.publicPaths(manifest));
    }

    @Bean
    @ConditionalOnMissingBean(TaskDecorator.class)
    public TaskDecorator olympusTenantTaskDecorator() {
        return new TenantTaskDecorator();
    }

    @Bean
    @ConditionalOnMissingBean(ModuleAuditPublisher.class)
    public ModuleAuditPublisher olympusModuleAuditPublisher() {
        return new LoggingModuleAuditPublisher();
    }

    @Bean
    @ConditionalOnMissingBean(ModuleAuditRecorder.class)
    public ModuleAuditRecorder olympusModuleAuditRecorder(ModuleManifest manifest, ModuleAuditPublisher publisher) {
        return new ModuleAuditRecorder(manifest, publisher);
    }

    @Bean
    @ConditionalOnMissingBean(PlatformClient.class)
    public PlatformClient olympusPlatformClient(OlympusModuleProperties props, ObjectProvider<RestClient.Builder> builders) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getPlatformTimeout());
        factory.setReadTimeout(props.getPlatformTimeout());
        RestClient client = builders.getIfAvailable(RestClient::builder)
                .baseUrl(props.getPlatformUrl())
                .requestFactory(factory)
                .build();
        return new HttpPlatformClient(client, props.getPlatformCacheTtl(), Clock.systemUTC());
    }
}
