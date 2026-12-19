package cl.duoc.entradas;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("api")
class TicketController {
    private final TicketRepository repo;
    private final ConfirmedPublisher publisher;
    private final TicketStorage storage;

    TicketController(TicketRepository repo, ConfirmedPublisher publisher, TicketStorage storage) {
        this.repo = repo;
        this.publisher = publisher;
        this.storage = storage;
    }

    record Aceptado(UUID operacionId, UUID ticketId, String resultado) {}

    @PostMapping("/api/tickets")
    ResponseEntity<Aceptado> crear(@Valid @RequestBody Ticket.Crear body) {
        return publicar(new Ticket.Comando(UUID.randomUUID(), UUID.randomUUID(), Ticket.Accion.GENERAR,
                body, null, null));
    }

    @PatchMapping("/api/tickets/{id}")
    ResponseEntity<Aceptado> editar(@PathVariable UUID id, @Valid @RequestBody Ticket.Editar body) {
        return publicar(new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.MODIFICAR, null, body, null));
    }

    @PostMapping("/api/tickets/{id}/subida")
    ResponseEntity<Aceptado> subir(@PathVariable UUID id) {
        return publicar(new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.SUBIR, null, null, null));
    }

    @DeleteMapping("/api/tickets/{id}")
    ResponseEntity<Aceptado> eliminar(@PathVariable UUID id, @RequestParam @Positive int revision) {
        return publicar(new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.ELIMINAR, null, null, revision));
    }

    @GetMapping("/api/tickets/{id}")
    Ticket obtener(@PathVariable UUID id) {
        try {
            return repo.activo(id, false);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Ticket activo inexistente", ex);
        }
    }

    @GetMapping("/api/eventos/{id}/estadisticas")
    Ticket.Estadisticas estadisticas(@PathVariable @Positive long id) {
        return repo.estadisticas(id);
    }

    @GetMapping("/api/tickets/descarga")
    ResponseEntity<byte[]> descargar(Authentication user,
                                    @RequestParam(required = false) @Positive Long eventoId,
                                    @RequestParam(defaultValue = "0") @Min(0) int offset) throws IOException {
        var tickets = repo.descargables(user.getName(), eventoId, offset);
        if (tickets.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sin tickets para la consulta");
        }
        var data = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(data)) {
            for (var ticket : tickets) {
                zip.putNextEntry(new ZipEntry(ticket.id() + ".txt"));
                zip.write(storage.leer(ticket));
                zip.closeEntry();
            }
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=tickets.zip")
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(data.toByteArray());
    }

    private ResponseEntity<Aceptado> publicar(Ticket.Comando cmd) {
        publisher.comando(cmd);
        return ResponseEntity.accepted().body(new Aceptado(cmd.operacion(), cmd.ticketId(), "ENCOLADO"));
    }
}

@RestController
@Profile("worker")
class QueueController {
    private final TicketConsumer consumer;

    QueueController(TicketConsumer consumer) {
        this.consumer = consumer;
    }

    @PostMapping("/api/cola/procesar")
    TicketConsumer.Resultado procesar() {
        return consumer.procesarUno();
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler({org.springframework.amqp.AmqpException.class,
            org.springframework.dao.DataAccessException.class,
            software.amazon.awssdk.core.exception.SdkException.class})
    ResponseEntity<java.util.Map<String, String>> indisponibilidad() {
        return ResponseEntity.status(503).body(java.util.Map.of("error", "Dependencia temporalmente no disponible"));
    }
}
