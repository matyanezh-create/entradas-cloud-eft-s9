package cl.duoc.entradas;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

record Ticket(UUID id, long eventoId, String evento, String usuarioId, String detalle,
              Estado estado, BigDecimal precio, int revision, String objetoS3) {
    enum Estado { RESERVADO, VENDIDO, ELIMINADO }
    enum EstadoActivo { RESERVADO, VENDIDO }
    enum Accion { GENERAR, MODIFICAR, SUBIR, ELIMINAR }

    record Crear(@Positive long eventoId, @NotBlank @Size(max = 150) String usuarioId,
                 @NotBlank @Size(max = 200) String detalle, @NotNull EstadoActivo estado) {}

    record Editar(@Positive int revision, @NotBlank @Size(max = 200) String detalle,
                  @NotNull EstadoActivo estado) {}

    record Comando(UUID operacion, UUID ticketId, Accion accion, Crear crear, Editar editar,
                   Integer revision, java.util.List<UUID> entradas, Long precioPactado) {
        Comando(UUID op, UUID id, Accion accion, Crear crear, Editar editar, Integer revision) {
            this(op,id,accion,crear,editar,revision,null,null);
        }
    }

    record Estadisticas(long eventoId, long reservas, long ventas, BigDecimal totalVentas) {}

    String archivo() {
        return """
               Ticket %s
               Evento %s
               Detalle %s
               Estado %s
               Precio %s CLP
               Revisión %d
               """.formatted(id, evento, detalle, estado, precio.toPlainString(), revision);
    }
}
