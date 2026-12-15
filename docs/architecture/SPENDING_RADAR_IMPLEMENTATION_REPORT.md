# Radar de gastos hormiga («Resumen de gastos frecuentes») | Reporte de implementación y pruebas

**Rama:** `feature/spending-radar`, basada en `integration/equio-next` (`f0fb5f5`).

**Documentos de referencia:** [SPENDING_RADAR_SPEC.md](SPENDING_RADAR_SPEC.md) (prevalece en decisiones de producto) y [SPENDING_RADAR_PLAN.md](SPENDING_RADAR_PLAN.md).

**Estado de activación:** todas las banderas de piloto (`app.insights.radar.api-enabled`, `app.insights.radar.generation-enabled`, `app.insights.radar.jev-enabled`, `app.insights.radar.include-email-approved` y `VITE_SPENDING_RADAR_ENABLED`) permanecen **desactivadas por defecto**, y `app.insights.radar.jev-shadow-only` permanece en **`true`** hasta completar calibración reservada.

---

## 1. Análisis del estado inicial del proyecto

Antes de escribir código se verificó el estado real del repositorio en `integration/equio-next`:

- **Base integrada:** la rama contiene Presupuestos/Dashboard (`V17` renovación, `V18` reversión de cierre y reapertura) y el piloto aislado de correo Postal (`V20__create_email_expense_drafts.sql`, `V21__create_postal_delivery_queue.sql`). La versión `V19` queda intencionalmente sin rellenar conforme a [PRODUCT_INTEGRATION.md](PRODUCT_INTEGRATION.md).
- **Seguridad y aislamiento:** 8 tablas privadas protegidas con `ENABLE`/`FORCE ROW LEVEL SECURITY` (`categories`, `movements`, `budgets`, `saving_goals`, `savings_pools`, `savings_pool_transactions`, `email_expense_drafts`, `postal_email_deliveries`), verificadas en `ProductionDatabasePermissionsCheck`, `DatabaseSecurityCheck.java` y `Restore-Database.ps1`. El rol de aplicación (`equio_app`) no tiene `BYPASSRLS` ni permisos de DDL.
- **Límites modulares:** `ArchitectureRulesTest` restringe el acceso a repositorios ajenos y exige colaboración mediante fachadas de servicio. No existía `@Bean Clock` ni un manejador `403` de dominio en `GlobalExceptionHandler`.
- **Frontend:** React 19 + TypeScript + Vite + TanStack Query (`privateQueryKey` y `clearSessionCache`), `check:i18n` estricto sobre `translations.ts` (sin textos ni atributos visibles codificados en JSX), `Sidebar.tsx` sin `overflow-y-auto` en `<nav>` y banderas de piloto estilo `VITE_EMAIL_DRAFTS_ENABLED === 'true'`.
- **Elementos descartados del plan histórico:** no se creó ruta `/insights`, ni análisis al navegar, ni tarjetas financieras en el Dashboard, ni umbral global `P60/P85`, ni regla del 50 %, ni multiplicación mensual × 12, ni detección de suscripciones.

---

## 2. Resumen de lo desarrollado

### 2.1 Migraciones Flyway V22 y V23, RLS y scripts operativos

- **[V23__radar_semantic_scores.sql](../../backend/src/main/resources/db/migration/V23__radar_semantic_scores.sql):** conserva probabilidad principal, segunda probabilidad y confianza. Se ignoran entradas antiguas sin puntuaciones. La huella semántica v2 separa sombra y activo e incluye el contexto filtrado. Se vuelven a evaluar los umbrales al leer. No editar V22 ni reiniciar la base.
- **Acceso al piloto:** con API apagada o lista vacía no se atienden cuentas ni se reclaman trabajos. Se filtra antes del límite del lote y se valida el usuario antes de evaluar y publicar. Antes de reservar cada lote externo se verifica la concesión, el consentimiento, la frecuencia y la revisión de preferencias. Una petición ya enviada no se puede retirar.
- **Minimización:** no se invoca Jev con historial insuficiente o superior al máximo. Los ejemplos se filtran, se deduplican y se incluyen junto con las categorías en la estimación. El usuario puede retirar el permiso aunque el proveedor esté desactivado.

