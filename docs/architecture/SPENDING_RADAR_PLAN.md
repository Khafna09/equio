# Plan de implementación: Radar de gastos hormiga

**Estado: antecedente de diseño, no implementar desde esta versión.** Se conservan las observaciones y ejemplos originales. La [especificación consolidada del Radar](SPENDING_RADAR_SPEC.md) sustituye las decisiones anteriores sobre umbrales, agrupación, interfaz y entrega.

## 1. Objetivo y alcance

Mostrar al usuario qué gastos de importe relativamente bajo se repiten y cuánto suman, usando únicamente los movimientos que ya registró en Equio. El Radar es informativo: nunca crea, cambia, reclasifica ni elimina movimientos, y no altera saldos, presupuestos ni metas.

- **Primera versión:** ruta autenticada `/insights`, entrada «Radar» en la navegación, hallazgos de los últimos 30 días, detalle de movimientos, estimación anual cuando haya evidencia suficiente y opción reversible de ocultar patrones.
- **Fuera de alcance:** suscripciones y cobros recurrentes, correo, IA externa, notificaciones, comparativas con metas y cambios al Dashboard. Un resumen del Dashboard se evaluará por separado si el Radar demuestra utilidad.
- **Operación:** disponible para todos, sin proveedores ni tareas programadas adicionales. Usa capacidad de la aplicación y PostgreSQL existentes; el costo incremental de cómputo debe medirse, no asumirse cero.

## 2. Experiencia de uso

1. El usuario abre **Radar**. La pantalla indica que analiza sus gastos registrados y muestra el rango de fechas. No requiere configurar un presupuesto ni añadir notas retroactivamente.
2. Ve los patrones ordenados por importe real acumulado en los últimos 30 días. Por ejemplo: **«Café · 8 compras · S/ 76 en los últimos 30 días»**. Si los movimientos no tienen nota, se muestra **«8 gastos pequeños sin nota en Transporte»**, sin inferir comercio ni motivo.
3. Al expandir un patrón, ve fecha, importe y nota o categoría de los movimientos que explican el total. No aparece un mismo movimiento en dos patrones.
4. Puede elegir **«No mostrar este patrón»** y restaurarlo desde **«Patrones ocultos»**. Ocultarlo no cambia el historial ni las estadísticas financieras. Si la operación falla, el patrón no desaparece y se ofrece reintentar.
5. Se distinguen carga, error, historial insuficiente, historial demasiado voluminoso para el análisis inicial y ausencia de patrones. Si todos están ocultos, se ofrece restaurarlos. Los movimientos sin nota ni categoría siguen en Historial aunque Radar no pueda agruparlos.

La vista no tiene pestañas. Debe funcionar con teclado, foco visible, estados anunciados cuando corresponda, contraste AA en claro y oscuro y textos completos en español e inglés. Importes, fechas y plurales siguen los formateadores de Equio; la interfaz no afirma que un gasto sea innecesario ni que el usuario vaya a ahorrar el importe proyectado.

## 3. Motor de detección

### 3.1 Datos y ventanas

- Consultar hasta los últimos **90 días calendario** del usuario autenticado, incluido hoy, utilizando el mismo criterio de fecha local que Historial y un `Clock` inyectable. Guardar en el contrato de respuesta el inicio y fin del período mostrado; excluir gastos con fecha posterior a hoy.
- Seleccionar solo movimientos `EXPENSE` de origen `MANUAL` con importe positivo. Esto excluye aportes/retiros de metas y transferencias internas conocidas por el modelo actual. Los gastos manuales sin nota ni categoría cuentan para la distribución de importes, pero no generan un patrón.
- Obtener una proyección plana con `id`, fecha, importe, nota y categoría opcional; evitar consultas por cada categoría o movimiento. Ordenar por `date DESC, id DESC`; reutilizar como punto de partida `idx_movements_user_date_id` (`V16`).
- Leer como máximo **2.001 filas**: 2.000 analizables y una para detectar desborde. Si hay desborde, devolver `HISTORY_LIMITED` sin presentar muestras sesgadas como totales completos ni emitir proyecciones. Medir este caso antes de invertir en agregación adicional.
- Devolver `LEARNING` si hay menos de **10 gastos elegibles** o si entre el primero y el último hay menos de **14 días** de diferencia. No afirmar que se observó actividad en todos los días intermedios.

