# Servicio de transferencias salientes — BAF

Servicio de transferencias bancarias salientes (Java 21, Spring Boot 3.5 WebFlux, R2DBC/PostgreSQL, Resilience4j).
Arquitectura hexagonal con DDD táctico mínimo. Diseño completo en [ARQUITECTURA.md](ARQUITECTURA.md); decisiones en
[DECISIONES.md](DECISIONES.md).

## Requisitos
- JDK 21+ y Docker (para ejecutar y para las pruebas de integración, que usan Testcontainers).

## Ejecutar localmente (un comando)
```powershell
docker compose up --build
```
Levanta PostgreSQL, un simulador de la RPI (WireMock, puerto 8089) y el servicio en `http://localhost:8080`.
El esquema y los 8 clientes de ejemplo se cargan solos al arrancar. Sin `.env` se usan secretos locales de desarrollo;
para otros entornos copia `.env.example` a `.env`.

Simulador de la RPI (según los 4 últimos dígitos de `cuenta_destino`): `…0503` → 503 `RPI-NR`; `…0011` → responde a
los 11 s; `…0099` → RECHAZADO; cualquier otra → ACEPTADO en ~600 ms. `GET /rpi/v2/pagos/{ref}` responde 404.

Ejemplo (JWT HS256 con `sub = "CC 1094887321"` firmado con `JWT_SECRET`):
```powershell
curl.exe -X POST http://localhost:8080/v1/transferencias -H "Authorization: Bearer $TOKEN" `
  -H "Idempotency-Key: demo-1" -H "Content-Type: application/json" `
  -d '{"cuenta_origen":"1001-2233-01","banco_destino":"0051","cuenta_destino":"4455667788","documento_destino":"CC 80221453","monto":1000.00,"concepto":"demo"}'
```

## Pruebas
```powershell
.\gradlew.bat test              # unitarias + integración + contrato Pact + concurrencia
.\gradlew.bat performanceTest   # rendimiento del extracto con 1,2 M de movimientos
```
Linux/macOS: `./gradlew test`.

| Tipo | Clases |
|---|---|
| Unitarias (dominio) | `CuentaTest`, `TransferenciaTest`, `EnmascaradoTest` |
| Integración (PostgreSQL real + WireMock) | `TransferenciaApiIT` (las 12 solicitudes del enunciado, escenarios RPI, seguridad), `PersistenciaIT` |
| Concurrencia | `ConcurrenciaIT` (20 débitos simultáneos; misma llave ×10) |
| Contrato | `RpiContractTest` (Pact consumidor → `build/pacts/`) |
| Rendimiento | `MovimientosPerformanceTest` (etiqueta `performance`, solo con `performanceTest`) |

**Docker 29+ con Testcontainers 1.x:** el build fija `api.version=1.44`. Con un Docker antiguo:
`.\gradlew.bat test -PdockerApiVersion=1.41`.

## Variables de entorno
| Variable | Uso |
|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | PostgreSQL (escritura) |
| `DB_HOST_LECTURA` | Host para el pool de lectura (réplica opcional; por defecto `DB_HOST`) |
| `DB_POOL_ESCRITURA` / `DB_POOL_LECTURA` | Tamaño de pools (30 / 10) |
| `JWT_SECRET` | Secreto HS256, mínimo 32 caracteres |
| `DATA_KEY` | Clave AES-256 en Base64 (32 bytes) para cifrar documento/cuenta destino |
| `RPI_URL`, `RPI_USUARIO`, `RPI_CLAVE` | Integración con la RPI |

## Endpoints
- `POST /v1/transferencias` (cabecera `Idempotency-Key`) → 202.
- `GET /v1/transferencias/{id}` → 200.
- `GET /v1/cuentas/{id}/movimientos?desde&hasta&limite&cursor` → paginación keyset: `{movimientos, siguiente_cursor}`.

## Entregables
[ARQUITECTURA.md](ARQUITECTURA.md) · [DECISIONES.md](DECISIONES.md) · [INCIDENTE.md](INCIDENTE.md) ·
[RIESGOS.md](RIESGOS.md) · [GUIA-EXTENSION.md](GUIA-EXTENSION.md)