- **[V22__create_spending_radar.sql](../../backend/src/main/resources/db/migration/V22__create_spending_radar.sql):**
  - Añade restricción `UNIQUE (id, user_id)` sobre `movements` para soportar llaves foráneas compuestas con aislamiento por propietario y limpieza en cascada (`ON DELETE CASCADE`).
  - Crea **8 tablas privadas con `ENABLE` y `FORCE ROW LEVEL SECURITY`**, políticas `USING`/`WITH CHECK` sobre `app.current_user_id`, limpieza en cascada al borrar `users` y permisos mínimos para `${app-role}`:
    1. `radar_preferences` (frecuencia, zona IANA, ancla local, límite opcional y unidad, consentimiento Jev, próxima ejecución y versión optimista).
    2. `radar_pattern_states` (identidad opaca `v1_<64-hex>`, tipo `NOTE`/`CATEGORY`, categoría opcional con FK compuesta, silencio, necesario, línea base de última notificación y versión).
    3. `radar_pattern_exclusions` (separaciones confirmadas por el usuario por variante `v1_<64-hex>` o movimiento puntual `mov_<id>`; solo permisos `SELECT, INSERT, DELETE`, sin `UPDATE`).
    4. `radar_semantic_decisions` (caché de decisiones semánticas por cuenta con huellas HMAC versionadas y expiración, sin notas en claro).
    5. `radar_evaluations` (registro de evaluaciones con `UNIQUE (user_id, logical_period_date)` para incluir resultados `NOTIFIED`, `NO_FINDING`, `LEARNING`, `HISTORY_LIMITED` y motivos de descarte sin texto privado).
    6. `radar_notifications` (avisos persistentes con `UNIQUE (user_id, logical_period_date)`, índice de bandeja `(user_id, created_at DESC, id DESC)`, totales del grupo, límite/origen, comparación opcional, escenario anual condicional, estado `ACTIVE`/`CORRECTED`/`WITHDRAWN` y `read_at`; no duplica descripciones de movimientos).
    7. `radar_notification_items` (referencias exactas a `movements(id, user_id) ON DELETE CASCADE` con inclusión y motivo, permitiendo hidratación en vivo sin exponer notas eliminadas).
    8. `radar_user_quota` (contabilidad mensual de tokens estimados/facturados por cuenta).
  - Crea **2 tablas operativas sin datos financieros ni personales** para evitar `BYPASSRLS`:
    - `radar_schedule_index` (únicamente `user_id`, `active`, `next_run_at`, `lease_until`, `lease_token`, `attempts` para descubrir trabajo vencido con `FOR UPDATE SKIP LOCKED` sin leer tablas financieras).
    - `radar_global_quota` (contador agregado mensual global de tokens).
- **Verificadores y restauración actualizados:**
  - `backend/src/main/java/com/equio/backend/shared/config/ProductionDatabasePermissionsCheck.java` y su test: validan por nombre las **16 tablas privadas**, `relrowsecurity`, `relforcerowsecurity`, propietario distinto al rol de ejecución y existencia de políticas activas en `pg_policies`.
  - `backend/scripts/DatabaseSecurityCheck.java`: añade las 8 tablas privadas de Radar a `TENANT_TABLES`, valida políticas en `pg_policies` y verifica `SELECT count(*) = 0` bajo `app.current_user_id = '-1'`.
  - `backend/scripts/DatabaseRoleSetup.java`: registra los permisos mínimos por tabla (incluyendo `SELECT, INSERT, DELETE` en `radar_pattern_exclusions`).
  - `backend/scripts/Restore-Database.ps1`: comprueba las 8 tablas de Radar condicionadas a la presencia de `V22__create_spending_radar.sql` en `flyway_schema_history`, conservando compatibilidad con copias anteriores a `V22`.
  - `.github/workflows/security-ci.yml`: incorpora `SpendingRadarPostgresTest` a la selección explícita de pruebas PostgreSQL en el job `postgres-security`.

