# Radar Laboral

Aplicación en español para buscar vacantes con perfiles independientes y dar seguimiento a las postulaciones. Angular se incluye en el JAR y Spring Boot sirve la interfaz, la API y Swagger en el mismo origen. PostgreSQL almacena perfiles, vacantes, seguimiento y notificaciones pendientes.

## Arranque rápido con Docker

Instala Docker Desktop o Docker Engine con Compose v2. Abre en VS Code la carpeta del repositorio y ejecuta en la terminal:

```bash
docker compose up --build -d --wait
```

Abre [http://localhost:3000](http://localhost:3000) y pulsa **Entrar como candidato de prueba**. El primer arranque descarga las imágenes, compila Angular y Java, ejecuta sus pruebas y espera a que PostgreSQL y la aplicación estén listos. En el equipo solo necesitas Docker para este flujo.

```bash
docker compose logs -f app
docker compose down
```

`down` detiene los servicios y conserva los datos en un volumen. Para volver a iniciar la demo, ejecuta `docker compose up -d --wait`. Si el puerto 3000 está ocupado, añade `RADAR_PORT=3001` a un archivo `.env` en la raíz y abre [http://localhost:3001](http://localhost:3001).

### Usar cuentas propias con Docker

Crea un archivo `.env.piloto` con `DEMO=false`, `ADMIN_USERNAME=admin`, una `ADMIN_PASSWORD` de al menos 12 caracteres y una `DATABASE_PASSWORD` propia. Para mantener los datos separados de la demo, usa otro nombre de proyecto y un puerto diferente:

```bash
docker compose --env-file .env.piloto -p radar-piloto up --build -d --wait
```

Añade `RADAR_PORT=3001` a ese archivo si mantienes la demo en ejecución. Inicia sesión con el administrador que configuraste. Guarda el archivo de entorno en privado. PostgreSQL se comunica con la aplicación en la red interna de Compose y la aplicación solo se publica en la interfaz local por defecto.

Los agentes y las integraciones reales son opcionales y se configuran con las variables indicadas más abajo. Para usar Ollama instalado en el equipo, la URL por defecto dentro del contenedor es `http://host.docker.internal:11434`. Ollama debe escuchar en una interfaz alcanzable desde Docker. Para montar la configuración privada de destinos, añade a un archivo `compose.override.yaml`:

```yaml
services:
  app:
    environment:
      AGENT_CONFIG: /run/secrets/radar-agent.json
    volumes:
      - ./agent-config.json:/run/secrets/radar-agent.json:ro
```

## Ejecutar sin Docker

Requiere Java 21, Maven 3.9, Node.js 22 o 24 y una base de datos PostgreSQL existente. Spring crea las tablas al arrancar.

```bash
./scripts/build.sh
export DATABASE_URL=jdbc:postgresql://localhost:5432/radar
export DATABASE_USER=radar
export DATABASE_PASSWORD='<contraseña de PostgreSQL>'
export ADMIN_USERNAME=admin
export ADMIN_PASSWORD='<contraseña de acceso de 12 caracteres o más>'
java -jar target/radar-laboral-1.0.0.jar
```

Abre `http://localhost:3000/` e inicia sesión con la cuenta inicial. `ADMIN_USERNAME` y `ADMIN_PASSWORD` se usan al crear el primer superadministrador. Los cambios posteriores se hacen desde la aplicación. Las contraseñas se almacenan con BCrypt. Para un despliegue remoto, configura HTTPS y `SESSION_COOKIE_SECURE=true`.

### Usuarios y permisos

| Rol | Permisos |
| --- | --- |
| Superadministrador | Consulta los perfiles y el seguimiento de toda la plataforma. Crea usuarios, cambia roles, desactiva cuentas, restablece contraseñas y gestiona el catálogo compartido. Accede a Swagger. |
| Operador de vacantes | Actualiza las fuentes y modera la visibilidad del catálogo compartido. Puede usar su espacio personal de búsqueda. |
| Candidato | Busca vacantes y gestiona sus perfiles, hojas de vida, enlaces privados y postulaciones. |

Desde **Administración → Crear usuario**, asigna un nombre, una contraseña inicial y un rol. Cada usuario puede cambiar su contraseña desde **Configuración**. Cambiar el rol, desactivar una cuenta o cambiar su contraseña invalida las sesiones anteriores de esa cuenta.

Para actualizar una base de datos creada con la versión anterior, usa la misma conexión de PostgreSQL y configura el superadministrador inicial. Los perfiles existentes y las vacantes agregadas manualmente quedan bajo su cuenta. Las postulaciones conservan sus relaciones con esos perfiles y vacantes.

Swagger está en `/swagger-ui/index.html` y el contrato OpenAPI en `/v3/api-docs`. Inicia sesión como superadministrador en el mismo navegador. Para un cliente HTTP, solicita `GET /api/session` y toma la cookie `XSRF-TOKEN`. Envía las credenciales en formato `application/x-www-form-urlencoded` a `POST /api/login` junto con la cookie y el encabezado `X-XSRF-TOKEN`. Conserva la cookie de sesión y consulta de nuevo `GET /api/session` para obtener el token que acompañará las operaciones de escritura.

Para probar con datos ficticios, usa una base de datos de demostración separada y `DEMO=true`. El botón **Entrar como candidato de prueba** usa una cuenta compartida, con dos perfiles ficticios y las integraciones de correo y LinkedIn desactivadas. Usa solo datos de prueba en esta modalidad.

## Flujo de trabajo

1. Crea perfiles como **Desarrollo de software** y **Liderazgo tecnológico**. Cada uno tiene cargos objetivo, análisis de CV, correo, identidad de LinkedIn y postulaciones propios. Cada cuenta administra sus propios perfiles. El catálogo de las fuentes es compartido y los enlaces importados manualmente son privados.
2. Sube un PDF con texto o un TXT de hasta 5 MB. El análisis usa un catálogo local de habilidades. Guarda el nombre del archivo y las habilidades detectadas. Para PDF examina las primeras 30 páginas y los documentos escaneados requieren texto reconocible previamente. La afinidad usa el porcentaje de habilidades del perfil presentes en la oferta y suma hasta 40 puntos si el título coincide con algún cargo objetivo.
3. Explora las vacantes recomendadas, importa un enlace HTTPS con sus datos o busca directamente en LinkedIn con el primer cargo del perfil activo.
4. Para una vacante sin canal habilitado en el agente, completa la postulación en la página original y regístrala con **Ya me postulé**. En el tablero puedes actualizar el estado y las notas cuando recibas una respuesta, entrevista u oferta.
5. Si configuraste SMTP y el perfil tiene correo, la primera postulación registrada como enviada genera una notificación en segundo plano. Los fallos de SMTP se reintentan hasta seis veces con espera creciente.

## Integraciones

| Variable | Uso |
| --- | --- |
| `GREENHOUSE_BOARDS` | Identificadores de bolsas públicas, separados por comas. Las vacantes se actualizan al inicio, cada hora y bajo demanda. |
| `LINKEDIN_CLIENT_ID`, `LINKEDIN_CLIENT_SECRET` | Aplicación con el producto **Sign In with LinkedIn using OpenID Connect** habilitado. |
| `LINKEDIN_REDIRECT_URI` | URL HTTPS pública exacta, registrada en LinkedIn, que termine en `/api/linkedin/callback`. |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT` | Servidor SMTP y puerto. |
| `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | Credenciales SMTP. Si el servidor exige autenticación, usa también `SPRING_MAIL_PROPERTIES_MAIL_SMTP_AUTH=true`. |
| `MAIL_FROM` | Remitente autorizado por tu servidor SMTP. |

La vinculación de LinkedIn obtiene la identidad autorizada y descarta el token una vez consultado el perfil. Para vincular identidades distintas, selecciona la cuenta correspondiente en LinkedIn durante cada flujo de autorización.

Las API documentadas de Apply Connect y Apply with LinkedIn están destinadas a socios de reclutamiento y a los sitios de carrera de empleadores. Por eso el flujo de candidatos usa la búsqueda oficial de LinkedIn y la confirmación manual. El seguimiento de respuestas también se registra desde el tablero.

- [Sign In with LinkedIn using OpenID Connect](https://learn.microsoft.com/en-us/linkedin/consumer/integrations/self-serve/sign-in-with-linkedin-v2)
- [Apply Connect](https://learn.microsoft.com/en-us/linkedin/talent/apply-connect?view=li-lts-unversioned)
- [Greenhouse Job Board API](https://developers.greenhouse.io/job-board.html)

## Piloto para dos personas

Puedes usar la cuenta inicial de superadministrador y configurar `REGISTRATION_INVITE` con un código aleatorio de al menos 24 caracteres para tu compañero. Compártelo en privado. La invitación se consume al crear una cuenta de candidato y queda inutilizada después. Un código nuevo permite una nueva alta. Las cuentas también se pueden crear desde **Administración**. El piloto no incluye cobros.

Para desarrollo local puedes copiar `.env.example` a `.env` y rellenar los valores sin comillas. Spring carga el archivo desde el directorio de arranque y las variables del entorno pueden sobrescribirlo. Mantén las credenciales de producción en el gestor de secretos del despliegue.

Cada usuario puede crear varios perfiles en una sesión. Desde **Mis perfiles → Crear desde hoja de vida**, una carga PDF o TXT crea un perfil y extrae cargos reconocibles y habilidades con reglas locales. Ajusta los cargos y agrega el correo de notificación en **Editar perfil**. El archivo original se usa para el análisis y la base guarda su nombre y las habilidades detectadas.

Configura `GREENHOUSE_BOARDS` con los identificadores de las bolsas oficiales de las empresas que quieras seguir. La selección diaria revisa vacantes activas de esas bolsas y guarda hasta 15 coincidencias por perfil desde 40 puntos de afinidad. Se ejecuta al arrancar y a las 8:15 a. m. en la zona `America/Bogota`. Cambia la programación con `DAILY_CRON` y `DAILY_ZONE`. LinkedIn, Indeed, Google y elempleo.com se ofrecen como accesos de búsqueda externa. Los enlaces de otras fuentes se pueden importar manualmente.

Tras enviar la candidatura en el sitio original, usa **Ya me postulé** para registrarla y generar el aviso SMTP si está configurado. **Postulaciones → Actualizar** conserva los cambios de estado y notas del perfil, incluidos contacto, entrevista, selección y rechazo. Actualiza allí las respuestas que recibas.

Ejecuta `mvn test` para correr las pruebas unitarias JUnit de análisis de hojas de vida y selección diaria.

## Agente de postulación

Configura un modelo de Ollama en la infraestructura del piloto y define `AGENT_MODEL` y `AGENT_MODEL_URL`. El agente usa el modelo para redactar el mensaje con el cargo, descripción, empresa y habilidades detectadas. El destino, las credenciales y los campos del formulario los controla la configuración del servidor. El agente envía el archivo al destino habilitado y el modelo recibe los datos de la oferta y las habilidades.

Define `AGENT_CONFIG` como la ruta absoluta a un JSON privado suministrado por el gestor de secretos. Ejemplo de estructura con valores de muestra.

```json
{
  "mailboxes": {
    "usuario-piloto": {
      "host": "smtp.example.com",
      "port": 587,
      "address": "candidato@example.com",
      "password": "CREDENCIAL_DE_APLICACION"
    }
  },
  "vacancies": {
    "https://jobs.example.com/vacante-1": {
      "channel": "EMAIL",
      "recipient": "reclutamiento@example.com"
    },
    "https://jobs.example.com/vacante-2": {
      "channel": "FORM",
      "endpoint": "https://api.example.com/candidaturas",
      "bearer": "CREDENCIAL_DEL_PORTAL",
      "fields": {
        "name": "full_name",
        "email": "email",
        "resume": "cv_base64",
        "filename": "filename",
        "message": "cover_letter",
        "vacancy": "position"
      }
    }
  }
}
```

Las claves de `vacancies` son los enlaces exactos del catálogo público confirmado. El superadministrador configura solo destinatarios y APIs autorizados por las empresas. El envío SMTP requiere un buzón por usuario con autenticación, STARTTLS y permiso de envío. Para usuarios con acceso exclusivo a formularios, la entrada del buzón puede contener solo `address`, verificada por el administrador. La API de formularios recibe JSON con nombre, correo y hoja de vida en Base64 como campos mínimos. Debe devolver un cuerpo JSON con `accepted: true` y una `reference` no vacía. El conector incluye una clave de idempotencia por intento. Los portales que requieren abrir una cuenta, completar un CAPTCHA, responder preguntas adicionales o firmar un consentimiento quedan para el proceso asistido en el sitio original.

Cada titular activa el agente desde **Mis perfiles → Agente de postulación**, usa su dirección autorizada y adjunta el archivo para envíos. Al desactivar el agente, el adjunto se elimina de la base de datos. El agente consume la selección diaria y registra hasta tres intentos por perfil y seis por cuenta en 24 horas. Un intento con resultado incierto queda en **Revisar entrega** y requiere comprobar el canal antes de volver a postular. Al confirmarse el envío, el sistema registra la postulación y pone en cola un aviso con empresa, cargo y descripción. Configura también el SMTP de avisos descrito arriba para entregar ese correo.

El prototipo guarda el adjunto en PostgreSQL mientras el agente está habilitado. Para el piloto remoto, configura acceso privado a la base, cifrado de almacenamiento y copias, y una conexión PostgreSQL con TLS. Usa un volumen privado para el JSON de secretos. Conecta el modelo por una red privada o HTTPS cuando esté en otra máquina.

## Agente de hojas de vida

Desde **Mis perfiles**, crea un perfil desde un PDF con texto o TXT, o reemplaza el archivo de un perfil propio. La carga abre **Versión ATS** y prepara el borrador en segundo plano. Puedes revisarlo y descargarlo como DOCX o TXT de una columna, con secciones estándar y sin tablas.

Configura `RESUME_MODEL` y `RESUME_MODEL_URL` para usar un modelo Ollama. Si omites estas variables, se usa la configuración del modelo del agente de postulación cuando está presente. El modelo de hojas de vida recibe el texto extraído, incluidos los datos personales escritos en el documento. Conecta Ollama mediante una instancia local o una red privada controlada.

El agente destaca habilidades y hasta tres funciones y tres logros, con prioridad para resultados verificables. Aplica XYZ cuando la fuente describe qué se logró, cómo se midió y qué acción produjo el resultado. Si faltan resultados medibles, conserva los logros cualitativos respaldados por el texto. El servidor descarta funciones o logros sin una cita del original y cifras ausentes de la evidencia. Revisa el borrador antes de usarlo.

La demo y las instalaciones sin modelo generan una versión base con el texto y las habilidades detectadas. También se ofrece la versión base si falla el modelo o si el texto supera 24 000 caracteres. La versión más reciente queda guardada por perfil y se elimina al quitar el análisis. El texto del trabajo pendiente se elimina cuando se genera el borrador o falla el procesamiento. El archivo del agente de postulación conserva su propia autorización. Para usar el borrador en postulaciones automáticas, descarga el TXT y autorízalo como adjunto en el agente de postulación.

## Preferencias de búsqueda por perfil

El formulario de registro por invitación crea la cuenta y el primer perfil en la misma operación. Desde **Mis perfiles → Nuevo perfil manual** puedes crear otro perfil con preferencias distintas. Si lo creas desde una hoja de vida, abre **Configurar búsqueda del perfil** en el borrador ATS. También puedes editar los filtros desde la lista de vacantes.

- **Aspiración salarial mensual.** Indica ambos límites y la moneda (COP, USD o EUR), o déjalos vacíos. El sistema busca rangos que se crucen en la misma moneda.
- **Contrato y modalidad.** Escoge una o varias opciones, como indefinido, prestación de servicios, obra o labor, remoto, híbrido, presencial o por horas.
- **Idioma y mercado.** Puedes escoger inglés o español y varios países o regiones. **Todo el mundo** desactiva la restricción geográfica. **Latinoamérica** admite las vacantes etiquetadas para la región y los países latinoamericanos reconocidos.

Las opciones de un mismo grupo funcionan como alternativas y los grupos activos deben cumplirse juntos. Si un dato requerido falta en la oferta, se excluye de las recomendaciones y del envío automático. El sistema interpreta ubicaciones y modalidades explícitas en el campo de ubicación. Los operadores pueden confirmar datos publicados por el empleador desde **Catálogo público → Editar datos**, y los candidatos pueden indicarlos al agregar vacantes privadas. Las vacantes de ejemplo tienen datos ficticios suficientes para probar comparaciones de salario y mercado. Accede desde **Entrar como candidato de prueba**. No cargues datos reales en la cuenta compartida.

## Idioma de la plataforma

Radar Laboral abre en español. Puedes elegir **Español, English, Português, Français o Italiano** durante el registro por invitación o en **Mis perfiles → Editar perfil → Idioma de la plataforma**. Cada perfil guarda su propia elección. Al activarlo se actualizan los menús, formularios, ayudas, estados, filtros y formatos de número y fecha. Si el perfil se crea desde un archivo, comienza con el idioma de la interfaz activa y puedes cambiarlo al editarlo.

La preferencia de interfaz es independiente del filtro **Idioma de trabajo**. Las descripciones de vacantes, los nombres y notas ingresados por usuarios, los borradores de hoja de vida y las pantallas de servicios externos conservan su idioma original.

Ejecuta `npm --prefix frontend test` para verificar las traducciones y sus marcadores dinámicos.

## Búsqueda conjunta y recuperación sin correo

**Vacantes** muestra por defecto los perfiles propios en una sola lista. Usa **Perfiles de búsqueda** para limitar la vista a uno. Cada oferta conserva los filtros y la afinidad calculados para cada perfil. El selector de perfil superior sigue controlando el idioma de la interfaz y las herramientas de ese perfil. La selección diaria y el seguimiento también pueden consultarse de forma conjunta.

Abre la oferta y selecciona **Perfil para la postulación** antes de ir a la página original. Al terminar, usa **Ya me postulé** para registrarla bajo ese perfil. La postulación manual está disponible aunque se haya agotado el cupo del agente. La automatización conserva un máximo de tres intentos por perfil y seis por cuenta en 24 horas.

Genera y guarda un código en **Configuración → Código de recuperación**. En la pantalla de entrada, **Olvidé mi usuario o contraseña** pide ese código y permite establecer una contraseña nueva y recuperar el nombre de usuario. Tras iniciar sesión puedes consultar los correos de tus perfiles. El código sustituye el anterior, se usa una vez e invalida las sesiones anteriores al recuperar la cuenta. Si no guardaste un código, el superadministrador del piloto puede restablecer tu contraseña. La recuperación está deshabilitada para el usuario compartido de demostración.

## Verificación de los tres agentes

- **Búsqueda.** Radar Laboral importa las bolsas autorizadas y revisa el catálogo por perfil al arrancar y cada día. Con `SEARCH_MODEL` y `SEARCH_MODEL_URL` el modelo Ollama ordena la selección ya filtrada. Por defecto puede reutilizar `AGENT_MODEL` y `AGENT_MODEL_URL`. Solo recibe cargos, habilidades y descripciones de ofertas. Si el modelo está ausente o devuelve datos inválidos, se conserva el orden por afinidad local.
- **Postulación.** Cada perfil autoriza su hoja de vida y el agente intenta hasta tres vacantes por perfil y seis por cuenta dentro de 24 horas. Usa destinos habilitados, evita duplicar vacantes en la misma cuenta y deja registro del resultado. Las autorizaciones anteriores necesitan renovarse para ampliar el cupo. Los intentos fallidos consumen cupo. La persona puede registrar postulaciones manuales adicionales.
- **Hoja de vida.** Genera un borrador ATS al cargar un CV. La reescritura requiere Ollama. Con el modelo desactivado queda disponible una versión base. Los avisos de envío confirmado requieren el SMTP de notificaciones del piloto.
