CREATE TABLE eventos_eft_control (clave NUMBER(1) PRIMARY KEY, siguiente NUMBER(19) NOT NULL);
INSERT INTO eventos_eft_control VALUES (1,10001);
CREATE TABLE eventos_eft (
 id NUMBER(19) PRIMARY KEY, nombre VARCHAR2(150 CHAR) NOT NULL,
 fecha DATE NOT NULL, precio NUMBER(9) NOT NULL CHECK(precio>0),
 activo NUMBER(1) DEFAULT 1 NOT NULL CHECK(activo IN (0,1))
);
INSERT INTO eventos_eft VALUES (1,'Festival Entradas Cloud',DATE '2030-12-15',12000,1);
COMMIT;

