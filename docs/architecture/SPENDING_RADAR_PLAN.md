# Radar de gastos hormiga | Plan de implementación y entrega

**Estado:** diseño para desarrollo y piloto, no implementado. Base: `integration/equio-next`. La [especificación consolidada](SPENDING_RADAR_SPEC.md) define el producto; este documento sustituye el plan histórico y concreta cómo construirlo y validarlo. Ver también [integración de producto](PRODUCT_INTEGRATION.md). Si cambia una decisión de producto, actualizar ambos documentos antes de promoverla. Los nombres de componentes, rutas HTTP, tablas y parámetros del Radar son propuestas, no recursos existentes.

## 1. Objetivo y decisiones de producto

**Historia:** «Quiero enterarme, sin revisar otro panel, de compras que por separado apenas noto, saber cuánto sumaron y comprobar o corregir la agrupación en segundos».

- Nombre interno: Radar de gastos hormiga. Texto al usuario: **Resumen de gastos frecuentes**. Frecuente no significa pequeño, innecesario, evitable ni ahorro garantizado. Hablar solo de importes registrados en Equio.
- Una notificación interna útil por período como máximo. No crear una vista obligatoria de consulta, pestaña de análisis, botón de ejecución manual ni tarjeta financiera en Dashboard. Sin presupuesto, ingresos, notas o categorías obligatorios.
- Solo lectura de finanzas. El Radar guarda su configuración, decisiones y avisos; no crea, modifica, clasifica ni borra movimientos, presupuestos o metas. Nada de suscripciones detectadas, asesoramiento, mensajes a terceros ni lectura de buzones.
- Monolito modular: Java 21/Spring Boot y PostgreSQL para hechos verificables; Jev para resolver significado ambiguo. No delegar matemáticas, permisos, persistencia o envío a Jev. Sin modelo local obligatorio, diccionario de sinónimos, Redis, cola externa ni servicio nuevo.
- **Descartado del plan previo:** pantalla principal en `/insights`, análisis al navegar, umbral global P60/P85, regla del 50 %, orden por menor corte, estimación mensual multiplicada por 12 y migración V20 para el Radar. No reintroducirlos copiando versiones antiguas.
- **Hipótesis de piloto:** mínimos temporales, límite de filas, separación de precios, puntuaciones, cadencia de consulta y objetivos de precisión. No presentarlos como resultados medidos. Las decisiones abiertas tienen una alternativa conservadora en §12.

## 2. Experiencia completa y criterios de interfaz

### 2.1 Activación y preferencias

En Ajustes → Preferencias, añadir un selector de frecuencia: **Semanal**, **Cada dos semanas** (14 días, valor sugerido), **Mensual** y **Desactivado**. Durante el piloto solo lo ven cuentas voluntarias habilitadas; sugerir 14 días no inscribe automáticamente a nadie. Guardar inmediatamente, sin depender del botón de datos personales. Mientras persiste, evitar cambios simultáneos del mismo control; si falla, restaurar valor confirmado y ofrecer Reintentar. No perder ediciones de otros ajustes.

- Obtener zona IANA del navegador, validarla en servidor y guardarla por cuenta. No inferir país, idioma o zona por moneda. Si falta o es inválida, solicitar corrección antes de programar. Un viaje o un dispositivo distinto no debe desplazar silenciosamente el ciclo.
- Opción avanzada no obligatoria **Considerar compras de hasta…**: importe positivo dentro de precisión y límites monetarios de Equio, unidad explícita y acción para volver a automático. El límite es inclusivo. Cambiar símbolo no convierte importes. Con incompatibilidad conocida suspender comparación y pedir reconfirmación; no convertir retrospectivamente.
- Informar del tratamiento externo y ofrecer análisis local sin Jev. No llamar al proveedor antes de la habilitación correspondiente. Desactivar Radar cancela futuras entregas y trabajos pendientes, incluso en curso; no elimina movimientos. Al reactivar, calcular una próxima fecha, no reproducir atrasados.
- **Patrones silenciados** y **Gastos marcados como necesarios**: mostrar etiqueta segura, fecha y Restaurar. Si desaparece la evidencia, usar etiqueta neutra y fecha; no conservar notas eliminadas para reconstruirla.

### 2.2 Descubrimiento y detalle

Integrar la campana en la navegación autenticada común, sin alterar tarjetas ni cálculos del Dashboard. Indicador de no leído, nombre accesible y aviso discreto al recibir novedad. No abrir un modal durante la creación/edición de movimientos. Al volver, destacar solo el último pendiente; los avisos anteriores pueden consultarse paginados, sin una ráfaga de ventanas. Abrir la bandeja no equivale a leer todos los avisos. Al abrir correctamente un detalle, marcar ese aviso como leído en servidor y sincronizar otros dispositivos en su siguiente consulta.

Ejemplo con límite confirmado de S/ 10 y fechas elegibles:

