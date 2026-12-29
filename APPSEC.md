# Auditoría AppSec de Radar Laboral

Revisión estática del commit `9ce6d3a`. Las líneas de la tabla corresponden a ese commit. Las pruebas de compilación y de integración de este cambio deben comprobarse en CI o desde una máquina con espacio disponible.

| Severidad | Hallazgo | Ubicación original | Riesgo |
| --- | --- | --- | --- |
| Alta | Identidad de demo con una contraseña pública y sin bloqueo explícito en modo privado | `src/main/java/com/radar/Radar.java:85–93` y `Accounts.java:42–45` | Una base de demo reutilizada podía conservar una identidad conocida. El nombre `demo` queda reservado para la demo. |
| Alta | Login, invitación y recuperación sin límite de solicitudes | `src/main/java/com/radar/Radar.java:61–72` | Intentos repetidos y agotamiento de recursos en autenticación. |
| Media | Consultas HTTP sin paginación o con fan-out por todos los perfiles | `WorkspaceApi.java:68–77,173–206,259–266,311–322` y `AccountApi.java:39–45,99–107` | Acumulación de trabajo, respuestas grandes y latencia. |
| Media | JSON sin límite explícito y validación de CV basada en la extensión | `src/main/resources/application.yml:16–23` y `Resume.java:39–56` | Procesamiento de entradas grandes o incompatibles. |
| Media | Sin política CSP explícita | `src/main/java/com/radar/Radar.java:37–40` | Menor protección frente a ejecución o inclusión de recursos no aprobados en caso de inyección. |
| Media | Buzón de avisos manuales sin cuota por cuenta y destinatario | `WorkspaceApi.java:333–344` | Generación abusiva de mensajes a direcciones de perfil configurables. |
| Baja | Archivos locales de configuración solo parcialmente ignorados | `.gitignore:1–8` | Inclusión accidental de archivos de credenciales. |

Los endpoints revisados consultan el propietario y el rol en el servidor. El superadministrador tiene acceso global a las operaciones que le corresponden, con controles de titularidad más estrictos para ciertos datos del CV y del agente. La aplicación usa JDBC con parámetros, BCrypt de coste 12, tokens CSRF y sesión de 30 minutos. No se identificaron consultas construidas a partir de fragmentos SQL aportados por el cliente ni un origen CORS comodín en la configuración revisada. La aplicación y la API se sirven desde el mismo origen. PostgreSQL no usa un BaaS y el control de acceso se aplica en la capa de aplicación.

## Remediación

- El modo privado bloquea la identidad reservada `demo`. Si se usaba ese nombre para una cuenta privada, un administrador debe migrarla antes de actualizar.
- El filtro limita tráfico por dirección observada por el servidor, acota las claves por minuto, limita JSON a 128 KiB y mantiene cuatro cargas simultáneas por instancia. Se conservan los límites multipart. Los PDF se comprueban por firma y parseo, y los TXT por contenido UTF-8 y caracteres de control.
- Las listas tienen límites y desplazamiento. La vista combinada limita la cantidad de perfiles de cada petición. La búsqueda interactiva evalúa hasta las 1.000 vacantes más recientes, priorizando las privadas del usuario. La selección diaria conserva su revisión del catálogo. La interfaz permite cargar páginas adicionales.
- Se añaden CSP, rechazo de marcos y mensajes HTTP acotados. Spring Security aplica la protección de tipo de contenido. HSTS y cookies Secure se activan al servir HTTPS con la configuración segura. La CSP permite estilos en línea para los componentes y conserva los scripts del propio origen.
- Los avisos manuales tienen un límite de 12 por destinatario por hora y 24 por cuenta en 24 horas. El registro de la postulación puede continuar aunque se alcance esa cuota.

## Checklist antes del despliegue

- [ ] Ejecutar el build de Compose, los tests de Angular y JUnit, y pruebas de sesión, aislamiento entre dos cuentas, OAuth, Swagger y carga/descarga de CV detrás del proxy real.
- [ ] Configurar HTTPS, `SESSION_COOKIE_SECURE=true` y evitar acceso directo al backend. Verificar la señalización de HTTPS y HSTS en el proxy. La cookie CSRF es legible por el cliente por diseño y se mantiene separada de la cookie de sesión HttpOnly.
- [ ] Aplicar límites y protección contra bots en el proxy o WAF. El límite de aplicación es por instancia y usa la IP de conexión, sin confiar en cabeceras de reenvío del cliente. Detrás de un proxy la cuota puede ser compartida. Configurar límites por cliente en el borde.
- [ ] Mantener PostgreSQL en red privada, separar bases de demo y piloto, usar secretos gestionados y verificar la restauración de respaldo.
- [ ] Verificar la titularidad del correo antes de habilitar envíos para un registro abierto. Restringir destinos de agentes y salida de red a servicios aprobados. Revisar secretos en todo el historial y rotar cualquiera que se confirme expuesto.
- [ ] Ejecutar `npm --prefix frontend audit --audit-level=high` y un análisis de composición de software sobre el árbol Maven resuelto y la imagen final. Revisar los avisos antes de aprobar. La inspección de versiones por sí sola no permite certificar ausencia de CVE.

## Dependencias npm

El análisis inicial registró 20 alertas, dos críticas. La actualización compatible de Vite a 7.3.8 y el ajuste del lockfile dejaron 18 alertas (13 medias, cinco altas y ninguna crítica en ese análisis). El control de CI mantiene el umbral alto. Este fue un resultado intermedio antes de actualizar Angular a la versión 22.

## Verificación de la remediación

Angular 22 y TypeScript 6 actualizan el árbol de compilación. Los iconos existentes se sirven desde recursos estáticos locales de Lucide. El análisis npm del lockfile actualizado, incluidas las dependencias de compilación, reportó cero alertas. El control de CI falla desde severidad baja.

El modo privado rechaza la contraseña vacía y la contraseña de PostgreSQL reservada para la demo. Si una instalación privada ya utiliza esa contraseña, cambia primero la contraseña del rol existente en PostgreSQL y actualiza `DATABASE_PASSWORD`. Cambiar solo la variable de Compose no modifica contraseñas de roles en un volumen inicializado.

La actualización dentro de Spring Boot 3.5 incorpora Spring Boot 3.5.16, PDFBox 3.0.8, Springdoc 2.8.17 y versiones corregidas de Tomcat, Jackson, Log4j, PostgreSQL JDBC y Commons Lang. OSV reportó diez coincidencias residuales en Spring Boot, Framework y Security para ese árbol de ejecución. Una coincidencia por versión requiere evaluar si la funcionalidad afectada está presente y accesible.