### 3.2 Importe y repetición

- Calcular percentiles de los importes positivos de los 90 días, con orden ascendente y rango más cercano (`ceil(p × n)`). Como umbral inicial, usar `min(P60 × 1,15; P85 × 0,80)`. El corte superior exige contraste con importes mayores; una colección con montos casi iguales puede no producir hallazgos. Es una regla conservadora a calibrar con ejemplos, no una definición universal de gasto pequeño.
- Aplicar el umbral **a cada movimiento**, no al promedio del grupo: una compra grande no entra en el total aunque tenga la misma nota que otras pequeñas. Comparar importes con `BigDecimal`. No usar el presupuesto ni la moneda seleccionada en Ajustes para recalcular umbrales, dado que cambiar el formato no convierte los importes registrados.
- Un patrón se muestra si cumple **4 movimientos en los últimos 30 días**, en **3 fechas distintas** y con **7 días o más entre la primera y la última**. Esto evita que un lote de compras de un fin de semana se presente como hábito. Mantener estos valores como constantes internas con pruebas de borde, no como ajustes para el usuario.

### 3.3 Agrupación y etiqueta

- **Con nota útil:** clave por coincidencia exacta tras normalizar mayúsculas, tildes, espacios y puntuación, con un mapa pequeño de variantes inequívocas (`café`, `cafés`, `cafecito`). Conservar números con significado; quitar solo referencias identificables de ticket, no cualquier número. No fusionar por similitud difusa, prefijos, medio de pago ni marcas supuestamente equivalentes.
- **Sin nota útil y con categoría:** clave separada por ID de categoría, no por nombre. Una nota reducida a un medio de pago genérico no identifica un comercio. Renombrar una categoría cambia su etiqueta, no su identidad ni el estado de ocultación.
- **Sin nota útil ni categoría:** no agrupar. La regla precede al cálculo de totales por patrón, por lo que un mismo movimiento solo puede tener una clave.
- Mostrar una nota representativa del grupo (más frecuente y, en empate, la más reciente), o el nombre actual de la categoría; nunca mostrar la clave técnica. Renderizar las notas como texto, sin interpretar HTML.

### 3.4 Total observado y estimación anual

- Para cada patrón, sumar exclusivamente sus movimientos elegibles de los últimos 30 días y devolver frecuencia y detalle. El total del Radar suma **solo los patrones visibles**, no todo el gasto del usuario. Orden determinista por importe descendente y, en empate, por ID de patrón.
- Mostrar una estimación anual **solo** si el patrón cumple la misma regla de repetición en cada uno de los tres bloques consecutivos de 30 días. Usar el promedio de esos tres totales multiplicado por 12 y redondear solo para mostrar. Ejemplo: con S/ 76 en cada bloque, **«Si se mantiene este ritmo, unos S/ 912 al año»**. Si solo hay un mes de evidencia o un pico aislado, mostrar el total observado sin extrapolar.

## 4. Backend, API y seguridad

| Componente | Cambio planificado |
| --- | --- |
| `transactions/repositories/MovementRepository.java` y `transactions/services/MovementQueryService.java` | Consulta acotada y fachada de lectura con una proyección para Radar. No modificar contratos de Historial ni permitir acceso directo desde Radar al repositorio de movimientos. |
| `insights/services/SpendingTextNormalizer.java` y `SpendingPatternAnalyzer.java` | Normalización, agrupación y cálculo deterministas. El analizador recibe datos y fecha de referencia; no usa repositorios, HTTP ni configuración global de idioma. |
| `insights/services/SpendingInsightsService.java` | Orquesta lectura bajo demanda, aplica el `RlsContext` dentro de la transacción de solo lectura, combina patrones y preferencias del usuario y arma los DTO. |
| `insights/controllers/SpendingInsightsController.java` | Endpoints autenticados, con identidad obtenida del principal y errores siguiendo el contrato actual de Equio. Nunca aceptar `userId` en el cliente como criterio de pertenencia. |
| `ArchitectureRulesTest.java` | Añadir `insights` a las reglas existentes de acceso a repositorios de otros módulos. |

### 4.1 Contrato HTTP