### 2.2 Fachadas intermodulares, eventos y arquitectura (`shared`, `transactions`, `emailintake`)

- `shared/config/TimeConfig.java`: registra `@Bean Clock` inyectable (`Clock.systemUTC()`).
- `shared/exceptions/ForbiddenException.java` + `GlobalExceptionHandler.java`: soporte de `403 Forbidden` con contrato de error estándar de Equio y `Cache-Control: no-store`.
- `shared/events/MovementChangedEvent.java` y `CategoryChangedEvent.java`: emitidos desde `CreateMovementServiceImpl` (alta/edición/borrado) y `CategoryServiceImpl` (renombrado) para invalidación inmediata.
- `transactions/repositories/MovementRepository.java` y `MovementQueryService.java`: proyecciones planas acotadas (`findRadarExpenseProjections`, `findRadarExpenseProjectionsBefore`, `findRadarMovementProjectionsByIds`) filtrando `EXPENSE`, `MANUAL` y `amount > 0` con `LEFT JOIN m.category` (sin N+1 ni exposición del repositorio al módulo `insights`).
- `emailintake/repositories/ExpenseDraftRepository.java` y `emailintake/services/EmailDraftProvenanceService.java`: fachada de solo lectura que expone únicamente IDs de movimientos aprobados por el usuario (sin leer cuerpos ni borradores pendientes/descartados), permitiendo excluirlos por defecto hasta validar procedencia.
- `ArchitectureRulesTest.java`: protege el aislamiento de repositorios para `insights` y `emailintake`, y añade la regla `insightsDomainMustStayPureAndIndependent` asegurando que `insights.domain` no depende de Spring, JPA, SQL ni HTTP.

### 2.3 Módulo `insights`: pipeline de siete etapas y API

- **Dominio puro (`insights/domain/`):**
  - `RadarTypes.java`: tipos inmutables, constantes de piloto (`MAX_ELIGIBLE_ROWS = 2000`, `MIN_ELIGIBLE_ROWS = 10`, `MIN_HISTORY_SPAN_DAYS = 14`, `4 compras / 3 fechas / 7 días`, novedad `≥ 2 fechas` y `≥ 25 %`) y cálculo exacto de ventana `[D-89, D]` dividida en 3 bloques inclusivos de 30 días.
  - `SpendingTextNormalizer.java` (Etapa 2): normalización Unicode/mayúsculas/espacios/puntuación, eliminación solo de referencias inequívocas de ticket protegiendo números significativos (`7 Eleven`, `3B`, `250 g`, `2x1`), protección de homógrafos con tilde (`papá`/`papa`, `té`/`te`), rechazo de notas vacías o medios de pago aislados (`Yape`, `Plin`, `Tarjeta`, `Efectivo`) con respaldo por `categoryId`, y marcado de comercios multiproducto (`Tambo`, `Uber`, `Uber Eats`) y productos envasados (`250 g`, `molido`).
  - `CandidateRetriever.java` (Etapa 3): trigramas + distancia de edición normalizada con límite de candidatos léxicos (`5`) y ruta de exploración semántica acotada (`5`) con rotación determinista y conteo de pares omitidos (`skippedPairs`).
  - `RadarEvidenceSanitizer.java`, `SemanticHabitClient.java` y `SemanticMergePolicy.java` (Etapa 4): saneo de PII/correos/tarjetas/URLs y bloqueo de intentos de inyección en notas; vetos previos y posteriores (exclusiones personales, categorías incompatibles, comercios multiproducto, `Uber` vs `Uber Eats`, envasado vs consumo individual); validación de probabilidad, confianza, margen y ambigüedad entre grupos rivales; prevención de encadenamiento transitivo `A≈B, B≈C`; soporte de modo sombra (`jevShadowOnly`).
  - `SpendingPatternAnalyzer.java` (Etapa 5): cálculo exacto en `BigDecimal`, pertenencia única por movimiento, `total = subtotal + excluidos`, soporte de límite personal inclusivo o referencia frecuente completa sin regla del 50 %, estadísticas en sombra (mediana exacta par/impar, percentiles por rango más cercano, MAD con protección `MAD = 0`, corte logarítmico con estabilidad *leave-one-out*), tendencia comparable entre bloques y escenario anual condicional (`suma90d × 365 / 90` solo con hábito actual y `≥ 3` fechas elegibles en cada uno de los dos bloques previos).
  - `RadarCandidateSelector.java` (Etapa 6): separación de confianza e impacto, filtro de silencio y novedad (`≥ 2` fechas nuevas tras `lastNotifiedMaxDate` y `≥ 25,00 %` de variación absoluta comparable sin dividir por cero), y orden explicable que relega patrones marcados como necesarios sin bloquearlos.
  - `RadarCadenceCalculator.java` (Etapa 7): validación estricta de zonas IANA, cadencias semanal (`+7d`), bisemanal (`+14d`) y mensual preservando el ancla (`31 ene → 28/29 feb → 31 mar`), ejecución tras el cierre local (`00:05`) segura ante horario de verano (DST) y recuperación de caídas limitada al período pendiente más reciente (sin ráfagas).
