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

## Stack tecnológico

- Java 21, Spring Boot 4.1 y Maven, en arquitectura monolítica.
- Angular 22 y TypeScript 6.
- PostgreSQL 16 y Redis 8 para el caché de rankings.
- OpenAPI y Swagger UI para documentar la API.
- JUnit para las pruebas del backend.
- Docker y Docker Compose para la instalación local.
