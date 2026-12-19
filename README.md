# Entradas Cloud · CDY2204 EFT Forma B

El portal permite crear y listar eventos, solicitar entre una y diez entradas y descargar los comprobantes después del consumo. El perfil api es el BFF y el perfil worker es el consumidor. Se mantienen los identificadores internos s8 para compatibilidad con las colas y las tablas previas.

## Instalación

1. Consultar docs/Informe_EFT.docx. Preparar en Oracle db/01_tickets.sql y db/04_eventos.sql. Los scripts 02 y 03 solo corresponden al catálogo anterior y a las pruebas. No ejecutarlos para el catálogo final.
2. Configurar el rol EC2 con infra/s3-policy.example.json, el bucket privado y Azure AD B2C. En AWS crear el balanceador, los listeners y el enlace VPC. Crear el stack con infra/gateway.json y los parámetros del informe.
3. En src/main/resources/static/web.html sustituir los valores públicos de config por los del registro SPA. Registrar BaseUrl/web.html en Azure. El sitio y la API usan el mismo origen. La página requiere acceso a la biblioteca MSAL del CDN.
4. Copiar .env.example a .env. Ajustar credenciales, identificadores, mayúsculas del scope, política, región y dirección privada. Para EC2 guardar el archivo en /opt/entradas-s8/.env antes del primer despliegue. No versionar secretos.
5. Para ejecutar manualmente en la carpeta con .env usar los comandos siguientes. En GitHub configurar el entorno aws según el informe y enviar los cambios a main para desplegar.

~~~sh
mvn -B -ntp verify
node --test infra/authorizer.test.cjs
docker compose -p eft config --quiet
docker compose -p eft build api
docker compose -p eft up -d --no-build
docker compose -p eft ps
~~~

## Rutas de la etapa demo

| Método | Ruta | Rol | Éxito |
|---|---|---|---|
| GET | /web.html | público | 200 HTML |
| GET | /api/eventos | ambos | 200 |
| POST | /api/eventos | OPERACION | 201 |
| POST | /api/compras | DESCARGA | 202 |
| POST | /api/tickets | OPERACION | 202 |
| GET | /api/tickets/{id} | OPERACION | 200 |
| POST | /api/tickets/{id}/subida | OPERACION | 202 |
| GET | /api/tickets/descarga | DESCARGA | 200 ZIP |
| PATCH | /api/tickets/{id} | OPERACION | 202 |
| DELETE | /api/tickets/{id}?revision=2 | OPERACION | 202 |
| GET | /api/eventos/{id}/estadisticas | OPERACION | 200 |
| POST | /api/cola/procesar | OPERACION | 200 |
| GET | /actuator/health | OPERACION | 200 UP |
| GET | /interno/worker/health | OPERACION | 200 UP |

Importar postman/AWS-Academy.postman_environment.json y EFT.postman_collection.json. Usar la URL con /demo sin barra final. Cargar tokenOperacion y tokenDescarga sin el prefijo Bearer. Ejecutar con la cola vacía. Para la colección histórica Semana8 completar además usuarioId con el sub de la cuenta de descarga. El GET de descarga permite eventoId y offset. La interfaz muestra la primera página de hasta 20 entradas por evento.

## Diagnóstico

- 403. Comparar el rol, scp, tfp o acr y la audiencia del access token con el stack y el archivo privado de configuración.
- 503. Revisar conectividad y registros con docker compose -p eft logs --tail 80 api worker.
- EN_COLA_ERROR. Correlacionar el identificador con el encabezado ticket-error. No volver a comprar hasta comprobar la operación original.
- El consumo es explícito. Cada llamada procesa un pedido pendiente. Los archivos son individuales y el BFF los agrupa al descargar.

## Instalación actual en AWS Academy

Se reutilizó el stack de S8, con el proyecto Compose entradas-s8 y los listeners de los servicios en 8181 y 8182. GitHub Actions actualiza los dos servicios existentes mediante Systems Manager. Evitar levantar un segundo proyecto Compose en la instancia actual. El portal usa el cliente público de Entradas Cloud S9 en el directorio CDY2204 Tickets. El catálogo usa el script 04 actualizado con tabla de control. La base de datos de esta demostración es Oracle XE local y depende del túnel SSH.


## Integración continua

Cada envío ejecuta Maven, Node y Docker. Con DEPLOY_AWS=true, los envíos a main y las ejecuciones manuales sobre main despliegan el JAR en EC2 tras superar verify. Los pull requests solo validan.

Renovar los secretos AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY y AWS_SESSION_TOKEN con AWS Details al caducar las credenciales del laboratorio. Mantener el túnel Oracle abierto. El flujo requiere la instancia registrada en Systems Manager, boto3, acceso al bucket y el proyecto Compose existente en /opt/entradas-s8. Verifica el SHA-256, conserva las imágenes anteriores y revierte si falla la comprobación posterior.

[Ejecución verificada](https://github.com/matyanezh-create/entradas-cloud-eft-s9/actions/runs/50448919971) · versión f633203585a79537e4043263ce151cc6e26a9df8