| Método y ruta | Resultado |
| --- | --- |
| `GET /api/v1/insights/spending-patterns` | Estado (`LEARNING`, `READY` o `HISTORY_LIMITED`), período, total visible, patrones con importe, frecuencia, movimientos y proyección si corresponde, más preferencias ocultas. `READY` con lista vacía es un resultado válido, no un error. |
| `PUT /api/v1/insights/preferences/{patternId}` | Oculta un patrón reconocido en los hallazgos calculados para el usuario autenticado. Idempotente: repetir la petición sobre un patrón ya oculto no crea duplicados. Ante ID del dominio correcto pero no visible ni asociado al usuario, devolver `404`. |
| `DELETE /api/v1/insights/preferences/{patternId}` | Restaura el patrón eliminando la preferencia del usuario; repetición segura sin indicar si existe una preferencia ajena. No requiere que el patrón siga cumpliendo el umbral. |

Validar el formato del ID y aplicar autenticación, CSRF y manejo de errores según los mecanismos existentes. No guardar resultados en caché HTTP compartida ni registrar notas, montos, IDs de patrones o contenido de respuestas en logs de aplicación. Habilitar métricas agregadas de latencia, filas analizadas y desbordes sin etiquetas por usuario.

### 4.2 Persistencia y migración

- Crear una sola tabla, `spending_pattern_preferences`, con `user_id`, `pattern_id` y `hidden_at`; clave primaria compuesta `(user_id, pattern_id)`, FK de usuario con limpieza al borrar la cuenta y validación de longitud/formato del ID. La fila significa «oculto»: no hace falta un enum ni guardar listas de movimientos, etiquetas o notas.
- Calcular `pattern_id` con `SensitiveDataHasher` existente (HMAC con prefijo versionado y dominio `spending-radar`, ID de usuario y clave canónica). No crear secretos adicionales. Un cambio de clave o normalizador puede desvincular preferencias; no cambiar esas reglas sin revisar compatibilidad y documentar el efecto. Para ocultos que ya no pueden etiquetarse con el historial actual, mostrar un rótulo neutro con fecha de ocultación y la opción de restaurar.
- Usar `ENABLE` y `FORCE ROW LEVEL SECURITY` con filtros `USING` y `WITH CHECK` sobre `app.current_user_id`, más permisos explícitos de `SELECT`, `INSERT` y `DELETE` para el rol de aplicación. Probar con el rol real, no con el propietario de las tablas.
- Actualizar `ProductionDatabasePermissionsCheck` y su test, `backend/scripts/DatabaseSecurityCheck.java`, `backend/scripts/Restore-Database.ps1` y cualquier verificación del job `postgres-security` que enumere tablas. En la base limpia de esta rama se pasa de **6 a 7** tablas protegidas; verificar la nueva tabla por nombre y sus políticas, no solo el conteo.
- Reservar `V20__create_spending_pattern_preferences.sql` **solo si sigue libre** al implementar. La rama tiene un `V18` de reversión de cierres; el staging de correos aplicó un `V18` distinto y su `V19`. Saltar a `V20` no reconcilia esos historiales. Usar PostgreSQL aislado para desarrollo y validación; no ejecutar Flyway contra aquel staging ni editar migraciones aplicadas.

## 5. Frontend y recálculo

- Añadir `src/types/insights.types.ts`, `src/api/insights.api.ts`, `src/hooks/useSpendingInsights.ts` y `src/features/insights/SpendingInsightsPage.tsx` dentro de `equio_frontend`.
- Registrar `/insights` en el árbol autenticado de `App.tsx`, la entrada «Radar» en `Sidebar.tsx` y los textos en `src/i18n/translations.ts`. La navegación no dispara solicitudes: el análisis comienza al abrir la vista.
- Añadir dominio `insights` al `queryCache.ts`, con clave privada de sesión y `staleTime` inicial de 5 minutos. Usar la limpieza de caché existente al cerrar sesión. Invalidar tras crear, editar o eliminar gastos, y tras editar o eliminar categorías que cambien las etiquetas o agrupaciones. Ocultar/restaurar también invalida el análisis; no acoplarlo a metas ni presupuestos.
- Mostrar el cambio tras confirmación del servidor; deshabilitar solo la acción en curso y preservar el foco. No guardar datos del Radar en `localStorage` o `sessionStorage`.

## 6. Implementación y verificación

