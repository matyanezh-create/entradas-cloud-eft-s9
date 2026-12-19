CREATE TABLE tickets_async_s8 (
    id VARCHAR2(36 CHAR) PRIMARY KEY,
    evento_id NUMBER(19) NOT NULL,
    evento VARCHAR2(150 CHAR) NOT NULL,
    usuario_id VARCHAR2(150 CHAR) NOT NULL,
    detalle VARCHAR2(200 CHAR) NOT NULL,
    estado VARCHAR2(12 CHAR) NOT NULL CHECK (estado IN ('RESERVADO','VENDIDO','ELIMINADO')),
    precio NUMBER(12,2) NOT NULL CHECK (precio > 0),
    revision NUMBER(10) NOT NULL CHECK (revision > 0),
    objeto_s3 VARCHAR2(350 CHAR) NOT NULL,
    creado TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
CREATE INDEX ix_tickets_s8_evento ON tickets_async_s8(evento_id, estado);
CREATE INDEX ix_tickets_s8_usuario ON tickets_async_s8(usuario_id, evento_id);
CREATE TABLE tickets_operaciones_s8 (
    operacion_id VARCHAR2(36 CHAR) PRIMARY KEY,
    ticket_id VARCHAR2(36 CHAR) NOT NULL,
    accion VARCHAR2(12 CHAR) NOT NULL,
    procesado TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
