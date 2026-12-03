# Guía de extensión: agregar `GET /v1/cuentas/{cuenta_id}/gmf-mes`

Objetivo: devolver el GMF cobrado a una cuenta en un mes (`?mes=2026-11`), solo para su titular. Seguirás las capas de
adentro hacia afuera. **Regla de oro:** las dependencias apuntan hacia el dominio (`infrastructure → application →
domain`); el dominio no importa Spring ni R2DBC.

```
domain            -> reglas y contratos (interfaces)       sin frameworks
application       -> casos de uso (orquestan)              solo depende de domain
infrastructure    -> REST, SQL, RPI, seguridad             implementa los contratos
```

Raíz de paquetes: `src/main/java/com/baf/transferencias`.

## Qué vas a construir
Respuesta: `{ "cuenta_id": "1001-2233-01", "mes": "2026-11", "gmf_total": 12345.00 }`.
Errores: 400 si `mes` no es `AAAA-MM`; 403 si la cuenta no es del solicitante (igual que el extracto).
El GMF ya existe como movimientos de tipo `GMF` (valor negativo); no hay que crear tablas nuevas.

## Paso 1 — Contrato del repositorio (domain)
Archivo `domain/repository/MovimientoRepository.java`: agrega un método, solo la firma.
```java
/** Suma positiva de los movimientos GMF de la cuenta entre dos fechas contables (inclusive). */
Mono<BigDecimal> sumarGmf(String cuentaId, LocalDate desde, LocalDate hasta);
```
Si no hay movimientos debe devolver `BigDecimal.ZERO`, no vacío.

## Paso 2 — Caso de uso (application)
Crea `application/usecase/ConsultarGmfMesUseCase.java`. Copia la estructura de `ConsultarMovimientosUseCase`: valida
parámetros, comprueba titularidad **primero**, luego consulta.
```java
@Service
public class ConsultarGmfMesUseCase {
    public record GmfMes(String cuentaId, YearMonth mes, BigDecimal total) { }

    private final CuentaRepository cuentas;
    private final MovimientoRepository movimientos;

    public ConsultarGmfMesUseCase(CuentaRepository cuentas, MovimientoRepository movimientos) { ... }

    public Mono<GmfMes> ejecutar(DocumentoCliente solicitante, String cuentaId, YearMonth mes) {
        if (mes == null) {
            return Mono.error(new SolicitudInvalidaException("mes es obligatorio (AAAA-MM)"));
        }
        return cuentas.buscarPorId(cuentaId)
                .filter(c -> c.esTitular(solicitante))
                .switchIfEmpty(Mono.error(new AccesoDenegadoException()))
                .then(Mono.defer(() -> movimientos.sumarGmf(cuentaId, mes.atDay(1), mes.atEndOfMonth())))
                .map(total -> new GmfMes(cuentaId, mes, total));
    }
}
```
No uses `WebClient`, `DatabaseClient` ni `ServerRequest` aquí: eso pertenece a infraestructura.

## Paso 3 — SQL (infrastructure/persistence)
Archivo `MovimientoR2dbcRepository.java`: implementa el método con el cliente de **lectura** (`lectura`), que tiene
timeout de 2 s y pool aislado. Usa SIEMPRE parámetros enlazados (`:cuenta`), nunca concatenes texto.
```java
@Override
public Mono<BigDecimal> sumarGmf(String cuentaId, LocalDate desde, LocalDate hasta) {
    return lectura.sql("""
                SELECT COALESCE(-SUM(valor), 0) AS total
                FROM movimientos
                WHERE cuenta_id = :cuenta AND tipo = 'GMF' AND fecha_contable BETWEEN :desde AND :hasta""")
            .bind("cuenta", cuentaId).bind("desde", desde).bind("hasta", hasta)
            .map((row, meta) -> row.get("total", BigDecimal.class))
            .one()
            .onErrorMap(LecturaNoDisponibleException::new);
}
```
(Es el mismo `onErrorMap` que usa `buscarPagina`: cualquier falla del pool de lectura se traduce a 503 + `Retry-After`.) El índice existente
`(cuenta_id, fecha_contable DESC, id DESC)` acota por cuenta y mes; no necesitas índice nuevo para un mes de datos.
En cuentas de recaudo, mide con `EXPLAIN ANALYZE` antes de darlo por bueno.

