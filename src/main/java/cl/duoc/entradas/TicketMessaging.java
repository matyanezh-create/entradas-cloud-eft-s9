package cl.duoc.entradas;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.LoggerFactory;

@Configuration
class Topology {
    static final String EXCHANGE = "tickets.s8.direct";
    static final String ENTRADA = "tickets.s8.entrada";
    static final String ERROR = "tickets.s8.errores";

    @Bean
    Declarables ticketsTopology() {
        var exchange = new DirectExchange(EXCHANGE);
        var entrada = QueueBuilder.durable(ENTRADA).quorum().deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey(ERROR).withArgument("x-delivery-limit", -1).build();
        var error = QueueBuilder.durable(ERROR).quorum().build();
        return new Declarables(exchange, entrada, error, BindingBuilder.bind(entrada).to(exchange).with(ENTRADA),
                BindingBuilder.bind(error).to(exchange).with(ERROR));
    }
}

@Component
class ConfirmedPublisher {
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;

    ConfirmedPublisher(RabbitTemplate rabbit, ObjectMapper json) {
        this.rabbit = rabbit;
        this.json = json;
    }

    void comando(Ticket.Comando cmd) {
        try {
            enviar(Topology.ENTRADA, json.writeValueAsBytes(cmd), cmd.operacion().toString(), null);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("No se pudo serializar el comando", ex);
        }
    }

    void error(byte[] body, String id, String reason) {
        enviar(Topology.ERROR, body, id, reason);
    }

    private void enviar(String ruta, byte[] bytes, String id, String reason) {
        var builder = MessageBuilder.withBody(bytes).setMessageId(id)
                .setContentType("application/json").setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (reason != null) {
            builder.setHeader("ticket-error", reason);
        }
        Message message = builder.build();
        var confirm = new CorrelationData(UUID.randomUUID().toString());
        try {
            rabbit.send(Topology.EXCHANGE, ruta, message, confirm);
            if (!confirm.getFuture().get(3, TimeUnit.SECONDS).isAck() || confirm.getReturned() != null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Publicación no confirmada");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Publicación interrumpida", ex);
        } catch (ExecutionException | TimeoutException | AmqpException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Publicación no confirmada", ex);
        }
    }
}

@Component
@Profile("worker")
class TicketConsumer {
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final ConfirmedPublisher publisher;
    private final TicketProcessor processor;
    private final TicketRepository repo;
    private final org.slf4j.Logger log = LoggerFactory.getLogger(TicketConsumer.class);

    TicketConsumer(RabbitTemplate rabbit, ObjectMapper json, ConfirmedPublisher publisher,
                   TicketProcessor processor, TicketRepository repo) {
        this.rabbit = rabbit;
        this.json = json;
        this.publisher = publisher;
        this.processor = processor;
        this.repo = repo;
    }

    record Resultado(String resultado, String operacionId, String motivo) {}

    Resultado procesarUno() {
        return rabbit.execute(channel -> {
            var entrega = channel.basicGet(Topology.ENTRADA, false);
            if (entrega == null) {
                return new Resultado("VACIA", null, null);
            }
            long tag = entrega.getEnvelope().getDeliveryTag();
            String id = entrega.getProps().getMessageId();
            Resultado resultado;
            try {
                resultado = procesar(entrega.getBody(), id);
            } catch (RuntimeException ex) {
                channel.basicNack(tag, false, true);
                throw ex;
            }
            channel.basicAck(tag, false);
            return resultado;
        });
    }

    private Resultado procesar(byte[] body, String id) {
        Ticket.Comando cmd;
        try {
            cmd = json.readValue(body, Ticket.Comando.class);
            if (cmd == null || cmd.operacion() == null || !cmd.operacion().toString().equals(id)) {
                return error(body, id, "MENSAJE_INVALIDO");
            }
        } catch (IOException ex) {
            return error(body, id, "MENSAJE_INVALIDO");
        }
        String motivo = "DEPENDENCIA_NO_DISPONIBLE";
        for (int intento = 1; intento <= 2; intento++) {
            try {
                processor.apply(cmd);
                return new Resultado("PROCESADO", id, null);
            } catch (IllegalArgumentException ex) {
                motivo = "REGLA_DE_NEGOCIO";
                break;
            } catch (RuntimeException ex) {
                if (ex instanceof DuplicateKeyException && repo.procesado(cmd.operacion())) {
                    return new Resultado("PROCESADO", id, null);
                }
                log.warn("ticket_operacion={} intento={} causa={}", id, intento, ex.getClass().getSimpleName());
            }
        }
        return error(body, id, motivo);
    }

    private Resultado error(byte[] body, String id, String motivo) {
        publisher.error(body, id, motivo);
        log.warn("ticket_operacion={} cola_error={} motivo={}", id, Topology.ERROR, motivo);
        return new Resultado("EN_COLA_ERROR", id, motivo);
    }
}
