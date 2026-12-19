package cl.duoc.entradas;

import java.net.URI;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

@Configuration
class StorageConfiguration {
    @Bean
    S3Client s3Client(Entradas.Settings settings) {
        var builder = S3Client.builder().region(Region.of(settings.region()))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(4))
                        .apiCallAttemptTimeout(Duration.ofSeconds(3)));
        if (!settings.s3Endpoint().isBlank()) {
            builder.endpointOverride(URI.create(settings.s3Endpoint())).forcePathStyle(true);
        }
        return builder.build();
    }
}

@Component
class TicketStorage {
    private final S3Client s3;
    private final String bucket;

    TicketStorage(S3Client s3, Entradas.Settings settings) {
        this.s3 = s3;
        this.bucket = settings.bucket();
    }

    void subir(Ticket ticket) {
        s3.putObject(req -> req.bucket(bucket).key(ticket.objetoS3())
                        .contentType("text/plain; charset=utf-8").serverSideEncryption(ServerSideEncryption.AES256),
                RequestBody.fromString(ticket.archivo()));
    }

    byte[] leer(Ticket ticket) {
        return s3.getObjectAsBytes(req -> req.bucket(bucket).key(ticket.objetoS3())).asByteArray();
    }
}
