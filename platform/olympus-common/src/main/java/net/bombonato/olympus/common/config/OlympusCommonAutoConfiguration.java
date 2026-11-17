package net.bombonato.olympus.common.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;

import net.bombonato.olympus.common.audit.AuditPublisher;
import net.bombonato.olympus.common.audit.HttpAuditPublisher;
import net.bombonato.olympus.common.web.ProblemAdvice;

/** Problem-detail advice and the default (HTTP) audit publisher. */
@AutoConfiguration(after = RestClientAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(OlympusProperties.class)
public class OlympusCommonAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ProblemAdvice problemAdvice() {
        return new ProblemAdvice();
    }

    @Bean
    @ConditionalOnMissingBean(AuditPublisher.class)
    public AuditPublisher auditPublisher(RestClient.Builder builder, OlympusProperties props) {
        return new HttpAuditPublisher(builder, props);
    }
}
