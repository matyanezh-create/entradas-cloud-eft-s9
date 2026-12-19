package cl.duoc.entradas;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("api")
class VentaController {
    private final JdbcTemplate db;
    private final ConfirmedPublisher publisher;
    VentaController(JdbcTemplate db, ConfirmedPublisher publisher) {
        this.db = db;
        this.publisher = publisher;
    }

    record Alta(@NotBlank @Size(max=150) String nombre, @NotNull @Future LocalDate fecha,
                @Min(1) @Max(999999999) long precio) {}
    record Evento(long id, String nombre, LocalDate fecha, long precio) {}
    record Pedido(@Positive long eventoId, @Min(1) @Max(10) int cantidad) {}
    record Resumen(UUID operacionId, Evento evento, int cantidad, long precioUnitario,
                   long total, String estado, List<UUID> entradas) {}

    @GetMapping("/api/eventos")
    List<Evento> listar() {
        return db.query("SELECT id,nombre,fecha,precio FROM eventos_eft WHERE activo=1 AND fecha>? ORDER BY fecha,id",
            (r,n) -> new Evento(r.getLong(1),r.getString(2),r.getDate(3).toLocalDate(),r.getLong(4)),
            java.sql.Date.valueOf(LocalDate.now()));
    }

    @PostMapping("/api/eventos")
    @ResponseStatus(HttpStatus.CREATED)
    @org.springframework.transaction.annotation.Transactional
    public Evento agregar(@Valid @RequestBody Alta alta) {
        long id = db.queryForObject("SELECT siguiente FROM eventos_eft_control WHERE clave=1 FOR UPDATE", Long.class);
        db.update("UPDATE eventos_eft_control SET siguiente=siguiente+1 WHERE clave=1");
        db.update("INSERT INTO eventos_eft(id,nombre,fecha,precio,activo) VALUES(?,?,?,?,1)",
            id,alta.nombre().strip(),java.sql.Date.valueOf(alta.fecha()),alta.precio());
        return new Evento(id,alta.nombre().strip(),alta.fecha(),alta.precio());
    }

    @PostMapping("/api/compras")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Resumen comprar(@Valid @RequestBody Pedido pedido, Authentication usuario) {
        var e = listar().stream().filter(x -> x.id()==pedido.eventoId()).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var ids = java.util.stream.IntStream.range(0,pedido.cantidad()).mapToObj(i -> UUID.randomUUID()).toList();
        var op = UUID.randomUUID();
        var datos = new Ticket.Crear(e.id(),usuario.getName(),e.nombre()+" · "+e.fecha(),Ticket.EstadoActivo.VENDIDO);
        publisher.comando(new Ticket.Comando(op,ids.get(0),Ticket.Accion.GENERAR,datos,null,null,ids,e.precio()));
        return new Resumen(op,e,pedido.cantidad(),e.precio(),e.precio()*pedido.cantidad(),"ENCOLADO",ids);
    }
}

