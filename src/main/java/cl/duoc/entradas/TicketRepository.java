package cl.duoc.entradas;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class TicketRepository {
    private static final RowMapper<Ticket> MAPPER = (rs, row) -> new Ticket(
            UUID.fromString(rs.getString("id")), rs.getLong("evento_id"), rs.getString("evento"),
            rs.getString("usuario_id"), rs.getString("detalle"),
            Ticket.Estado.valueOf(rs.getString("estado")), rs.getBigDecimal("precio"),
            rs.getInt("revision"), rs.getString("objeto_s3"));

    private final JdbcTemplate jdbc;
    private final String catalog;

    TicketRepository(JdbcTemplate jdbc, Entradas.Settings settings) {
        this.jdbc = jdbc;
        this.catalog = settings.catalogView();
        if (catalog == null || !catalog.matches("[A-Za-z][A-Za-z0-9_]{0,29}")) {
            throw new IllegalArgumentException("Nombre de vista de catálogo inválido");
        }
    }

    record Evento(String nombre, BigDecimal precio) {}

    Evento evento(long id) {
        return jdbc.query("SELECT nombre, precio FROM " + catalog + " WHERE id=? AND activo=1",
                (rs, row) -> new Evento(rs.getString(1), rs.getBigDecimal(2)), id)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Evento inexistente o inactivo"));
    }

    Ticket activo(UUID id, boolean lock) {
        return jdbc.query("SELECT * FROM tickets_async_s8 WHERE id=? AND estado<>'ELIMINADO'"
                        + (lock ? " FOR UPDATE" : ""), MAPPER, id.toString())
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Ticket activo inexistente"));
    }

    void registrar(Ticket.Comando cmd) {
        jdbc.update("INSERT INTO tickets_operaciones_s8(operacion_id,ticket_id,accion) VALUES (?,?,?)",
                cmd.operacion().toString(), cmd.ticketId().toString(), cmd.accion().name());
    }

    boolean procesado(UUID operacion) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT COUNT(*) FROM tickets_operaciones_s8 WHERE operacion_id=?",
                Integer.class, operacion.toString()) > 0);
    }

    void insertar(Ticket t) {
        jdbc.update("""
                INSERT INTO tickets_async_s8(id,evento_id,evento,usuario_id,detalle,estado,precio,revision,objeto_s3)
                VALUES (?,?,?,?,?,?,?,?,?)
                """, t.id().toString(), t.eventoId(), t.evento(), t.usuarioId(), t.detalle(),
                t.estado().name(), t.precio(), t.revision(), t.objetoS3());
    }

    void actualizar(Ticket t) {
        jdbc.update("UPDATE tickets_async_s8 SET detalle=?,estado=?,revision=?,objeto_s3=? WHERE id=?",
                t.detalle(), t.estado().name(), t.revision(), t.objetoS3(), t.id().toString());
    }

    List<Ticket> descargables(String usuario, Long evento, int offset) {
        String sql = """
                SELECT * FROM tickets_async_s8 WHERE estado<>'ELIMINADO' AND usuario_id=?
                """;
        if (evento != null) {
            return jdbc.query(sql + " AND evento_id=? ORDER BY id OFFSET ? ROWS FETCH NEXT 20 ROWS ONLY",
                    MAPPER, usuario, evento, offset);
        }
        return jdbc.query(sql + " ORDER BY id OFFSET ? ROWS FETCH NEXT 20 ROWS ONLY", MAPPER, usuario, offset);
    }

    Ticket.Estadisticas estadisticas(long evento) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN estado='RESERVADO' THEN 1 ELSE 0 END),0),
                       COALESCE(SUM(CASE WHEN estado='VENDIDO' THEN 1 ELSE 0 END),0),
                       COALESCE(SUM(CASE WHEN estado='VENDIDO' THEN precio ELSE 0 END),0)
                FROM tickets_async_s8 WHERE evento_id=?
                """, (rs, row) -> new Ticket.Estadisticas(evento, rs.getLong(1),
                rs.getLong(2), rs.getBigDecimal(3)), evento);
    }
}