> Café · 6 compras de hasta S/ 10 sumaron S/ 60 en los últimos 30 días.
>
> Ver movimientos

En el detalle: intervalo local exacto, subtotal S/ 60, seis filas de S/ 10 incluidas, dos de S/ 22 fuera del límite, total completo **8 compras · S/ 104**. Diferenciar filas con texto, no solo color. Explicar que las compras mayores siguen en Historial. Con categoría sin nota: «6 gastos sin nota en Transporte», nunca inventar producto o comercio. Si no existe corte fiable, mostrar el total como frecuente, sin llamarlo pequeño. Comparaciones y escenarios anuales solo cuando sean válidos (§5).

| Acción | Resultado esperado |
| --- | --- |
| Ver movimientos | Lista autorizada con fecha, importe, nota o categoría, motivo de inclusión/exclusión y paginación si procede. No edita directamente. |
| Son gastos distintos | Seleccionar la variante incorrecta, mostrar qué se separa y confirmar. Guardar exclusión para esta cuenta. Si dos movimientos tienen texto idéntico y no se pueden distinguir, permitir exclusión puntual sin prohibir todas las notas iguales. |
| No mostrar este patrón | Silenciar el grupo, no la categoría completa. Retirar aviso activo tras confirmación del servidor. Ofrecer Deshacer y restauración en Ajustes. |
| Es un gasto habitual necesario | Reducir prioridad de ese patrón; no bloquearlo, no juzgar al usuario. Reversible. Ignorar una notificación no expresa rechazo. |
| Deshacer / Restaurar | Revertir solo la operación correspondiente. No duplicar avisos ni reabrir un resumen inválido. Si otra sesión lo cambió, refrescar antes de sobrescribir. |

Estados: carga inicial, sin avisos, detalle disponible, leído, acción en curso, dato corregido/retirado, error recuperable y sesión expirada. No reemplazar importes por cero durante recarga. Si hay pocos datos o ningún hallazgo, no enviar «seguimos aprendiendo». En móvil, una columna sin desplazamiento horizontal; en escritorio, bandeja y detalle con regreso claro. Probar ES/EN, plurales, formatos de fecha/hora y moneda, claro/oscuro, contraste AA, teclado, Escape, foco al volver y anuncio accesible de cambios.

## 3. Pipeline de siete etapas

| Etapa | Entrada → salida | Responsable |
| --- | --- | --- |
| 1. Calidad | Movimientos finales → gastos elegibles de una cuenta | Fachada de transactions + PostgreSQL |
| 2. Normalización | Notas originales → claves y variantes distintas | Java puro |
| 3. Candidatos | Variantes → grupos plausibles y casos sin coincidencia | Java, trigramas y distancia de edición |
| 4. Interpretación | Ambigüedades → unión admitida, separación o abstención | Jev opcional + validación Java |
| 5. Detección | Grupos → evidencia temporal, rangos, sumas y comparación | Java puro, BigDecimal y Clock |
| 6. Selección | Evidencia y preferencias → cero o un hallazgo | Reglas de confianza, novedad y relevancia |
| 7. Entrega | Hallazgo vigente → aviso persistente y detalle | Spring, PostgreSQL, React Query |

### 3.1 Elegibilidad, origen y ventana local

- Leer una proyección plana por usuario con ID, versión, fecha local del movimiento, importe, tipo, origen, descripción y categoría opcional (ID y etiqueta). Orden estable por fecha e ID descendentes, unión opcional, sin consulta por fila. Evaluar el índice de movimientos de V16 con planes representativos antes de añadir índices.
- Solo gastos positivos registrados. Excluir ingresos, movimientos de metas (`GOAL_CONTRIBUTION`, `GOAL_WITHDRAWAL`, `LEGACY_GOAL_TRANSFER`), transferencias internas identificadas, anulaciones y duplicados comprobados. Dos compras iguales no son necesariamente duplicados. No restar reembolsos sin vínculo fiable ni presentar un bruto como neto.
- **Punto de integración crítico:** `MovementSource` no tiene valor de correo. `ExpenseDraftService.approve` usa `CreateMovementService` y vincula el movimiento aprobado. Filtrar solo `MANUAL` no garantiza que sea de entrada manual. Verificar con prueba de integración el vínculo de V20 y exposición mediante fachada, sin leer cuerpos ni unir directamente repositorios ajenos. Hasta validar procedencia y exclusiones, excluir vinculados mediante una consulta acotada de IDs autorizados; si no se puede garantizar, bloquear esa ampliación antes del piloto. Cuando se habilite, contar una vez por ID de movimiento final, nunca sumar el borrador. Radar debe funcionar con Postal apagado.
- Usar la fecha del movimiento, no la fecha de inserción. El modelo usa fecha/hora local; no reinterpretar como UTC. Sea D el último día completo en la zona de la cuenta: consultar [D−89 a las 00:00, D+1 a las 00:00). Bloques inclusivos D−29…D, D−59…D−30 y D−89…D−60. El aviso siempre evalúa los últimos 30 días completos aunque se entregue cada 7 o 14. No usar hora máxima del día ni restar bloques fijos de segundos en zonas con cambio horario.
- Leer hasta 2.001 filas elegibles. Con más de 2.000, registrar HISTORY_LIMITED y no publicar muestras truncadas. Con menos de 10 o diferencia inferior a 14 días entre primera y última, registrar LEARNING sin aviso. Aplicar exclusiones antes de decidir el desborde; paginar internamente si una fachada adicional filtra filas. Sin nota ni categoría: cuenta para distribución, no para identidad. Distinguir sin hallazgo de fallo operativo.