| Orden | Trabajo | Evidencia esperada |
| --- | --- | --- |
| 1 | Implementar consulta, normalizador y motor puro. | JUnit: tildes, variantes distintas, fechas futuras, días consecutivos de fin de semana, pocas observaciones, importes homogéneos, compra grande con la misma nota, categorías opcionales, proyección y límite de filas. |
| 2 | Añadir preferencia, API y aislamiento. | PostgreSQL desechable: Flyway desde base vacía y desde `V18` de características; RLS con dos cuentas y sin contexto; ocultar/restaurar idempotente, incluso con llamadas simultáneas; origen y fecha filtrados; verificar plan de consulta con datos representativos. |
| 3 | Integrar navegación e interfaz. | Vitest y Playwright: cargar Radar, verificar que no se consulta en otras páginas, mostrar todos los estados, expandir detalle, ocultar/restaurar y comprobar que un gasto editado actualiza el hallazgo. Validar cambio de sesión sin datos residuales. |
| 4 | Revisar UX y regresiones. | Prueba manual en móvil y escritorio, en ES/EN y claro/oscuro. Confirmar que un usuario con poco historial ve el estado correcto y que una cuenta con cafés y compras sin nota ve importes coherentes con Historial. Verificar que Dashboard, Historial, Presupuestos y Metas no cambian. |

**Comandos de referencia:** seguir los grupos `lint`, `unit`, `build`, `integration` y `e2e` de `.orchestrator/config.json` donde estén disponibles. En el worktree de características, usar los comandos equivalentes si no está instalado el verificador del ecosistema: `./mvnw.cmd --offline --batch-mode test` y `./mvnw.cmd --offline --batch-mode package -DskipTests` en `backend`; `npm run lint`, `npm run check:i18n`, `npm run test`, `npm run build` con `VITE_API_BASE_URL` de prueba y `npm run test:e2e` con backend y base desechables en `equio_frontend`. Incluir explícitamente las nuevas pruebas de integración en CI o en el comando equivalente: el grupo actual enumera clases y no las descubriría por sí solo.

**Criterio de aceptación:** cada hallazgo es reproducible sumando sus movimientos visibles; la estimación se distingue del gasto observado; ocultar y restaurar funciona entre sesiones sin afectar al historial ni a otros usuarios; y el Radar no hace llamadas externas ni cambia las vistas existentes.

---

## 7. Observaciones de revisión técnica, matemática y UX (pendientes de evaluación)

Las siguientes observaciones surgen de auditar este plan contra el código actual de `.local/equio-features`, simular perfiles numéricos del motor y recorrer cada flujo de experiencia de usuario. Se dejan registradas para evaluar qué ajustes incorporar antes de pasar a implementación.

### 7.1 Fecha local, zona horaria y límites de ventana (`GET` y `PUT`)
- **Hallazgo en el código actual:** `NewMovementModal.tsx` guarda `date` como `LocalDateTime` en la hora local del navegador, mientras `HistoryCalendar.tsx` y `useDashboard.ts` calculan «hoy» en el cliente y lo envían al backend (`DashboardController.java` acepta `referenceDate`). En contraste, producción ejecuta en `UTC` (`application.yaml` fija `hibernate.jdbc.time_zone: UTC`) y actualmente no existe un `@Bean Clock` registrado en el backend.
- **Riesgo:** si el Radar usa solo `LocalDate.now(clock)` en servidor:
  - En zonas `UTC-5` (ej. Perú) a partir de las 19:00, la ventana de 30 días se desplaza 1 día respecto a Historial.
  - En zonas `UTC+` (ej. España a las 00:30), un gasto recién registrado en la madrugada local quedaría excluido por la regla de «fecha posterior a hoy».
  - Si `GET` acepta `referenceDate` pero `PUT /preferences/{patternId}` no, un patrón visible en `GET` podría quedar fuera de ventana en `PUT` y devolver `404` alrededor del cambio de día.
- **Precisión de rangos y microsegundos en PostgreSQL:** conviene explicitar la ventana de 90 días calendario incluido hoy como `[referenceDate - 89, referenceDate]` partida en 3 bloques exactos de 30 días (`[0..29]`, `[30..59]`, `[60..89]` días atrás), usando filtro SQL `m.date >= :startInclusive AND m.date < :endExclusive` (`referenceDate.plusDays(1).atStartOfDay()`) en lugar de `LocalTime.MAX`, para evitar que el redondeo de nanosegundos a microsegundos en PostgreSQL cruce al día siguiente.
- **Propuesta a evaluar:** definir `@Bean Clock`, aceptar `referenceDate` opcional acotado a `±1 día` respecto a `LocalDate.now(clock)` tanto en `GET` como en `PUT`, e incluir `referenceDate` en la `queryKey` del frontend (como en `useDashboard.ts`) para que el cruce de medianoche invalide automáticamente la caché.