- **Infraestructura, servicios y API (`insights/config`, `infrastructure`, `repositories`, `services`, `controllers`, `dto`):**
  - `RadarProperties.java`: banderas independientes (`api-enabled`, `generation-enabled`, `jev-enabled`, `jev-shadow-only`, `include-email-approved`, `allowed-user-ids`) y límites de cuotas/lotes/concesiones.
  - `JevHabitClient.java`: adaptador HTTP dedicado contra TypeSafe (`/v1/systemone`, timeouts 3s/5s, `Redirect.NEVER`, preguntas `choice` tipadas, validación de distribución de probabilidades, reintento acotado solo en `429`/5xx/red y nunca en `401`/`403`/`400`).
  - `RadarMetrics.java`: métricas agregadas Micrometer (duración, filas analizadas, resultados/descartes, candidatos omitidos, latencia Jev, tokens estimados/facturados, acciones de usuario) sin etiquetas por cuenta ni texto privado.
  - `SpendingRadarRepository.java`: persistencia JDBC parametrizada bajo `RlsContext`, reclamación con `FOR UPDATE SKIP LOCKED` y reserva atómica de cuota de tokens por cuenta y global.
  - `RadarEligibilityService.java`, `RadarSemanticOrchestrator.java`, `RadarEvaluationCoordinator.java`, `RadarInvalidationListener.java`, `RadarEvaluationScheduler.java`, `SpendingRadarService.java`, `RadarIdentityService.java` y `RadarAccessPolicy.java`: flujo transaccional en 3 fases (lectura breve → cómputo/Jev fuera de transacción → revalidación de concesión, versión y huella de datos + escritura atómica), hidratación en vivo de notas/categorías e invalidación inmediata ante edición/borrado de movimientos.
  - `SpendingRadarController.java`: expone el contrato bajo `/api/v1/insights/radar` con `Cache-Control: no-store`, validación estricta de IDs opacos (`^v1_[0-9a-f]{64}$` y `^(v1_[0-9a-f]{64}|mov_[0-9]{1,19})$`) e identidad tomada exclusivamente del principal autenticado:
    - `GET /preferences`, `PATCH /preferences`
    - `GET /notifications?cursor=&limit=`
    - `GET /notifications/{id}?page=&size=`
    - `PUT /notifications/{id}/read`
    - `GET /patterns/preferences`
    - `PUT` / `DELETE /patterns/{patternId}/muted`
    - `PUT` / `DELETE /patterns/{patternId}/necessary`
    - `PUT` / `DELETE /patterns/{patternId}/exclusions/{memberId}`

### 2.4 Interfaz de usuario (`equio_frontend`)

