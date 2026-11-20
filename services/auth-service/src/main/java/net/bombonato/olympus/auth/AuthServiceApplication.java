package net.bombonato.olympus.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import net.bombonato.olympus.auth.config.AuthProperties;
import net.bombonato.olympus.auth.config.LoginSecurityProperties;

@SpringBootApplication
@EnableConfigurationProperties({AuthProperties.class, LoginSecurityProperties.class})
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