## Paso 4 — DTO y endpoint (infrastructure/entrypoint/rest)
En `Dtos.java` agrega:
```java
record GmfMesResponse(@JsonProperty("cuenta_id") String cuentaId, String mes,
                      @JsonProperty("gmf_total") BigDecimal gmfTotal) {
    static GmfMesResponse de(ConsultarGmfMesUseCase.GmfMes g) {
        return new GmfMesResponse(g.cuentaId(), g.mes().toString(), g.total());
    }
}
```
En `TransferenciasController.java` inyecta el caso de uso por constructor (campo `gmfMesUseCase`) y agrega:
```java
@GetMapping("/cuentas/{cuentaId}/gmf-mes")
Mono<GmfMesResponse> gmfMes(@AuthenticationPrincipal Jwt jwt, @PathVariable String cuentaId,
                            @RequestParam String mes) {
    return Mono.fromSupplier(() -> YearMonth.parse(mes))      // DateTimeParseException -> 400
            .onErrorMap(DateTimeParseException.class, e -> new SolicitudInvalidaException("mes debe ser AAAA-MM"))
            .flatMap(m -> gmfMesUseCase.ejecutar(documento(jwt), cuentaId, m))
            .map(GmfMesResponse::de);
}
```
**Seguridad:** no hay que tocar `SecurityConfig`; toda ruta fuera de `/actuator/health` exige JWT. El documento sale del
claim `sub` con el método `documento(jwt)` que ya existe en el controlador. Nunca recibas el titular como parámetro.
Los errores se traducen a HTTP en `ManejadorErrores` (`SolicitudInvalidaException` → 400, `AccesoDenegadoException` →
403): no necesitas cambiarlo.

## Paso 5 — Pruebas
1. **Unitaria del caso de uso** (`src/test/.../application/ConsultarGmfMesUseCaseTest`) con Mockito: (a) titular
   correcto devuelve la suma; (b) cuenta ajena → `AccesoDenegadoException` y **nunca** se llama a `sumarGmf`;
   (c) `mes` nulo → `SolicitudInvalidaException`.
2. **Integración** en `TransferenciaApiIT` (copia el patrón de `extractoPaginaConKeyset…`): haz 1 transferencia con GMF y
   comprueba el total; mes sin movimientos → `gmf_total` 0; `mes=2026-13` → 400; token de otro cliente → 403.
3. Ejecuta `.\gradlew.bat test`.

## Checklist antes de abrir el PR
- [ ] El dominio y el caso de uso no importan nada de `org.springframework.r2dbc`, `web`, ni de `infrastructure`.
- [ ] La titularidad se valida antes de consultar datos.
- [ ] Parámetros SQL enlazados; consulta de solo lectura usa el cliente `lectura`.
- [ ] Ningún log imprime documento ni cuenta completos (usa `Enmascarado.ultimos4`).
- [ ] Pruebas nuevas en verde y `gradlew test` completo en verde.
- [ ] Si tu consulta puede tocar millones de filas, la mediste (ver `MovimientosPerformanceTest`).

## Errores frecuentes
- Poner la regla de negocio (cálculo del GMF) en el controlador o en el SQL: va en `Cuenta`.
- Bloquear con `.block()` dentro del flujo reactivo: rompe WebFlux y no hay cómo detectarlo en pruebas simples.
- Devolver el documento o la cuenta destino completos en una respuesta.
- Usar OFFSET para paginar: si necesitas paginar, usa keyset como en `buscarPagina`.