### 3.2 Normalización y búsqueda de candidatos

Preservar el original para presentación desde Historial; normalizar Unicode, espacios, mayúsculas y puntuación. Comparar variantes sin tildes como señal auxiliar, sin confundir automáticamente palabras distintas. Retirar solo referencias inequívocas de ticket; proteger «7 Eleven», «3B», «250 g» y «2x1». Notas vacías, solo símbolos o instrumento de pago aislado no identifican un hábito. Sin nota útil, agrupar por ID de categoría en un grupo separado. Renombrarla no cambia su identidad.

Resolver primero equivalencias inequívocas y preferencias anteriores. Para cada variante nueva recuperar candidatos propios por trigramas y distancia de edición normalizada. No comparar todas las parejas. La etiqueta comercial no implica producto; precio similar no implica identidad. Mantener vía de recuperación semántica para notas sin solapamiento léxico: comparar por lotes pequeños con representantes diversos, rotando cobertura si se alcanza el límite. No exigir categoría idéntica cuando falta o es poco específica. Medir omisiones antes de Jev. Ejemplos de partida para ensayo, no límites del proveedor: hasta 5 candidatos léxicos y 5 alternativos por variante, con techo de tokens por ejecución. Si se agota, posponer pendientes, no asumir negativos.

### 3.3 Jev: contrato y decisiones

