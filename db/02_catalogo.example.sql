-- Como propietario EVENTOS_APP, dar permiso directo al esquema de tickets:
GRANT SELECT ON EVENTOS_APP.EVENTOS TO TICKETS_APP;
-- Como TICKETS_APP, crear la vista para reutilizar el catálogo:
CREATE VIEW eventos_catalogo_s8 AS
SELECT id, nombre, precio, activo FROM EVENTOS_APP.EVENTOS;