- **Bandeja y campana en navegación autenticada:**
  - `src/features/insights/RadarNotificationBell.tsx` integrado en `src/components/layout/Sidebar.tsx` (añadiendo `overflow-y-auto` en `<nav>` para evitar recorte de perfil/cierre de sesión en portátiles de poca altura). No modifica ninguna tarjeta ni métrica del Dashboard y permanece completamente oculto (sin peticiones HTTP) cuando `VITE_SPENDING_RADAR_ENABLED !== 'true'` o cuando el servidor responde `403`.
  - `RadarNotificationDrawer.tsx`: renderizado con `createPortal(..., document.body)` (evita quedar atrapado en el stacking context `sticky` del `Sidebar`), bandeja paginada (destacando el último pendiente sin marcar todos como leídos al abrir), marcado de lectura en servidor al abrir un detalle (sincronizado entre sesiones), estados explícitos `CORRECTED` (`role="note"`) y `WITHDRAWN`, desglose exacto con subtotal, total completo del grupo, etiquetas de texto explícitas para inclusión/exclusión (no solo color), identificación expresa de grupos solo por categoría, comparación y escenario anual condicionales, acciones **«Son gastos distintos»** (con selector de alcance **Por descripción** vs **Movimiento puntual**, vista previa y confirmación), **«No mostrar este patrón»**, **«Es un gasto habitual necesario»** y **Deshacer**, cierre con `Escape`, retorno de foco al disparador y diseño de una columna sin scroll horizontal en móvil.
- **Preferencias independientes en Ajustes:**
  - `src/features/insights/RadarSettingsSection.tsx` integrado en `src/features/settings/SettingsPage.tsx` bajo *Preferencias*, guardado inmediato e independiente del formulario de datos personales, reversión + *Reintentar* si falla, selector de frecuencia (`Cada dos semanas`, `Semanal`, `Mensual`, `Desactivado`), detección/validación de zona horaria IANA, límite opcional inclusivo **«Considerar compras de hasta…»** con retorno a automático y aviso de incompatibilidad de moneda (con botón directo **«Confirmar en {moneda}»** además de volver a automático), aviso de tratamiento externo + consentimiento Jev, y listas restaurables con manejo explícito de errores/confirmación de *Patrones silenciados*, *Gastos marcados como necesarios* y *Separaciones guardadas*.
- **Caché, errores e i18n:**
  - Dominio `radar` añadido en `src/api/queryCache.ts` con `privateQueryKey`, sin persistencia en `localStorage`/`sessionStorage`, limpieza automática con `clearSessionCache` e invalidación desde `useMovements.ts`, `useCategories.ts` y `EmailDraftsPanel.tsx`.
  - Códigos `RADAR_FEATURE_DISABLED`, `RADAR_PREFERENCES_STALE` y `RADAR_PATTERN_STALE` mapeados en `src/utils/apiError.ts`.
  - Traducciones completas en español e inglés añadidas en `src/i18n/translations.ts` (total 643 claves validadas).

---

## 3. Inventario de archivos creados y modificados

### Archivos creados
- **Base de datos:** `backend/src/main/resources/db/migration/V22__create_spending_radar.sql`
- **Backend (`shared` y `emailintake`):**
  - `backend/src/main/java/com/equio/backend/shared/config/TimeConfig.java`
  - `backend/src/main/java/com/equio/backend/shared/exceptions/ForbiddenException.java`
  - `backend/src/main/java/com/equio/backend/shared/events/MovementChangedEvent.java`
  - `backend/src/main/java/com/equio/backend/shared/events/CategoryChangedEvent.java`
  - `backend/src/main/java/com/equio/backend/emailintake/services/EmailDraftProvenanceService.java`
- **Backend (`insights`):**
  - `backend/src/main/java/com/equio/backend/insights/config/RadarProperties.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/RadarTypes.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/SpendingTextNormalizer.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/CandidateRetriever.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/RadarEvidenceSanitizer.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/SemanticHabitClient.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/SemanticMergePolicy.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/SpendingPatternAnalyzer.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/RadarCandidateSelector.java`
  - `backend/src/main/java/com/equio/backend/insights/domain/RadarCadenceCalculator.java`
  - `backend/src/main/java/com/equio/backend/insights/dto/RadarDtos.java`
  - `backend/src/main/java/com/equio/backend/insights/infrastructure/JevHabitClient.java`
  - `backend/src/main/java/com/equio/backend/insights/infrastructure/RadarMetrics.java`
  - `backend/src/main/java/com/equio/backend/insights/infrastructure/RadarEvaluationScheduler.java`
  - `backend/src/main/java/com/equio/backend/insights/repositories/SpendingRadarRepository.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarAccessPolicy.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarIdentityService.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarEligibilityService.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarSemanticOrchestrator.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarEvaluationCoordinator.java`
  - `backend/src/main/java/com/equio/backend/insights/services/RadarInvalidationListener.java`
  - `backend/src/main/java/com/equio/backend/insights/services/SpendingRadarService.java`
  - `backend/src/main/java/com/equio/backend/insights/controllers/SpendingRadarController.java`