### 7.2 Calibración matemática del umbral `min(P60 × 1,15; P85 × 0,80)`
Al probar la fórmula con `ceil(p × n)` sobre perfiles sintéticos realistas aparecen dos extremos problemáticos:
1. **Colapso por `P85 × 0,80` (falsos negativos en usuarios de gasto diario frecuente):**
   - Ejemplo: 30 gastos en 90 días compuestos por 15 cafés de `S/ 10`, 12 menús de `S/ 12` y 3 salidas de `S/ 40`.
   - `P60` (pos. 18) = `12` (`12 × 1,15 = 13,80`), pero `P85` (pos. 26) = `12` (`12 × 0,80 = 9,60`).
   - El umbral resultante es **`S/ 9,60`**, lo que excluye incluso los 15 cafés de `S/ 10` pese a que sí existen gastos 4× mayores en el top 10–15 %.
2. **Inflación en cuentas con pocos gastos de ticket alto (falsos positivos):**
   - Ejemplo: 15 gastos en 90 días compuestos por 6 pagos de `S/ 300`, 5 de `S/ 500` y 4 de `S/ 2.000`.
   - `P60` (pos. 9) = `500` (`575`) y `P85` (pos. 13) = `2.000` (`1.600`).
   - El umbral resultante es **`S/ 575`**, clasificando pagos de `S/ 300` y `S/ 500` (~9–12 % del gasto mensual observado) como gastos hormiga.
- **Propuesta a evaluar (manteniendo independencia de moneda y presupuesto):**
  - Evaluar `P90 × 0,80` en lugar de `P85 × 0,80` para el contraste superior, evitando que un hábito frecuente se auto-anule cuando existen gastos grandes en el decil superior.
  - Añadir un tope proporcional derivado solo de los propios importes (agnóstico a moneda), por ejemplo `≤ 5 %` del gasto mensual promedio observado en la ventana, y fijar una batería de escenarios sintéticos en JUnit para calibrar la fórmula antes de congelarla.

### 7.3 Rigidez de la regla de estimación anual en 3 bloques consecutivos
- **Tensión detectada:** exigir la regla completa (`≥ 4` compras, `≥ 3` fechas y `≥ 7` días de extensión) en **cada uno** de los 3 bloques de 30 días garantiza cero exageración, pero implica que:
  - Ningún usuario verá una estimación anual durante sus primeros ~80–90 días de uso.
  - Un hábito real de ~1 compra por semana (~4/mes) pierde la estimación anual completa si en uno de los dos meses previos bajó a 3 compras por vacaciones o un feriado.
- **Propuesta a evaluar:** decidir entre (A) mantener la regla estricta en los 3 bloques privilegiando máxima prudencia, o (B) exigir la regla completa en el bloque actual (`0..29`) y una condición de continuidad más tolerante en cada uno de los dos bloques previos (p. ej. `≥ 2` o `≥ 3` compras elegibles), manteniendo el promedio de los 3 bloques × 12 para seguir bloqueando picos aislados de un solo mes.

### 7.4 Reglas exactas de normalización `v1_` antes de persistir `pattern_id`
Dado que un cambio posterior en la normalización puede desvincular preferencias ya guardadas en `spending_pattern_preferences`, conviene congelar cuatro definiciones concretas antes de implementar:
1. **Referencias de ticket vs números con significado:** especificar la expresión exacta para remover referencias identificables (ej. `#\d+`, `(?:ticket|ref|op|nro|no)\.?\s*#?\d+`) sin alterar marcas o cantidades significativas (`7 eleven`, `3b`, `metro 2`, `2x1`).
2. **Medios de pago genéricos:** fijar la lista cerrada de notas que caen a categoría cuando aparecen solas (`yape`, `plin`, `tarjeta`, `efectivo`, `transferencia`, `pos`, `cash`, `card`) y confirmar explícitamente que notas mixtas como `"Yape café"` y `"Café"` quedan como patrones separados (asumiendo ese tradeoff frente a no despojar prefijos).
3. **Umbral de «nota útil»:** exigir un mínimo tras normalizar (p. ej. `≥ 2` caracteres alfanuméricos) para que notas como `"."`, `"-"`, `"a"` o símbolos sueltos caigan a categoría o a no agrupables.
4. **Cobertura bilingüe y formato HMAC:** definir si el mapa pequeño de variantes inequívocas incluye equivalentes básicos en inglés (`coffee`/`coffees`) acorde al soporte ES/EN de Equio, y formalizar el formato `v1_<64-hex>` (`VARCHAR(67)`, `CHECK (pattern_id ~ '^v1_[0-9a-f]{64}$')`), coherente con los 64 caracteres hexadecimales minúsculos que devuelve `SensitiveDataHasher.hash(...)`.