Usar la [API documentada de TypeSafe](https://docs.typesafe.ai/introduction). Tomar como referencia técnica el cliente de correo, no su pregunta, datos ni umbrales. Adaptador específico del Radar detrás de una interfaz local. La evaluación inicial usa respuestas simuladas; pruebas reales de proveedor solo con autorización y presupuesto.

- Estado mínimo de una cuenta: alias efímeros, variantes saneadas, ejemplos representativos y contexto general de categoría si es útil. Sin IDs persistentes, identidad, cuentas, correos, fechas exactas, importes o historial completo. Si el texto sigue siendo sensible o pierde su significado al sanearlo, omitir la consulta. Nunca interpretar instrucciones dentro de notas.
- Una pregunta de elección por par: «¿Estas descripciones identifican el mismo hábito concreto, no solo un comercio, categoría o medio de pago común?». Alternativas propias: SAME_HABIT, RELATED_BUT_DISTINCT, DIFFERENT, INSUFFICIENT_EVIDENCE. Varias preguntas independientes pueden compartir estado. No pedir narrativa ni decisión financiera. Cualquier clasificación adicional de contexto se evalúa por separado, nunca decide necesidad.
- Validar correspondencia exacta de preguntas, opciones, rangos finitos, distribución y coherencia de la respuesta. Solo SAME_HABIT puede unir, tras superar probabilidad, confianza y margen calibrados frente a alternativas y grupos rivales. Si hay dos grupos plausibles sin vencedor, abstenerse. No trasladar directamente 0,90/0,80 del correo. Hasta calibrar, las uniones semánticas solo corren en sombra.
- Veto previo y posterior: separación personal, categoría claramente incompatible o evidencia contradictoria. No encadenar A≈B y B≈C para concluir A≈C. Contrastar con representantes y exclusiones del grupo; evitar dependencia del orden y doble pertenencia. Identidad estable por cuenta, no derivada de la etiqueta. Ante fusión/división incierta, preservar correcciones, no transferir silencios a gastos distintos ni reactivar silencios por defecto.
- Guardar decisiones mínimas por cuenta y huellas protegidas del contexto, versión de normalizador, modelo y preguntas. Usar el mecanismo de hash autenticado existente con dominio propio, no texto en claves. Invalidar ante edición, borrado, corrección o cambio incompatible. Respetar exclusiones aunque caduque la decisión. No compartir caché entre usuarios.
- Timeout, respuestas inválidas, límites o indisponibilidad: abstenerse, no interrumpir el registro de movimientos. Reintento limitado solo para fallos transitorios con espera y presupuesto; no repetir indefinidamente errores de autenticación. Si falta evidencia, conservar agrupaciones válidas o posponer y no anunciar como novedad una fragmentación causada por fallo.

## 4. Etapa 5: motor estadístico reproducible

El analizador recibe datos, preferencias y fecha de referencia, sin HTTP, SQL, reloj global ni idioma. Producir para cada grupo: identidad, rango, límite y origen del límite, IDs incluidos y excluidos con motivo, conteos, fechas distintas, extensión en días, subtotal, total, evidencia de continuidad y motivos de abstención.

1. Evaluar en 30 días al menos **4 compras, 3 fechas distintas y 7 días entre la primera y la última**. Las tres condiciones son simultáneas, también para cualquier subconjunto presentado. No exigir cubrir el 50 % del grupo. No confundir días transcurridos con días de actividad.
2. Con límite personal, incluir cada importe menor o igual al límite. Sin límite, referencia inicial: grupo completo como frecuente. No llamar pequeños a pagos altos solo porque se repiten. No usar presupuesto ni ingresos como denominador obligatorio.
3. En sombra, evaluar importe relativo con mediana, percentiles y MAD (mediana de desviaciones absolutas respecto a la mediana) de la cuenta y del grupo en moneda compatible. Especificar método de percentil y mediana par en pruebas. No descartar automáticamente observaciones por estar lejos de la mediana.
4. Alternativa a ensayar: ordenar importes positivos, trabajar con logaritmos para comparar proporciones, buscar separaciones entre valores distintos y contrastar distancia entre rangos con dispersión interna. No dividir empates. Exigir soporte en ambos lados y estabilidad al retirar/agregar una compra. Determinar soporte, separación y estabilidad con calibración; si MAD cero, muestra insuficiente o solapamiento, no forzar divisiones. Si no hay corte validado, conservar la referencia frecuente o abstenerse de notificar. No seleccionar arbitrariamente las cuatro compras más baratas.
5. Evaluar concentración en pocas fechas o semanas, repetición dominical y continuidad previa. No identificar vacaciones o necesidad por suposición. No presentar un episodio aislado como tendencia estable. Cuantificar hábitos perdidos por mínimos rígidos y comparar reglas alternativas en sombra.
6. Sumar con BigDecimal sobre los importes originales, no sobre aproximaciones o logaritmos. Todo ID incluido pertenece al grupo una sola vez. Total completo = subtotal + excluidos. Redondear solo al presentar. No sumar monedas incompatibles ni inferir conversión por símbolo; si el dato histórico no permite asegurar comparabilidad, omitir comparación/proyección.
7. Tendencia opcional: comparar bloques completos equivalentes con mismo corte, misma definición y misma moneda; mostrar diferencia monetaria y período. Si falta base o es cero no calcular porcentaje. Proyección secundaria solo con hábito actual y al menos tres fechas elegibles distintas en **cada** bloque previo, cobertura histórica suficiente y misma regla en los tres. Escenario anual = suma elegible de 90 días × 365 / 90. Ejemplo: S/ 270 → S/ 1.095 al año «si se mantiene este ritmo». No es una predicción de ahorro.

## 5. Etapa 6: confianza, prioridad y novedad

Separar la confianza en la identidad y en los datos de la relevancia económica. Primero descartar información incompleta, patrones silenciados, conflictos sin resolver y resultados inestables. El importe elevado nunca compensa una unión dudosa. Un aviso por categoría describe únicamente esa categoría, no una identidad semántica.

- Referencia de orden propuesta: relegar los marcados necesarios; dentro de cada nivel, priorizar continuidad en bloques, días de compra distintos, subtotal, crecimiento comparable y desempate estable por ID. Medir si sobrerrepresenta gastos rutinarios. Probar como alternativa pesos 30 % impacto, 20 % frecuencia, 20 % persistencia, 15 % importe individual relativo, 10 % tendencia y 5 % preferencias, solo con señales normalizadas y política para valores ausentes. No activar esos pesos sin evidencia.
- Repetición propuesta: desde el último aviso del grupo, exigir dos fechas de compra nuevas y variación absoluta de al menos 25 % del subtotal comparable. No contar solo ediciones o inserciones retroactivas como fechas nuevas. Si cambió el límite o la composición, recalcular una base comparable o esperar. Diferenciar esta comparación con el último aviso de la tendencia entre dos bloques consecutivos. Si el anterior era cero, exigir de nuevo el hábito completo sin dividir. Probar aumentos graduales, disminuciones y ventanas solapadas.
- Elegir únicamente el primer candidato útil; no rellenar cupos ni enviar avisos vacíos. Guardar razón resumida de descarte sin texto privado para medir omisiones. No inferir desinterés por falta de clic.

## 6. Etapa 7: programación y consistencia

- Spring busca tareas vencidas en lotes pequeños con concurrencia acotada. Programar tras el cierre local, guardando instante de ejecución en UTC y fecha lógica local. Frecuencia semanal = 7 días, bisemanal = 14 días, mensual = mismo día del mes anclado con ajuste al último día válido sin perder el ancla original (31 enero → 28/29 febrero → 31 marzo). Probar horario de verano, fin de año y cambios de zona.
- Al habilitar, programar el próximo cierre de la cadencia elegida; no bombardear con históricos. Si cambia frecuencia, recalcular próxima fecha sin volver a publicar el período. Si Render duerme o reinicia, recuperar solo el vencimiento pendiente más reciente; no prometer entrega puntual sin proceso activo o programador externo.
- Flujo transaccional: reclamar una tarea vencida mediante concesión temporal con vencimiento e identificador; leer snapshot autorizado y revisión de preferencias, datos y membresía; cerrar transacción; calcular y consultar Jev sin ocupar conexión; abrir transacción breve, reaplicar contexto de cuenta y revalidar concesión, revisión, consentimiento y período. Guardar aviso y próxima fecha atómicamente. Un trabajador atrasado no puede publicar después de perder la concesión.
- Revisión de datos: cubrir altas, bajas, ediciones y cambios de categoría, no solo MAX(fecha). Propuesta inicial: comparar huella de proyección ordenada y preferencias bajo el mecanismo de concurrencia financiera existente, comprobando cobertura de todos los escritores; si no basta, usar versión transaccional por cuenta. Cambios concurrentes → descartar y reprogramar de forma acotada.
- Restricción única por cuenta y período lógico independiente del estado de lectura. Registrar también evaluaciones sin resultados y avanzar calendario. Distinguir errores reintentables y terminales. Al editar/eliminar un gasto, invalidar inmediatamente el detalle afectado, recalcular o retirar el aviso sin volver a notificar por esa corrección. No servir una nota eliminada desde un snapshot.
- Bandeja: consultar al abrir, recuperar foco y periódicamente solo mientras sea visible. Sin WebSocket ni inferencia al navegar. Web Push queda fuera del piloto; de evaluarse, permiso explícito y texto genérico sin datos financieros en pantalla bloqueada.

## 7. Mapa técnico y persistencia

Las rutas Java siguientes parten de `backend/src/main/java/com/equio/backend/`. Seguir patrones del repositorio, sin cambiar contratos existentes de Historial o Dashboard.

| Punto de integración | Trabajo |
| --- | --- |
| transactions/services/MovementQueryService.java y transactions/repositories/MovementRepository.java | Fachada de lectura acotada y proyección. Comprobar Movement, MovementSource y fecha local. No exponer repositorio al Radar. |
| emailintake/services/ExpenseDraftService.java y emailintake/infrastructure/JevEmailClassifier.java | Verificar vínculo de aprobación y tomar patrones de cliente HTTP. No llamar al clasificador de correo para comparar gastos. |
| insights/domain, services, infrastructure, controllers (nuevos) | Separar normalizador, selección de candidatos, política de unión, analizador puro, prioridad, persistencia, adaptador externo, tarea y API. Registrar límites en ArchitectureRulesTest. |
| shared/security/RlsContext.java, FinancialConcurrencyGuard.java y SecurityConfig.java | Aplicar identidad por transacción, permisos, CSRF y coordinación existente. No conceder BYPASSRLS. |
| equio_frontend/src/components/layout/AppLayout.tsx y Sidebar.tsx | Campana accesible sin recortar perfil/cierre de sesión; verificar navegación estrecha y altura de portátil. |
| equio_frontend/src/features/settings/SettingsPage.tsx y features/insights (nuevo) | Preferencias independientes, bandeja, detalle y correcciones. Reutilizar componentes y formateadores. |
| equio_frontend/src/api/queryCache.ts, hooks y traducciones | Dominio privado con privateQueryKey, cancelación y clearSessionCache; invalidar tras movimientos, aprobaciones, cambios de categoría y preferencias. No guardar notas o avisos en almacenamiento del navegador. |

### Modelo lógico mínimo propuesto

| Registro | Datos y restricciones |
| --- | --- |
| Configuración por cuenta | user_id único, activación, frecuencia, zona, ancla, límite/unidad, permiso de inferencia, revisión y vencimiento. Validar dominio y coherencia. |
| Trabajo/evaluación | Cuenta, período, estado, intento, vencimiento de concesión, versión de reclamación y resultado. Índice de pendientes; unicidad lógica. |
| Grupo y preferencias | Identidad opaca estable por cuenta, tipo de evidencia, silencio, necesario y revisión. Separaciones por variante o movimiento y referencia de grupo; no depender de una etiqueta mutable. |
| Pertenencia y decisiones | Referencias autorizadas, huellas versionadas, resultado, vigencia. Un movimiento no aporta a dos grupos activos de una ejecución. No duplicar notas originales. |
| Aviso y detalle | Cuenta, período, grupo, resumen numérico, versión del análisis, referencias a movimientos, razones de inclusión y lectura. Un aviso por período; índice de bandeja por cuenta, fecha e ID. |

No imponer una tabla por fila si se puede simplificar sin perder garantías. Aplicar FK de pertenencia compuestas donde proceda, limpieza al borrar cuenta, caducidad de derivados y política de retención aprobada. RLS habilitada y forzada con USING/WITH CHECK y rol real limitado para datos privados. El descubrimiento de tareas solo puede revelar IDs y vencimientos, nunca dar lectura general financiera; diseñar y revisar esa operación por separado. Validar sin contexto y con dos cuentas.

Flyway: V18 de reapertura y V20/V21 de correo están ocupadas. Elegir la siguiente versión realmente libre, no rellenar V19 ni editar versiones aplicadas. Probar desde base vacía y desde el estado integrado previo; nunca contra el antiguo staging divergente. Revisar ProductionDatabasePermissionsCheck y su test, backend/scripts/DatabaseSecurityCheck.java, Restore-Database.ps1 y CI. Validar por nombre, políticas y permisos, no por conteo fijo. Mantener restauración de copias anteriores según versión.

## 8. API propuesta y estados

Prefijo autenticado `/api/v1/insights/radar`. Nunca aceptar userId como autoridad. IDs opacos, validación estricta, escrituras idempotentes con versión esperada, contrato de errores de Equio y respuestas privadas no almacenables en cachés compartidas.

| Método y recurso | Contrato |
| --- | --- |
| GET /preferences | Frecuencia, zona, unidad, límite opcional, estado de Jev, próxima evaluación y versión. |
| PATCH /preferences | Solo campos permitidos; validar frecuencia, zona, importe y unidad. Devolver estado confirmado. |
| GET /notifications?cursor=…&limit=… | Página estable, no leídos, siguiente cursor. Resumen con ID, período, etiqueta autorizada, tipo de grupo, conteo, subtotal, unidad y lectura. Sin recalcular. |
| GET /notifications/{id} | Total y conteo completos, límite opcional y origen, comparación/proyección opcionales, filas paginadas con inclusión y motivo. Totales de todo el grupo, no solo la página. |
| PUT /notifications/{id}/read | Marcar leído una vez. Repetir conserva primera lectura. |
| GET /patterns/preferences | Silencios, necesarios y correcciones propias restaurables, incluso si no hubo nuevo aviso. |
| PUT o DELETE /patterns/{id}/muted y /necessary | Aplicar o retirar la preferencia correspondiente; no modificar movimientos. |
| PUT o DELETE /patterns/{id}/exclusions/{memberId} | Separar/restaurar miembro autorizado; validar pertenencia y alcance, invalidar decisiones afectadas. |

No devolver huellas, prompts ni probabilidades. 401 sin sesión; 403 para acceso a función no permitido según política; 404 indistinguible para recurso ausente o ajeno; 409 para conflicto de versión; validación y 429 según contratos existentes. El fallo de Jev no debe generar un 500 al abrir la bandeja. Revalidar respuestas tras cambio de sesión y no confiar en IDs visibles en el cliente.

## 9. Seguridad, presupuesto y operación

- Activación independiente para generación, interfaz e inferencia; por defecto desactivadas fuera del piloto. Clave de Jev solo en servidor, con límites separados del correo. No usar credenciales del frontend ni reutilizar los permisos de Postal. Verificar política de tratamiento, retención, región, eliminación y consentimiento antes de autorizar datos reales. «Sin entrenamiento» no implica «sin retención».
- Según la [tarifa de referencia](https://typesafe.ai/pricing), US$ 0,042 por millón de tokens de entrada, salida gratuita. Reconﬁrmar al iniciar piloto. Ejemplo de planificación: 4 ejecuciones × 15 solicitudes × 800 tokens = 48.000 tokens = US$ 0,002016 de Radar por mes. Sumando 72.000 tokens hipotéticos de correo: US$ 0,00504. US$ 0,01 combinado es una reserva, no un límite demostrado. Preguntas, contexto y reintentos consumen entrada. Medir por función; no extrapolar desde una única cuenta.
- Antes de inferir, reservar cuota por cuenta, ejecución y global de forma concurrentemente segura. Limitar longitud, preguntas, tiempo, reintentos y paralelismo. Conciliar consumo con proveedor; si no hay medición, marcar estimado, nunca cero. No bloquear correo por agotar Radar ni al revés. Sin cuota usar referencia local o abstenerse.
- Métricas agregadas: duración, retraso, filas, desbordes, candidatos, uniones, abstenciones por causa, avisos, correcciones, fallos, tokens, latencia externa y costo. Nunca registrar nota, vector, clave, payload, importe ni identificadores individuales como etiquetas. Alertar ante cola atrasada, fallos sostenidos, aumento de costo o degradación de la API. Establecer tolerancias con medición previa.
- Reversión: primero desactivar inferencia, luego generación si es necesario. Impedir publicación de trabajos en vuelo; mantener preferencias y lectura segura o esconder la interfaz si hay riesgo. Ante aislamiento defectuoso, desactivar acceso inmediatamente. No eliminar tablas ni deshacer Flyway a mano. Validar recuperación sin duplicados antes de reactivar.

## 10. Validación de precisión y pruebas

### 10.1 Comparación controlada

Preparar 5.000 movimientos sintéticos, 100 perfiles y 1.000 pares etiquetados como meta de cobertura. Incluir ES/EN, expresiones latinoamericanas, comercios, errores, importes y frecuencias variadas, ingresos irregulares, datos incompletos y controles negativos. Etiquetar equivalencia, hábito, fechas e importes esperados y utilidad por separado. Dos revisores para casos ambiguos; registrar desacuerdo y permitir «indeterminado». Separar cuentas, familias de frases y períodos de calibración y evaluación; congelar reglas y conjunto reservado antes de medir. No entrenar con datos financieros reales.

Comparar A: coincidencia exacta; B: similitud textual; C: reglas + Jev; D: E5 local y, solo si se justifica, E5 + Jev o reordenador. Mismos perfiles y ventanas. Evaluar al menos una ejecución sin proveedor y otra con respuestas inválidas. Reportar versión, configuración, muestra, intervalos de incertidumbre, errores por idioma y por densidad de historial, latencia, memoria y costo. El resultado de un modelo simulado no demuestra precisión semántica real.

| Indicador | Criterio propuesto antes del piloto abierto |
| --- | --- |
| Precisión de fusiones | Pares correctamente unidos / todos los unidos ≥95 %. Medir también contaminación del grupo completo. |
| Recuperación de hábitos | Hábitos verdaderos detectados / hábitos etiquetados ≥80 %, antes de limitar a un aviso. Medir candidatos perdidos por etapa. |
| Precisión de avisos | Avisos correctos / avisos evaluables ≥90 %. Medir aparte utilidad declarada, cobertura, abstenciones, silencios y avisos no evaluables. |
| Integridad obligatoria | Cero diferencias entre filas y sumas, duplicados, reapariciones de exclusiones o accesos cruzados en pruebas. Un fallo bloquea salida. |

Los porcentajes no son resultados. No aprobar por ausencia de casos, pocos avisos o abstención masiva. Si C no recupera hábitos adicionales frente a B sin empeorar la precisión aceptada, mantener B. Si la evidencia estadística es insuficiente, ampliar la evaluación antes de activar cortes automáticos.

### 10.2 Casos mínimos reproducibles

Salvo indicación contraria, completar el perfil con gastos independientes hasta alcanzar el historial mínimo y distribuir las fechas para cumplir la frecuencia. Mantener fixtures con reloj fijo y resultado esperado.

| Caso | Resultado |
| --- | --- |
| 9 gastos; 10 con 13 días; 10 con 14 días | Esperar, esperar, evaluar. El último no garantiza aviso. |
| 2.000 y 2.001 elegibles | Evaluar el primero; no mostrar totales truncados del segundo. |
| Cuatro compras en días 1, 1, 4 y 8 frente a 1, 1, 4 y 7 | Primero cumple regla temporal; segundo no. Cuatro domingos no se excluyen por coincidir en día semanal. |
| Seis × 10 y dos × 22, límite 10 | Subtotal 60, total 104, dos exclusiones explicadas. |
| Cuatro × 5 y cinco × 50, límite 5 | Subtotal 20 y total 270. En automático no inflar el límite para alcanzar 50 % ni afirmar que 270 es gasto pequeño. |
| 8, 9, 10, 11, 12, 13 sin corte fiable | Grupo frecuente de 63 si procede; no recortar arbitrariamente a 38. |
| Cuatro × 300, MAD cero | No etiquetar pequeño por repetición; no dividir por cero. |
| Café, cafecito, latte; café molido 250 g | Recuperar candidatos aunque falten letras comunes; no fusionar automáticamente el producto envasado. |
| Yape, Plin, Tambo, notas vacías | No atribuir producto. Solo categoría cuando proceda; sin evidencia no agrupar. |
| A≈B, B≈C, A incompatible con C | No unir los tres por transitividad. Corrección negativa sobrevive recálculo y cambio de modelo. |
| Borrador pendiente, descartado, aprobado dos veces | Ningún pendiente/descartado; como máximo un movimiento elegible aprobado si se habilitó esa procedencia. |
| 25 % exacto y dos fechas nuevas; 24,99 %; solo una fecha | Solo el primero supera el filtro de repetición propuesto. Probar cero anterior y cambio de límite. |
| Borrado, edición, desactivación o cambio de cuenta durante inferencia | No publicar snapshot obsoleto, no mostrar notas eliminadas ni datos de la sesión anterior. |
| Dos trabajadores, concesión vencida, caída tras guardar | Un aviso por período, calendario consistente, sin ráfaga al reiniciar. |
| Fallo de proveedor, respuesta alterada, nota con instrucciones, cuota agotada | No aceptar fusiones inseguras ni bloquear operaciones financieras. |

## 11. Orden de trabajo y verificaciones

| Entrega | Dependencias y evidencia de cierre |
| --- | --- |
| A. Contratos y datos | Revisar procedencia de movimientos, moneda y zona, cerrar esquema de etiquetas y fixtures. Acordar privacidad y criterios de aceptación antes de llamadas externas. |
| B. Motor local | Con A: analizador puro, normalización y desglose exacto. JUnit de ejemplos y límites; conservar resultados de referencia A/B. |
| C. Semántica | Con B: adaptador Jev simulado, exclusiones y límites. Ensayo autorizado con datos sintéticos, comparar motores y documentar decisión de habilitar o no. |
| D. Persistencia y automatización | Con contratos de A/B: migraciones, RLS, recuperación, idempotencia, tareas y revisiones. Integración sobre PostgreSQL desechable con rol real. |
| E. API e interfaz | Con D: preferencias, bandeja, detalle y correcciones. Vitest y Playwright con dos cuentas, dos sesiones, móvil, escritorio, idiomas y temas. Puede iniciar con DTO simulados. |
| F. Piloto reversible | Con B–E: probar restauración y apagado; ejecutar en sombra sin avisos, luego grupo voluntario limitado. Evaluar errores, utilidad, cuota y carga antes de ampliar. |

### Comandos y entorno de referencia

Seguir [security-ci.yml](../../.github/workflows/security-ci.yml) y scripts de [package.json](../../equio_frontend/package.json). Los siguientes comandos son para el desarrollador, **no ejecutados al redactar el plan**. Usar Java 21, Node 24 y PostgreSQL desechable, nunca secretos de staging o producción. Si las herramientas locales difieren, documentar equivalencias.

- En backend: `.\mvnw.cmd --batch-mode test` y `.\mvnw.cmd --batch-mode package -DskipTests`. El segundo comprueba empaquetado, no sustituye las pruebas.
- Integración: replicar el job de PostgreSQL de CI, preparar driver y rol con DatabaseRoleSetup.java, iniciar API, esperar readiness, ejecutar DatabaseSecurityCheck.java, FinancialIntegritySmokeTest.java y SecuritySmokeTest.java. Con TEST_PG_JOBS=true añadir la nueva clase propuesta SpendingRadarPostgresTest a la selección explícita de Maven junto a BudgetCyclePostgresTest, DatabaseLimitsPostgresTest, MovementPaginationPostgresTest y EmailIntakePostgresTest. Verificar en el reporte que no se omitió. CI ordinaria no debe contactar Jev ni Postal.
- En equio_frontend: `npm ci`, `npm run lint`, `npm run check:i18n`, `npm run test`, `npm run build` con VITE_API_BASE_URL válido de pruebas. Para E2E instalar Chromium de Playwright, arrancar API aislada con CORS de pruebas, configurar E2E_BASE_URL y E2E_API_BASE_URL según CI y ejecutar `npm run test:e2e`. Probar banderas encendidas y apagadas. Verificar regresión de correo, Historial, Dashboard, Presupuestos y Metas.
- Adjuntar a la revisión: lista de cambios, decisiones abiertas resueltas, contratos, ejemplos reproducibles, métricas comparativas y errores representativos anonimizados, pruebas y omisiones, resultados de restauración y pasos de apagado. Nunca adjuntar secretos ni trazas con datos financieros.

## 12. Decisiones pendientes y límites de autorización

| Antes de | Resolver | Si no hay evidencia |
| --- | --- | --- |
| Incluir correo | Procedencia, duplicados, moneda y exclusiones verificables | No habilitar inclusión; documentar cobertura. |
| Usar Jev con personas | Consentimiento, minimización, retención, región, versiones, cuotas y condiciones | Solo referencia local o datos sintéticos autorizados. |
| Notificar rangos automáticos | Soporte, dispersión, estabilidad, umbrales y ejemplos de falsos positivos/negativos | Límite personal o grupo frecuente sin llamarlo pequeño. |
| Promover agrupaciones | Precisión, recuperación, abstenciones, diferencias regionales y costo | Conservar referencia segura y ampliar ensayo. |
| Entrega programada | Capacidad real de Render, puntualidad, concurrencia y recuperación | Prometer solo entrega al procesar el período, no hora exacta. |
| Abrir piloto | Responsable de operación, retención, alertas, apagado y revisión de aislamiento | Mantener banderas apagadas. |

El desarrollo puede iniciar con fixtures y motor local sin depender de pagos, webhook, datos privados ni credenciales reales. Este plan no autoriza cambiar infraestructura, ejecutar migraciones remotas, habilitar procesamiento externo, publicar ni desplegar.