- **Pruebas Backend:**
  - `backend/src/test/java/com/equio/backend/insights/domain/SpendingTextNormalizerTest.java`
  - `backend/src/test/java/com/equio/backend/insights/domain/CandidateRetrieverAndPolicyTest.java`
  - `backend/src/test/java/com/equio/backend/insights/domain/SpendingPatternAnalyzerTest.java`
  - `backend/src/test/java/com/equio/backend/insights/domain/RadarCandidateSelectorTest.java`
  - `backend/src/test/java/com/equio/backend/insights/domain/RadarCadenceCalculatorTest.java`
  - `backend/src/test/java/com/equio/backend/insights/domain/RadarSyntheticEvaluationTest.java`
  - `backend/src/test/java/com/equio/backend/insights/infrastructure/JevHabitClientTest.java`
  - `backend/src/test/java/com/equio/backend/insights/services/RadarSemanticOrchestratorTest.java`
  - `backend/src/test/java/com/equio/backend/insights/services/RadarInvalidationListenerTest.java`
  - `backend/src/test/java/com/equio/backend/insights/services/RadarEvaluationCoordinatorTest.java`
  - `backend/src/test/java/com/equio/backend/insights/services/SpendingRadarServiceTest.java`
  - `backend/src/test/java/com/equio/backend/insights/controllers/SpendingRadarControllerTest.java`
  - `backend/src/test/java/com/equio/backend/integration/SpendingRadarPostgresTest.java`
- **Frontend:**
  - `equio_frontend/src/types/radar.types.ts`
  - `equio_frontend/src/api/radar.api.ts`
  - `equio_frontend/src/hooks/useSpendingRadar.ts`
  - `equio_frontend/src/features/insights/radarFlag.ts`
  - `equio_frontend/src/features/insights/radarFormatters.ts`
  - `equio_frontend/src/features/insights/radarFormatters.test.ts`
  - `equio_frontend/src/features/insights/RadarNotificationBell.tsx`
  - `equio_frontend/src/features/insights/RadarNotificationDrawer.tsx`
  - `equio_frontend/src/features/insights/RadarSettingsSection.tsx`
  - `equio_frontend/e2e/spending-radar.spec.ts`
- **Documentación:** `docs/architecture/SPENDING_RADAR_IMPLEMENTATION_REPORT.md`

### Archivos modificados
- `.github/workflows/security-ci.yml`
- `backend/scripts/DatabaseRoleSetup.java`
- `backend/scripts/DatabaseSecurityCheck.java`
- `backend/scripts/Restore-Database.ps1`
- `backend/src/main/java/com/equio/backend/emailintake/repositories/ExpenseDraftRepository.java`
- `backend/src/main/java/com/equio/backend/shared/config/ProductionDatabasePermissionsCheck.java`
- `backend/src/main/java/com/equio/backend/shared/exceptions/GlobalExceptionHandler.java`
- `backend/src/main/java/com/equio/backend/transactions/repositories/MovementRepository.java`
- `backend/src/main/java/com/equio/backend/transactions/services/CategoryServiceImpl.java`
- `backend/src/main/java/com/equio/backend/transactions/services/CreateMovementServiceImpl.java`
- `backend/src/main/java/com/equio/backend/transactions/services/MovementQueryService.java`
- `backend/src/main/resources/application.yaml`
- `backend/src/test/java/com/equio/backend/ArchitectureRulesTest.java`
- `backend/src/test/java/com/equio/backend/shared/config/ProductionDatabasePermissionsCheckTest.java`
- `backend/src/test/resources/application-test.yaml`
- `equio_frontend/playwright.config.ts`
- `equio_frontend/src/api/queryCache.ts`
- `equio_frontend/src/api/queryCache.test.ts`
- `equio_frontend/src/components/layout/Sidebar.tsx`
- `equio_frontend/src/features/history/EmailDraftsPanel.tsx`
- `equio_frontend/src/features/settings/SettingsPage.tsx`
- `equio_frontend/src/hooks/useCategories.ts`
- `equio_frontend/src/hooks/useMovements.ts`
- `equio_frontend/src/i18n/translations.ts`
- `equio_frontend/src/utils/apiError.ts`

