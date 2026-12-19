package cl.duoc.entradas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(Entradas.Settings.class)
public class Entradas {
    public static void main(String[] args) {
        SpringApplication.run(Entradas.class, args);
    }

    @ConfigurationProperties("app")
    record Settings(String issuer, String jwks, String audience, String policy, String scope,
                    String roleClaim, String subjectClaim, String bucket, String region,
                    String s3Endpoint, String catalogView) {}
}
