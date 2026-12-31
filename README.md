# Radar Laboral

Radar Laboral ayuda a organizar la búsqueda de empleo desde una sola cuenta. Puedes crear varios perfiles con hojas de vida y filtros propios, consultar vacantes y seguir el estado de tus postulaciones. Con las integraciones configuradas, sus agentes pueden buscar oportunidades, ayudar a postular y preparar una versión del CV compatible con ATS.

## Instalación local

1. Instala Docker Desktop o Docker Engine con Docker Compose v2. Inicia Docker.
2. Clona el repositorio y entra en la carpeta del proyecto.

   ```bash
   git clone https://github.com/Jhoven-Montealegre10/radar-laboral.git
   cd radar-laboral
   ```

3. Compila e inicia la aplicación y PostgreSQL.

   ```bash
   docker compose up --build -d --wait
   ```

4. Abre [http://localhost:3000](http://localhost:3000). El primer arranque puede tardar unos minutos.
   Docker Compose inicia Redis para acelerar consultas repetidas de vacantes. Si quieres ejecutar la aplicación sin usar el caché, configura `MATCH_CACHE_ENABLED=false` en tu archivo `.env` local.

5. Para detener la aplicación y conservar los datos locales, ejecuta `docker compose down`.

## Cómo usarla

1. Pulsa **Entrar como candidato de prueba** o inicia sesión con el usuario `demo` y la contraseña `RadarDemo-2026`. Esta cuenta pública tiene acceso de candidato a la aplicación de prueba. Usa solo datos ficticios. Antes de pasar a producción, desactiva el modo demo y elimina la cuenta de prueba o cambia su contraseña si la conservas en un entorno de pruebas separado.
2. En **Perfiles**, crea un perfil por cada tipo de cargo que te interesa, carga tu hoja de vida y define filtros como sueldo, contrato, modalidad, idioma y país.
3. En **Vacantes**, consulta las oportunidades de tus perfiles y guarda las que te interesen.
4. En **Seguimiento**, revisa y actualiza el estado de tus postulaciones.

## Configurar la IA con Ollama

La demo permite probar perfiles, vacantes y seguimiento con datos ficticios. Para usar un modelo, inicia una instalación privada separada de la demo.

1. Instala [Ollama](https://ollama.com/download) en el equipo que ejecuta Docker. Inicia Ollama y descarga el modelo. Como punto de partida para CV en español, usa `qwen2.5:7b`. Si el equipo tiene poca memoria, prueba `qwen2.5:3b` y revisa la calidad de los resultados.
   
   ```bash
   ollama pull qwen2.5:7b
   ollama list
   ```

2. Crea un archivo privado `.env.piloto` con `DEMO=false`, `RADAR_PORT=3001`, `AGENT_MODEL=qwen2.5:7b`, un `ADMIN_USERNAME` propio, una `ADMIN_PASSWORD` de al menos 12 caracteres y una `DATABASE_PASSWORD` distinta de la demo. El valor de `AGENT_MODEL` debe coincidir con el nombre de `ollama list`. Guarda las credenciales fuera de Git.
3. Docker usa `http://host.docker.internal:11434` para comunicarse con Ollama. Si en Linux el contenedor no puede conectarse, configura `OLLAMA_HOST` para que Ollama escuche en una interfaz alcanzable desde Docker y restringe el puerto a la red local necesaria. Para un servidor Ollama privado ya instalado, configura su URL en `AGENT_MODEL_URL`.
4. Arranca el piloto con una base separada. Entra en [http://localhost:3001](http://localhost:3001) con tu cuenta inicial. Usa un CV ficticio para comprobar la generación ATS antes de trabajar con documentos reales.

   ```bash
   docker compose --env-file .env.piloto -p radar-piloto up --build -d --wait
   ```

5. Para importar vacantes reales, configura fuentes autorizadas, por ejemplo tableros públicos compatibles en `GREENHOUSE_BOARDS`. Los envíos reales requieren configurar el canal correspondiente y autorizar su uso por perfil. Revisa el borrador, las vacantes y las postulaciones de prueba antes de activar envíos.

## Fuentes de vacantes y postulaciones

Además de Greenhouse, puedes configurar feeds autorizados para LinkedIn, Indeed, Tip Jobs y Computrabajo con `LINKEDIN_JOB_FEED_URL`, `INDEED_JOB_FEED_URL`, `TIPJOBS_JOB_FEED_URL` y `COMPUTRABAJO_JOB_FEED_URL`. Usa HTTPS. Si el operador del feed exige un token Bearer, configura la variable correspondiente terminada en `_JOB_FEED_TOKEN` en el entorno privado.

Esas variables apuntan a un feed propio o de un socio autorizado, con un snapshot completo y este contrato JSON. El conector conserva el último snapshot cuando el feed devuelve error. Un snapshot vacío válido retira los anuncios de esa fuente. El OAuth de LinkedIn asocia la identidad a un perfil. La lectura de vacantes usa el feed autorizado.

```json
{"jobs":[{"title":"Desarrollador Java","company":"Empresa","location":"Bogotá","description":"Descripción de la vacante","url":"https://empleo.ejemplo.com/vacantes/123"}]}
```

El agente puede realizar hasta 20 intentos por cuenta cada 24 horas. Los perfiles con autorizaciones anteriores conservan su límite previo hasta renovar el consentimiento. Para autorizar distintos buzones de postulación en una cuenta, usa claves `usuario:correo` en `mailboxes` del archivo privado del agente y selecciona el correo correspondiente en cada perfil. Cada envío requiere un destino autorizado para esa vacante.

## Despliegue en servidor

1. Copia `deploy/production.env.example` como `.env.prod`, limita sus permisos a `600` y completa las contraseñas privadas. En el primer arranque, configura la contraseña del superadministrador. Usa un proyecto Compose separado del piloto.
2. Si usas Caddy en el host, adapta `deploy/Caddyfile.example` con el dominio real. El proxy publica HTTPS y se comunica con la aplicación por `127.0.0.1:3000`.
3. Inicia los servicios desde la raíz del repositorio.

   ```bash
   docker compose --env-file .env.prod -p radar-prod \
     -f compose.yaml -f compose.production.yaml up --build -d --wait
   ```

   El archivo de producción exige una contraseña de PostgreSQL, desactiva la demo, activa cookies seguras y configura el reinicio de los tres servicios. Si reutilizas un volumen, cambiar la variable de entorno no cambia por sí solo la contraseña del rol de PostgreSQL.

## Alertas de observabilidad

En una instalación privada, configura `OBSERVABILITY_ALERT_TO` con el correo del responsable y completa `MAIL_FROM` y las variables SMTP del proveedor en tu archivo privado de entorno. Entra como superadministrador, abre **Observabilidad** y pulsa **Enviar alerta de prueba**. El panel muestra si el correo está pendiente, se envió o agotó los reintentos. Las alertas se agrupan por categoría en bloques de 30 minutos y el historial se conserva 30 días.

Configura también un monitor externo de disponibilidad por HTTPS con su propio canal de correo. Puede comprobar `/api/session` para detectar que el sitio dejó de responder mientras Radar Laboral está detenido o el servidor está inaccesible.

## Stack tecnológico

- Java 21, Spring Boot 4.1 y Maven, en arquitectura monolítica.
- Angular 22 y TypeScript 6.
- PostgreSQL 16 y Redis 8 para el caché de rankings.
- OpenAPI y Swagger UI para documentar la API.
- JUnit para las pruebas del backend.
- Docker y Docker Compose para la instalación local. Ollama para ejecutar el modelo.