---

## 4. Pruebas ejecutadas y evidencia

| Suite / Comando | Alcance verificado | Resultado |
| --- | --- | --- |
| `backend`: `.\mvnw.cmd --batch-mode test` | 49 clases de prueba (Java 21.0.11). Incluye `ArchitectureRulesTest` (6), `BackendApplicationTests` (2), `ProductionDatabasePermissionsCheckTest` (3), `SpendingTextNormalizerTest` (4), `CandidateRetrieverAndPolicyTest` (4), `SpendingPatternAnalyzerTest` (7), `RadarCandidateSelectorTest` (2), `RadarCadenceCalculatorTest` (3), `JevHabitClientTest` (3), `RadarSyntheticEvaluationTest` (1), `RadarSemanticOrchestratorTest` (3), `RadarInvalidationListenerTest` (3), `RadarEvaluationCoordinatorTest` (3), `SpendingRadarServiceTest` (4), `SpendingRadarControllerTest` (5) y todas las regresiones existentes de Presupuestos, Dashboard, Ahorros, Correo y Seguridad. | **PASS** — `180` ejecutadas, `0` fallos, `0` errores, `10` omitidas (integración PostgreSQL bajo `TEST_PG_JOBS=true`). |
| `backend`: `.\mvnw.cmd --batch-mode package -DskipTests` | Empaquetado JAR ejecutable Spring Boot `backend-0.0.1-SNAPSHOT.jar`. | **PASS** |
| `equio_frontend`: `npx playwright test e2e/spending-radar.spec.ts` (Chromium vivo contra backend desechable `test` + Vite con `VITE_SPENDING_RADAR_ENABLED=true`) | Inicio de sesión real, campana con badge de no leídos, apertura de drawer vía portal sobre el Dashboard, detalle exacto (`104.00`, `Excluido (supera tu límite)`), separación «Son gastos distintos», aviso `CORRECTED`, marcado «Es un gasto habitual necesario», silencio «No mostrar este patrón», cierre con `Escape`, restauración desde Ajustes, ausencia de fugas en Web Storage y aislamiento de caché al cambiar de cuenta. Durante la prueba viva se detectaron y corrigieron: (1) stacking context del drawer dentro del `<aside sticky>` (corregido con `createPortal`), (2) doble `role="status"` simultáneo con el aviso `CORRECTED` (cambiado a `role="note"`), y (3) captura de errores en botones «Restaurar» de Ajustes. | **PASS** (`1/1` en Chromium, 6,5 s) |
| `equio_frontend`: `npm run lint` | ESLint sobre todo el frontend (Node v24.20.0). | **PASS** (0 errores) |
| `equio_frontend`: `npm run check:i18n` | Paridad ES/EN, interpolaciones y ausencia de textos/atributos hardcodeados. | **PASS** (`643` claves en `es`/`en`) |
| `equio_frontend`: `npm run test` | Vitest (`queryCache.test.ts`, `radarFormatters.test.ts` y 10 suites existentes). | **PASS** (`12` archivos, `46` pruebas) |
| `equio_frontend`: `VITE_API_BASE_URL=https://api.example.test/api/v1 npm run build` | Compilación TypeScript (`tsc -b`) y empaquetado Vite + verificación de artefactos Cloudflare (`dist/_headers`, CSP, `! Cache-Control`, ausencia de `_redirects` y `404.html`). | **PASS** |
| Raíz: `node --test .github/scripts/monitor-production.test.mjs .github/scripts/load-smoke.test.mjs` | Regresión de scripts operativos de monitoreo y carga acotada. | **PASS** (`5` pruebas) |

