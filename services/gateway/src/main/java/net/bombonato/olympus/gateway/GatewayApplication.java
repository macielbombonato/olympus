package net.bombonato.olympus.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

import net.bombonato.olympus.gateway.config.OlympusGatewayProperties;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(OlympusGatewayProperties.class)
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
