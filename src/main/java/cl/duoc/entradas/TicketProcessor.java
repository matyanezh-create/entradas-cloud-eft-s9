package cl.duoc.entradas;

import java.util.UUID;

import jakarta.validation.Validator;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("worker")
class TicketProcessor {
    private final TicketRepository repo;
    private final TicketStorage storage;
    private final Validator validator;

    TicketProcessor(TicketRepository repo, TicketStorage storage, Validator validator) {
        this.repo = repo;
        this.storage = storage;
        this.validator = validator;
    }

    @Transactional(timeout = 24)
    public void apply(Ticket.Comando cmd) {
        if (cmd.operacion() == null || cmd.ticketId() == null || cmd.accion() == null) {
            throw new IllegalArgumentException("Comando incompleto");
        }
        if (repo.procesado(cmd.operacion())) {
            return;
        }
        repo.registrar(cmd);
        switch (cmd.accion()) {
            case GENERAR -> crear(cmd);
            case MODIFICAR -> modificar(cmd);
            case SUBIR -> storage.subir(repo.activo(cmd.ticketId(), true));
            case ELIMINAR -> eliminar(cmd);
        }
    }

    private void crear(Ticket.Comando cmd) {
        var body = valido(cmd.crear());
        var evento = repo.evento(body.eventoId());
        if (cmd.precioPactado()!=null && evento.precio().compareTo(java.math.BigDecimal.valueOf(cmd.precioPactado()))!=0)
            throw new IllegalArgumentException("Cambió el precio");
        var ids = cmd.entradas()==null ? java.util.List.of(cmd.ticketId()) : cmd.entradas();
        if (ids.isEmpty() || ids.size()>10) throw new IllegalArgumentException("Cantidad inválida");
        for (UUID id : ids) {
        var ticket = new Ticket(id, body.eventoId(), evento.nombre(), body.usuarioId(),
                body.detalle(), Ticket.Estado.valueOf(body.estado().name()), evento.precio(),
                1, clave(body.eventoId(), id, cmd.operacion()));
        repo.insertar(ticket);
        storage.subir(ticket);
        }
    }

    private void modificar(Ticket.Comando cmd) {
        var body = valido(cmd.editar());
        var anterior = repo.activo(cmd.ticketId(), true);
        revision(anterior, body.revision());
        var ticket = new Ticket(anterior.id(), anterior.eventoId(), anterior.evento(), anterior.usuarioId(),
                body.detalle(), Ticket.Estado.valueOf(body.estado().name()), anterior.precio(),
                anterior.revision() + 1, clave(anterior.eventoId(), anterior.id(), cmd.operacion()));
        repo.actualizar(ticket);
        storage.subir(ticket);
    }

    private void eliminar(Ticket.Comando cmd) {
        var t = repo.activo(cmd.ticketId(), true);
        revision(t, cmd.revision());
        repo.actualizar(new Ticket(t.id(), t.eventoId(), t.evento(), t.usuarioId(), t.detalle(),
                Ticket.Estado.ELIMINADO, t.precio(), t.revision() + 1, t.objetoS3()));
    }

    private void revision(Ticket ticket, Integer revision) {
        if (revision == null || ticket.revision() != revision) {
            throw new IllegalArgumentException("Revisión obsoleta");
        }
    }

    private <T> T valido(T body) {
        if (body == null || !validator.validate(body).isEmpty()) {
            throw new IllegalArgumentException("Contenido de ticket inválido");
        }
        return body;
    }

    private String clave(long evento, UUID ticket, UUID operacion) {
        return "tickets/evento=" + evento + "/ticket=" + ticket + "/" + operacion + ".txt";
    }
}