### Notas sobre la evaluación sintética (`RadarSyntheticEvaluationTest`)
- Se ejecutó un conjunto determinista de **5.000 movimientos sintéticos** (100 perfiles ES/EN) y **1.000 pares etiquetados** comparando **Motor A** (coincidencia exacta), **Motor B** (similitud léxica) y **Motor C** (reglas + Jev simulado + vetos).
- Invariantes confirmados: **0 discrepancias de sumas**, **0 movimientos duplicados entre grupos**, recuperación superior en variantes divididas con controles negativos protegidos (`Café molido 250 g` vs `Cafecito para llevar`, `Uber` vs `Uber Eats`, `Tambo`, `Yape`, `Papá`/`Papa`).
- **Límite metodológico explícito:** las respuestas del proveedor en esta prueba son simuladas; no demuestran precisión semántica real en población humana ni sustituyen el ensayo autorizado con datos reservados antes de desactivar `jev-shadow-only`.

---

## 5. Omisiones y pendientes antes de abrir piloto

1. **Validación local adicional (15/12/2026):** PostgreSQL 18 desechable, Flyway hasta V23, DatabaseRoleSetup y DatabaseSecurityCheck correctos. Pasaron 55 pruebas seleccionadas de backend (insights, SpendingRadarPostgresTest, ArchitectureRulesTest y ProductionDatabasePermissionsCheckTest), incluida la recuperación de puntuaciones bajo RLS. Frontend: lint, 644 claves ES/EN, 46 pruebas, build y un recorrido Chromium con autenticación local y respuestas simuladas del Radar, incluida la revocación sin proveedor. Pendiente ejecutar CI completa en PostgreSQL 17, comprobar restauración y verificar el recorrido sin simulaciones en staging.
2. **Privacidad y calibración de Jev:** mantener `APP_INSIGHTS_RADAR_JEV_ENABLED=false` y `APP_INSIGHTS_RADAR_JEV_SHADOW_ONLY=true` hasta confirmar retención, región, consentimiento legal, tarifa vigente y resultados medidos sobre corpus reservado con revisores independientes.
3. **Inclusión de gastos aprobados por correo:** mantener `APP_INSIGHTS_RADAR_INCLUDE_EMAIL_APPROVED=false` hasta validar en piloto la cobertura de duplicados y monedas de correo.

---

## 6. Activación controlada y procedimiento de reversión

- **Activación progresiva en piloto (sin cambios de código):**
  1. Verificar que Flyway aplicó V22 y V23 y que `DatabaseSecurityCheck.java` pasa con rol de aplicación.
  2. Activar primero `APP_INSIGHTS_RADAR_API_ENABLED=true`, configurar `APP_INSIGHTS_RADAR_ALLOWED_USER_IDS` con IDs numéricos de cuentas voluntarias separados por comas (vacío deniega a todos) y publicar el frontend con `VITE_SPENDING_RADAR_ENABLED=true`.
  3. Habilitar `APP_INSIGHTS_RADAR_GENERATION_ENABLED=true` manteniendo `APP_INSIGHTS_RADAR_JEV_ENABLED=false` (referencia local segura) o `APP_INSIGHTS_RADAR_JEV_SHADOW_ONLY=true` si se aprueba ensayo en sombra.
- **Reversión inmediata:**
  1. Apagar `APP_INSIGHTS_RADAR_JEV_ENABLED=false` (detiene cualquier llamada externa).
  2. Apagar `APP_INSIGHTS_RADAR_GENERATION_ENABLED=false` (detiene nuevas evaluaciones sin afectar movimientos).
  3. Si existe riesgo de aislamiento o interfaz, apagar `APP_INSIGHTS_RADAR_API_ENABLED=false` (API responde `403`) y `VITE_SPENDING_RADAR_ENABLED=false`.
  4. **No eliminar tablas ni alterar `flyway_schema_history` manualmente.**