### 7.5 Concurrencia, mínimo privilegio sin `UPDATE`, `Cache-Control`, restauración y CI
- **Idempotencia concurrente de `PUT` sin permiso `UPDATE`:** si dos peticiones `PUT /api/v1/insights/preferences/{patternId}` llegan a la vez y se usa `JpaRepository.save()`, una colisión de clave primaria dispara `DataIntegrityViolationException`, que `GlobalExceptionHandler.java` traduce a `409 Conflict` (rompiendo la idempotencia). Además, dado que `equio_app` solo recibirá `SELECT, INSERT, DELETE` (sin `UPDATE`), un `save()` sobre una fila existente intentaría emitir `UPDATE` y fallaría por permisos.
  - **Propuesta:** consultar primero si `(userId, patternId)` ya existe (si existe, responder `204` de inmediato); si no existe, validar que figura en los hallazgos calculados (o devolver `404`), y persistir bajo `FinancialConcurrencyGuard.lock(userId)` mediante SQL nativo `INSERT INTO spending_pattern_preferences (...) VALUES (...) ON CONFLICT (user_id, pattern_id) DO NOTHING`. Probar explícitamente con el rol `equio_app` sin permiso `UPDATE`.
- **Encabezado `Cache-Control`:** devolver explícitamente `CacheControl.noStore()` en `SpendingInsightsController` (sin depender solo del valor por defecto de Spring Security) y verificarlo en pruebas.
- **Retrocompatibilidad en `Restore-Database.ps1`:** el script valida actualmente `6` tablas y `[int]$version -lt 14`. Cambiar el conteo incondicionalmente a `7` impediría restaurar backups previos a `V20`. Conviene exigir `7` tablas (incluyendo `spending_pattern_preferences`) cuando `[int]$version -ge 20` y mantener `6` para backups entre `V14` y `V19`.
- **Descubrimiento de pruebas en CI:** `.github/workflows/security-ci.yml` lista manualmente las clases en `-Dtest=BudgetCyclePostgresTest,DatabaseLimitsPostgresTest,MovementPaginationPostgresTest`; incluir explícitamente la nueva clase `*PostgresTest` del Radar en ese comando.
- **Métricas Micrometer:** `spring-boot-starter-actuator` ya está en `pom.xml` y `/actuator/metrics` no se expone públicamente (`exposure.include: health`); inyectar `MeterRegistry` (usando `SimpleMeterRegistry` en tests unitarios) cubre latencia, filas analizadas y desbordes sin nuevas dependencias ni etiquetas por usuario.

### 7.6 Evaluación detallada de flujos de experiencia de usuario (UX)
1. **Navegación en `Sidebar.tsx` y soporte móvil en `AppLayout.tsx`:**
   - `Sidebar.tsx` usa `h-screen` sin `overflow-y-auto` en `<nav>`. Agregar un 5.º enlace («Radar») encima de la tarjeta *Upgrade Pro* y del bloque de usuario puede superar ~760 px y recortar el perfil/cierre de sesión en laptops de 768 px de alto. Conviene añadir `overflow-y-auto` al `<nav>`.
   - `AppLayout.tsx` mantiene actualmente un sidebar fijo (`w-64`) sin drawer móvil. Aunque refactorizar la navegación global está fuera de alcance, `SpendingInsightsPage.tsx` debe evitar grillas rígidas para no degradar en anchos pequeños y dejar claro ese límite en la prueba manual móvil.
