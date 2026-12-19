package cl.duoc.entradas;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.GetResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:s8;MODE=Oracle;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.rabbitmq.username=test", "spring.rabbitmq.password=test", "spring.rabbitmq.dynamic=false",
        "app.issuer=https://issuer.example", "app.jwks=https://issuer.example/jwks", "app.audience=api",
        "app.policy=B2C_1_s8", "app.bucket=test", "app.region=us-east-1"})
@AutoConfigureMockMvc
@ActiveProfiles({"api", "worker"})
class EntradasTest {
    @Autowired MockMvc mvc;
    @Autowired DataSource source;
    @Autowired TicketProcessor processor;
    @Autowired TicketRepository repo;
    @Autowired TicketConsumer consumer;
    @Autowired Entradas.Settings settings;
    @Autowired ObjectMapper json;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean RabbitTemplate rabbit;
    @MockitoBean TicketStorage storage;

    @Test
    void compraGrupal() throws Exception {
        new ResourceDatabasePopulator(new FileSystemResource("db/04_eventos.sql")).execute(source);
        when(jwtDecoder.decode("operacion")).thenReturn(jwt("OPERACION","tickets.access"));
        when(jwtDecoder.decode("descarga")).thenReturn(jwt("DESCARGA","tickets.access"));
        mvc.perform(token(post("/api/eventos"),"descarga")).andExpect(status().isForbidden());
        mvc.perform(token(post("/api/eventos").contentType("application/json").content("""
            {"nombre":"Jazz","fecha":"2031-03-01","precio":8000}
            """),"operacion")).andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(10001));
        mvc.perform(token(get("/api/eventos"),"descarga")).andExpect(jsonPath("$[0].precio").value(12000));
        aceptarPublicaciones();
        mvc.perform(token(post("/api/compras").contentType("application/json").content("""
            {"eventoId":1,"cantidad":3}
            """),"descarga")).andExpect(status().isAccepted()).andExpect(jsonPath("$.total").value(36000))
            .andExpect(jsonPath("$.entradas.length()").value(3));
        for (String n : List.of("0","11","1.5"))
            mvc.perform(token(post("/api/compras").contentType("application/json").content(
                "{\"eventoId\":1,\"cantidad\":"+n+"}"),"descarga")).andExpect(status().isBadRequest());
    }

    @Test
    void matrizDeAutorizacion() throws Exception {
        when(jwtDecoder.decode("operacion")).thenReturn(jwt("OPERACION", "tickets.access"));
        when(jwtDecoder.decode("descarga")).thenReturn(jwt("DESCARGA", "tickets.access"));
        mvc.perform(post("/api/tickets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isUnauthorized());
        mvc.perform(token(post("/api/tickets"), "descarga")).andExpect(status().isForbidden());
        mvc.perform(token(post("/api/cola/procesar"), "descarga")).andExpect(status().isForbidden());
        mvc.perform(token(get("/api/tickets/descarga"), "operacion")).andExpect(status().isForbidden());
        mvc.perform(token(get("/ruta-inexistente"), "operacion")).andExpect(status().isForbidden());
        mvc.perform(token(post("/api/tickets").contentType("application/json")
                .content("{\"eventoId\":0}"), "operacion")).andExpect(status().isBadRequest());
        aceptarPublicaciones();
        mvc.perform(token(post("/api/tickets").contentType("application/json").content("""
                {"eventoId":1,"usuarioId":"demo","detalle":"General","estado":"RESERVADO"}
                """), "operacion")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.resultado").value("ENCOLADO"))
                .andExpect(jsonPath("$.ticketId").isNotEmpty());
        verify(rabbit).send(eq(Topology.EXCHANGE), eq(Topology.ENTRADA),
                any(org.springframework.amqp.core.Message.class), any(CorrelationData.class));
    }

    @Test
    void requiereScopeAudienciaYPolitica() {
        assertThat(Security.validClaims(jwt("OPERACION", "tickets.access"), settings)).isTrue();
        assertThat(Security.validClaims(jwt("OPERACION", "otro"), settings)).isFalse();
    }

    @Test
    void flujoConPersistenciaIdempotenciaYColaDeErrores() throws Exception {
        new ResourceDatabasePopulator(new FileSystemResource("db/01_tickets.sql"),
                new FileSystemResource("db/03_catalogo_demo.sql")).execute(source);
        aceptarPublicaciones();
        var id = UUID.randomUUID();
        var cmd = new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.GENERAR,
                new Ticket.Crear(1, "demo", "General", Ticket.EstadoActivo.RESERVADO), null, null);
        Channel entrega = entregar(cmd);
        assertThat(consumer.procesarUno().resultado()).isEqualTo("PROCESADO");
        verify(entrega).basicAck(42L, false);
        processor.apply(cmd);
        verify(storage, times(1)).subir(any(Ticket.class));
        assertThat(repo.estadisticas(1).reservas()).isEqualTo(1);

        var editar = new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.MODIFICAR, null,
                new Ticket.Editar(1, "Preferencial", Ticket.EstadoActivo.VENDIDO), null);
        processor.apply(editar);
        assertThat(repo.estadisticas(1).totalVentas()).isEqualByComparingTo(new BigDecimal("12000.00"));
        assertThat(repo.descargables("otro", 1L, 0)).isEmpty();
        assertThat(repo.descargables("demo", 1L, 0)).extracting(Ticket::detalle).containsExactly("Preferencial");

        when(jwtDecoder.decode("descarga")).thenReturn(jwt("DESCARGA", "tickets.access"));
        when(storage.leer(any(Ticket.class))).thenReturn("Ticket de prueba".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(token(get("/api/tickets/descarga?eventoId=1"), "descarga"))
                .andExpect(status().isOk()).andExpect(content().contentType("application/zip"));

        var error = new Ticket.Comando(UUID.randomUUID(), UUID.randomUUID(), Ticket.Accion.GENERAR,
                new Ticket.Crear(999, "demo", "General", Ticket.EstadoActivo.RESERVADO), null, null);
        Channel fallida = entregar(error);
        assertThat(consumer.procesarUno().resultado()).isEqualTo("EN_COLA_ERROR");
        verify(rabbit).send(eq(Topology.EXCHANGE), eq(Topology.ERROR), any(org.springframework.amqp.core.Message.class),
                any(CorrelationData.class));
        verify(fallida).basicAck(42L, false);
        assertThat(repo.procesado(error.operacion())).isFalse();

        processor.apply(new Ticket.Comando(UUID.randomUUID(), id, Ticket.Accion.ELIMINAR, null, null, 2));
        assertThat(repo.descargables("demo", null, 0)).isEmpty();
        assertThat(repo.estadisticas(1).ventas()).isZero();
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var pedido = new Ticket.Comando(UUID.randomUUID(), ids.get(0), Ticket.Accion.GENERAR,
                new Ticket.Crear(1,"demo","Jazz",Ticket.EstadoActivo.VENDIDO),null,null,ids,12000L);
        entregar(pedido);
        assertThat(consumer.procesarUno().resultado()).isEqualTo("PROCESADO");
        processor.apply(pedido);
        assertThat(repo.descargables("demo",1L,0)).hasSize(3);
        assertThat(repo.estadisticas(1).totalVentas()).isEqualByComparingTo("36000");
    }

    @SuppressWarnings("unchecked")
    private Channel entregar(Ticket.Comando cmd) throws Exception {
        var channel = mock(Channel.class);
        var props = new AMQP.BasicProperties.Builder().messageId(cmd.operacion().toString()).build();
        when(channel.basicGet(Topology.ENTRADA, false)).thenReturn(new GetResponse(
                new Envelope(42L, false, Topology.EXCHANGE, Topology.ENTRADA), props, json.writeValueAsBytes(cmd), 0));
        when(rabbit.execute(any(ChannelCallback.class))).thenAnswer(invocation ->
                invocation.<ChannelCallback<?>>getArgument(0).doInRabbit(channel));
        return channel;
    }

    private void aceptarPublicaciones() {
        doAnswer(invocation -> {
            invocation.<CorrelationData>getArgument(3).getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(org.springframework.amqp.core.Message.class),
                any(CorrelationData.class));
    }

    private MockHttpServletRequestBuilder token(MockHttpServletRequestBuilder request, String value) {
        return request.header("Authorization", "Bearer " + value);
    }

    private Jwt jwt(String role, String scope) {
        return Jwt.withTokenValue("demo").header("alg", "RS256").issuer("https://issuer.example")
                .audience(List.of("api")).subject("demo").expiresAt(Instant.now().plusSeconds(300))
                .claim("tfp", "B2C_1_s8").claim("scp", scope).claim("extension_TicketRole", role).build();
    }
}


