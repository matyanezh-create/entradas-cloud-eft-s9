-- Ejecutar solo en una base de demostración que no tenga el catálogo anterior.
CREATE TABLE eventos_demo_s8 (
    id NUMBER(19) PRIMARY KEY,
    nombre VARCHAR2(150 CHAR) NOT NULL,
    precio NUMBER(12,2) NOT NULL,
    activo NUMBER(1) NOT NULL
);
INSERT INTO eventos_demo_s8 VALUES (1, 'Festival Entradas Cloud', 12000, 1);
CREATE VIEW eventos_catalogo_s8 AS SELECT id, nombre, precio, activo FROM eventos_demo_s8;
COMMIT;