2. **Descubribilidad frente al aislamiento en v1:**
   - No tocar Dashboard ni disparar peticiones fuera de `/insights` protege la latencia de `/` y respeta el alcance, pero implica un riesgo real de baja adopción (especialmente que un usuario que vio `LEARNING` no recuerde volver semanas después). Conviene asumirlo conscientemente como criterio de evaluación de v1 o contemplar en una iteración posterior un acceso contextual liviano.
3. **Explicabilidad en `LEARNING` y en `READY` vacío:**
   - En Equio tanto la nota como la categoría son opcionales. Un usuario que registra gastos rápidos sin nota ni categoría durante 2 meses podría ver `READY` sin hallazgos y creer que el Radar falló.
   - **Propuesta:** incluir contadores numéricos agregados (sin texto sensible) en la respuesta: en `LEARNING`, `eligibleExpenseCount`/`requiredExpenseCount` y `observedSpanDays`/`requiredSpanDays` (mostrando progreso honesto sin afirmar actividad diaria continua); en `READY`, `ungroupableExpenseCount` (gastos de los últimos 30 días sin nota ni categoría) para mostrar una aclaración útil cuando sea mayor que 0.
4. **Diferencia aparente con Historial por el umbral por movimiento:**
   - Aplicar el umbral a cada movimiento protege contra compras atípicas grandes, pero si un usuario tiene 6 cafés de `S/ 10` y 2 de `S/ 22` con la misma nota `"Café"`, Radar mostrará «6 compras · S/ 60» mientras Historial muestra «8 compras · S/ 104».
   - **Propuesta:** añadir una aclaración breve y no técnica en la interfaz (*«Incluye solo compras pequeñas individuales; compras de importe mayor con la misma nota no se suman aquí»*) para evitar confusión al contrastar con Historial.
5. **Puente a la acción desde el detalle expandido:**
   - Al expandir un patrón (por ejemplo *«8 gastos pequeños sin nota en Transporte»* o una nota mal escrita), el usuario puede querer corregir o inspeccionar un movimiento. Hoy el flujo termina sin salida.
   - **Propuesta a evaluar:** sin que el Radar modifique datos por su cuenta, valorar un atajo discreto («Ver en Historial» o abrir el `EditMovementModal` existente, que ya invalida el dominio `insights`).
6. **Usabilidad, etiquetas y accesibilidad en «Patrones ocultos»:**
   - **Etiquetas ciegas:** si solo se etiquetan preferencias que aún superan el umbral de 30 días, un patrón oculto que baje de 4 a 3 compras pasa a verse como rótulo neutro con fecha; con 2 o más en esa situación, el usuario no sabe cuál restaurar. Conviene resolver etiquetas contra **todos los grupos normalizados de los últimos 90 días** (no solo los que cumplen el umbral de 30 días) y, para claves por categoría (`cat:<id>`), resolver siempre contra el nombre actual de la categoría si existe (sabiendo además que `CategoryServiceImpl` impide borrar categorías en uso). También conviene definir qué se muestra en «Patrones ocultos» cuando el estado global es `HISTORY_LIMITED`.
   - **Claridad del total visible:** al ocultar un patrón, el total del encabezado disminuye; mostrar explícitamente algo como *«Total en X patrones visibles»* (e indicar *«Y ocultos no incluidos»* cuando haya ocultos) evita que el usuario piense que eliminó gastos.
   - **Prevención de clics accidentales:** tras confirmar la ocultación en servidor, mostrar un aviso accesible (`role="status"`) con botón **`Deshacer`** (`DELETE`), evitando modales de confirmación pesados.
   - **Foco y estabilidad visual al ocultar/restaurar:** si el botón «No mostrar este patrón» vive dentro de la tarjeta que sale del DOM, el foco cae a `document.body` salvo que se mueva programáticamente al siguiente patrón visible, al encabezado de lista o al control de «Patrones ocultos». Asimismo, mostrar skeleton solo en carga inicial (`isLoading`) y no durante `isFetching` para conservar scroll y tarjetas expandidas al ocultar o restaurar.
7. **Puntos de invalidación de caché en frontend:**
   - Verificado en el código que todas las mutaciones de movimientos y categorías pasan exclusivamente por `useMovements.ts` y `useCategories.ts`. Añadir `'insights'` a `invalidateDomains` en `create/update/delete` de `useMovements.ts` y en `update/delete` de `useCategories.ts` cubre el 100 % de los flujos actuales sin acoplar metas ni presupuestos.
