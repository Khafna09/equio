# Equio: ideas para diferenciarse

> Inventario histórico de ideas. El [estado de integración](PRODUCT_INTEGRATION.md) prevalece sobre las propuestas de prioridad y alcance de este documento.

## 0. Punto de partida

**Lo que ya tiene Equio y suele faltar en otras apps:**
- Presupuestos con ciclos reales (día ancla, cierres inmutables, historial con PDF).
- Un **pozo de ahorro** que recoge lo que sobró al cerrar el ciclo y se puede mover a metas o presupuestos. Casi nadie tiene esto.
- Modo Normal y modo Avanzado, que ya separan los dos tipos de usuario que buscas.
- Una base de privacidad seria (RLS, tokens solo en memoria, sin datos financieros en el navegador).

**Lo que se está construyendo:** un alias de correo (`movimientos+alias@recibos.equio…`) recibe las notificaciones del banco, un Worker las procesa y se crean **borradores** de movimientos (ver `.local/email-intake`).

**Contra qué se compite:**
| App | Su gancho | Su punto débil, que Equio puede aprovechar |
| --- | --- | --- |
| Cleo | Chat con IA y personalidad (modos "roast" y "hype") | Pensada para EE. UU.: conexión bancaria Plaid, adelantos de efectivo, suscripción. No planifica ciclos ni metas con rigor |
| YNAB | Método de "darle un trabajo a cada sol" | Curva de aprendizaje alta y en inglés |
| Monefy, Wallet, Fintonic | Registro rápido y gráficos | Genéricas; registrar a mano cansa y la gente las abandona |
| Apps bancarias | Ven los datos automáticamente | Solo muestran un banco y no ayudan a decidir |

> [!IMPORTANT]
> **Concepto propuesto: "Equio no te dice en qué gastaste, te dice cuánto puedes gastar hoy sin arruinar tu mes."**
> El resto de apps miran hacia atrás (historial). Equio puede ser la que mira **hacia adelante**, con poco esfuerzo para registrar y un asistente con carácter.

---

## 1. Captura de transacciones: convertirla en experiencia, no solo en función

La captura por correo puede ser el principal diferenciador si se diseña como una **bandeja de entrada para confirmar**, no como un importador que trabaja sin que el usuario lo vea.

### 1.1 Bandeja de borradores tipo "swipe"
- Cada correo procesado aparece como una tarjeta: *"S/ 48.90 · Comercio de Prueba · hace 5 min"*.
- **Deslizar a la derecha** confirma. **A la izquierda** descarta. **Tocar** permite editar la categoría o dividir el monto.
- Muestra la **confianza** de la lectura ("Seguro" / "Revisa el monto") en lenguaje humano, sin porcentajes.
- Para el usuario común es como vaciar notificaciones: 10 segundos al día.

### 1.2 Aprendizaje por comercio, sin IA opaca
- La primera vez pregunta: *"¿'TAMBO+ MIRAFLORES' es Comida o Transporte?"*. A partir de ahí lo recuerda.
- En Avanzado se ven y editan las **reglas**: "Si el comercio contiene UBER → Transporte; si además supera S/ 60 → márcalo para revisar".
- Esto entra en el módulo `transactions` como una tabla de reglas del usuario.

### 1.3 Detección de duplicados y reconciliación
- Si el usuario registró a mano *"Almuerzo S/ 49"* y luego llega el correo de S/ 48.90, Equio propone **unirlos** en lugar de duplicar.
- Indicador **"Cuadre del día"**: *"3 movimientos del banco sin confirmar"*. Lo vuelve un hábito.

### 1.4 Varias fuentes, una misma bandeja (a futuro)
- Correo del banco (en curso).
- **Foto del voucher o boleta** (lectura de imagen).
- **Captura de pantalla de Yape/Plin**: compartirla con la PWA desde el menú "Compartir" del celular.
- Todo cae en la misma bandeja, con la misma confirmación y la misma procedencia (`source`), igual que ya se hace con los aportes a metas.

> [!TIP]
> La procedencia ya existe en el modelo (`MANUAL`, `GOAL_CONTRIBUTION`…). Basta con añadir `EMAIL_CAPTURE`, `RECEIPT_PHOTO`, `VOICE` y mostrar un pequeño ícono en cada movimiento. Da transparencia y confianza.

---

## 2. Funciones novedosas, de las más impactantes a las menos

### 2.1 "Disponible hoy" (el número protagonista)
Un único número grande en el dashboard:
> **Hoy puedes gastar S/ 42 con tranquilidad.**

Cálculo: (disponible del ciclo − gastos fijos que faltan − reserva de ahorro) ÷ días que quedan, ajustado por cómo suele gastar el usuario los fines de semana.
- Usuario común: solo ve el número y un color (verde, ámbar, rojo).
- Usuario avanzado: puede abrir el desglose.
- Se apoya en lo que ya existe (`dashboard` y `budgets`, con ciclo y día ancla).

### 2.2 Proyección del cierre ("el clima de tu mes")
- *"A este ritmo terminarás el ciclo con **S/ 120 a favor** ☀️"* o *"te faltarán **S/ 80** 🌧️"*.
- Usa metáforas del clima en lugar de gráficos de regresión: comprensible para cualquiera.
- En Avanzado: una curva de gasto real frente al ritmo ideal (burn-down) dentro del detalle del presupuesto.

### 2.3 Simulador "¿Y si…?"
Antes de una compra grande:
> *"¿Y si compro unas zapatillas de S/ 250?"* → *"Tu disponible diario baja de S/ 42 a S/ 25 y tu meta 'Viaje Cusco' se retrasa 3 semanas."*

Conecta presupuesto, metas y pozo en una sola respuesta. **Ninguna app popular lo hace así de directo.**


### 2.5 Detector de suscripciones y "gastos hormiga"
- Los **gastos hormiga** se muestran como el equivalente anual: *"Tus cafés de S/ 8 suman **S/ 1,900 al año**: eso es tu meta 'Laptop'."*
- Usa los movimientos y las categorías actuales, con agrupación por comercio.


Reutiliza el reporte histórico existente (`BudgetHistoryReportService`) y las animaciones (GSAP y Framer Motion) que ya están en el proyecto.

### 2.9 Gastos compartidos ligeros
- Marcar un gasto como *"lo pagué yo, me deben S/ 30 entre 3"*.
- Lista de *"quién me debe"*, con un botón para enviar el recordatorio por WhatsApp (solo un enlace con texto, sin integración compleja).
- Muy útil en Perú, donde es habitual pagar todo con Yape y luego cobrar.

### 2.10 Sobres para fechas especiales
- Sobres para gastos que **no son mensuales pero sí previsibles**: gratificación (julio y diciembre), CTS, campaña escolar, Fiestas Patrias, Navidad, SOAT.
- Equio sugiere: *"Faltan 4 meses para la campaña escolar. Si apartas S/ 60 por ciclo llegas sin estrés."*
- Es una meta de ahorro con fecha y aporte sugerido, una extensión natural de `savings`.

---

## 3. Dos niveles de experiencia sin volverse técnica

| Función | Usuario común (Normal) | Usuario avanzado (Avanzado) |
| --- | --- | --- |
| Captura | Bandeja swipe | Reglas por comercio, unión de duplicados, filtros |
| Dashboard | "Disponible hoy" y el clima del mes | Curva de gasto contra ritmo ideal, comparativas entre ciclos |
| Presupuestos | Global y por categoría | Independientes, vinculación, pozo, simulador |
| Asistente | Preguntas y respuestas | Acciones con confirmación y resúmenes semanales |
| Reportes | "Wrapped" para compartir | PDF y **exportación CSV/Excel** |
| Metas | Meta con foto y avance | Aporte automático, prioridades entre metas, fechas especiales |

> [!NOTE]
> La regla de diseño: **el modo Avanzado añade paneles, nunca cambia el lenguaje.** Se habla de "plata disponible", "ritmo" y "apartar", no de "flujo de caja", "devengado" o "conciliación".

---



## 5. Lo que conviene **no** hacer

> [!WARNING]
> - **Pedir la clave del banco** o hacer *screen scraping*: es un riesgo legal y de seguridad, y rompe la confianza que se ha construido. El reenvío de correos es la vía correcta.
> - **Préstamos o adelantos de efectivo** al estilo Cleo: requieren regulación de la SBS y cambian la naturaleza del producto.
> - **Recomendar inversiones concretas** (acciones, fondos): es asesoría regulada. Se puede educar ("qué es un fondo mutuo"), pero no recomendar.
> - **Gamificación infantil** (monedas, mascotas que mueren): ahuyenta al usuario avanzado.
> - **Un asistente que responda sin datos**: si el asistente se equivoca una sola vez con un monto, se pierde la confianza.

---

## 6. Hoja de ruta sugerida

```mermaid
flowchart LR
    F1["Fase 1 · Hábito<br/>Bandeja swipe de borradores<br/>Aprendizaje por comercio<br/>Disponible hoy"]
    F2["Fase 2 · Anticipación<br/>Clima del mes<br/>Simulador ¿Y si…?<br/>Suscripciones y gastos hormiga"]
    F3["Fase 3 · Personalidad<br/>Asistente con tonos<br/>Wrapped del ciclo<br/>Retos y redondeo al pozo"]
    F4["Fase 4 · Ecosistema<br/>Foto/voz/Yape a la bandeja<br/>Gastos compartidos<br/>Sobres de fechas especiales y multimoneda"]
    F1 --> F2 --> F3 --> F4
```

| Fase | Por qué en este orden | Reutiliza |
| --- | --- | --- |
| 1 | Sin un registro fácil no hay datos, y sin datos nada de lo demás funciona. La captura y la bandeja son la base de la retención | Captura por correo en curso, `transactions`, `dashboard` |
| 2 | Con datos constantes, las proyecciones ya son confiables. Es el "momento wow" que diferencia a la app | `budgets` (ciclos y día ancla), `savings` |
| 3 | La personalidad se percibe mejor cuando ya hay historial que comentar | Reporte histórico, pozo, animaciones existentes |
| 4 | Amplía las fuentes y los casos sociales una vez que el núcleo es sólido | Procedencia (`source`), metas |

---

## 7. Las 5 ideas que más diferencian a Equio

1. **Bandeja swipe de borradores** capturados por correo: registrar deja de ser una tarea.
2. **"Disponible hoy"** como número protagonista: responde a la pregunta que todos se hacen.
3. **Simulador "¿Y si…?"**, que conecta compra, presupuesto, metas y pozo en una sola frase.
4. **Asistente con tonos elegibles** que solo usa datos reales y actúa con confirmación.
5. **Wrapped del ciclo y sobres para gratificación, CTS y campaña escolar**: emoción y contexto local a la vez.


---

## 8. Benchmark ampliado: análisis de más de 25 aplicaciones del ecosistema

Para no quedarse solo con las referencias clásicas, conviene evaluar cuatro grandes frentes que hoy marcan el estándar en finanzas personales: **competencia directa en Perú/LATAM**, **líderes post-Mint en EE. UU.**, **neobancos/PFM europeos** y **apps indie/open-source**.

### 8.1 Competencia directa local (Perú y LATAM)
Este es el frente más importante porque compite por el mismo usuario, los mismos bancos y los mismos hábitos (Yape, Plin, compras en cuotas, efectivo y soles/dólares).

| App | Región / Enfoque | Qué hace muy bien | Punto débil / oportunidad para Equio |
| --- | --- | --- | --- |
| **Neto** (`neto.pe`) | Perú · WhatsApp + Web + IA | Registro natural por chat, lectura de capturas de Yape/Plin, conexión a Gmail (Pro) y score de salud financiera | Enfocada en registro rápido y chat; no tiene el rigor de ciclos inmutables, subpresupuestos vinculados/independientes ni pozo de ahorro. Conectar Gmail completo genera recelo de privacidad frente a un alias de reenvío selectivo como el de Equio |
| **Luka** (`luka.com.pe`) | Perú / LATAM · WhatsApp + IA | Notas de voz, OCR de boletas físicas, lectura de Gmail y alertas de gastos hormiga | Depende mucho de WhatsApp y acceso OAuth al buzón completo; carece de un entorno de planificación profunda para usuarios algo más avanzados |
| **Ordenito** | Lima, Perú · Hábitos locales | Entiende pagos en efectivo por audio, Yape/Plin y supermercados peruanos (Plaza Vea, Tottus, Wong, Tambo) | Fuerte en captura cotidiana, débil en proyecciones de ciclo, simulaciones y gestión avanzada de presupuestos |
| **Marranito** | LATAM · WhatsApp | Presupuestos sencillos en chat con manejo separado de monedas (S/ y USD) | Interfaz limitada al chat; sin paneles visuales ni historial rico para analizar tendencias |
| **Mobills** | Brasil / LATAM | **Referente absoluto en tarjetas de crédito**: fechas de corte, vencimiento y compras en cuotas | Plan gratuito muy limitado; sin automatización bancaria confiable en Perú y con demasiada fricción manual |
| **Organizze** | Brasil / LATAM | Onboarding rapidísimo, entrada manual sin ruido y buen control de estados de cuenta de tarjeta | Carece de automatización local en Perú, multimoneda profunda e inteligencia predictiva |
| **Fintonic** | España / Chile / LATAM | Alertas de cargos duplicados, comisiones ocultas y puntaje financiero | Modelo basado en venta cruzada de productos financieros (desconfianza de privacidad) y fuerte dependencia de agregadores bancarios |
| **Splitwise** | Global (muy usado en Perú) | Estándar para dividir gastos en viajes, roomies o salidas y calcular quién le debe a quién | Solo resuelve cuentas compartidas; está desconectada del presupuesto y flujo diario de cada persona |

### 8.2 Líderes post-Mint en EE. UU. (planificación moderna e IA)

| App | Su propuesta distintiva | Qué conviene aprender / superar |
| --- | --- | --- |
| **Monarch Money** | *Flex Budgeting* (3 bloques simples), diagramas **Sankey** de flujo de dinero, colaboración en pareja/hogar sin costo extra y proyecciones | Sus diagramas Sankey y el enfoque flexible son muy claros; su costo anual en dólares y dependencia de Plaid la alejan de LATAM |
| **Copilot Money** | Estética de primer nivel, categorías con **rollover** (lo no gastado se acumula), calendario de pagos recurrentes e IA que aprende rápido de correcciones | Excelente ejemplo de cómo hacer una app potente que **se siente moderna y ligera**, nunca como una hoja de cálculo |
| **Rocket Money** | Calendario visual de suscripciones/recibos, alertas de aumentos de precio y ahorro inteligente por reglas | El servicio de negociación de recibos no aplica a Perú, pero el **calendario de cobros próximos + alerta de subida de precio** sí aporta muchísimo valor |
| **PocketGuard** | Algoritmo *"In My Pocket"* que reduce toda la contabilidad a un único monto gastable real | Valida la tesis de "Disponible hoy", pero falla en dar contexto de metas y de comportamiento |
| **Quicken Simplifi** | Plan de gasto dinámico y **Watchlists** (listas de vigilancia transversales por comercio o etiqueta sin alterar el presupuesto base) | Las *Watchlists* son una joya: permiten vigilar "Delivery" o "Viaje" sin crear ni romper categorías |
| **Origin Financial** | Presupuestos dinámicos que se adaptan a meses atípicos (fiestas, vacaciones) mediante historial | Muy valioso para estacionalidad peruana (marzo escolar, julio, diciembre) |
| **Sequence** | "Sistema operativo del dinero": reglas visuales tipo diagrama (*al cobrar → 20 % ahorro, 50 % fijos, 30 % libre*) | No podemos mover dinero bancario real en Perú, pero sí podemos ofrecer ese **ritual visual de reparto** al iniciar cada ciclo o cobrar |
| **Qube Money** | Sobres digitales con **pre-compromiso** (fricción positiva antes de gastar) | Su psicología de "decidir antes de comprar" se puede trasladar a una pausa anti-impulso sin exigir cuenta bancaria propia |
| **Honeydue** | Finanzas en pareja con **privacidad granular** (decides qué gastos compartes y cuáles siguen siendo privados + chat/reacciones por transacción) | Resuelve la razón #1 por la que las parejas no usan apps financieras juntas: miedo a perder privacidad individual |
| **Goodbudget** | Sobres clásicos y *sinking funds* (fondos para gastos no mensuales) sin sincronización bancaria | Demuestra que un modelo manual/semi-manual triunfa si los sobres y fondos de reserva son cristalinos |

### 8.3 Líderes europeos y Neobancos PFM (automatización y hábitos)

| App | Su propuesta distintiva | Qué conviene aprender / superar |
| --- | --- | --- |
| **Monzo** (Pots & *Salary Sorter*) | **Salary Sorter**: el día de pago repartes tu ingreso en un toque entre gastos fijos, gasto libre y metas (*Pots*) | El "Ritual de Día de Pago" es uno de los momentos de mayor satisfacción emocional en fintech |
| **Revolut** (Pockets / Vaults) | **Multiplicadores de redondeo** (x2, x5, x10), subcuentas multimoneda y analítica limpia en tiempo real | Añadir multiplicador opcional al redondeo hacia el **pozo de ahorro** hace el ahorro mucho más potente y personalizable |
| **Plum** | Reglas conductuales creativas (ahorrar un monto pequeño en días de lluvia, retos semanales progresivos) | Demuestra que el ahorro automático funciona mejor cuando tiene reglas lúdicas y casi invisibles |
| **Snoop** | Alertas breves e ingeniosas de **velocidad de gasto** (*"estás gastando más rápido que tu promedio a mitad de mes"*) | Aporta claridad proactiva en una línea sin abrumar con gráficos |
| **Emma** | Vista unificada de patrimonio neto, detector de suscripciones y división de gastos entre amigos | Buena referencia de cómo unificar seguimiento, suscripciones y gastos compartidos sin fragmentar la app |

### 8.4 Apps indie, open-source y especializadas (UX artesanal y privacidad)

| App | Su propuesta distintiva | Qué conviene aprender / superar |
| --- | --- | --- |
| **Actual Budget** | **Modo Privacidad ("Scramble" / botón de ojito)** que oculta todos los montos al instante, velocidad instantánea y plantillas de presupuesto | El botón de modo privacidad es indispensable para usar una app financiera en la oficina, universidad o transporte público |
| **Lunch Money** | Períodos de presupuesto alineados al día de pago, multimoneda nativa y **API abierta / webhooks** (Zapier, Make, Atajos de iOS) | Su concepto de períodos personalizados coincide con el día ancla de Equio; un webhook/atajo personal enamora al usuario avanzado |
| **Cashew** | Entrada manual en **menos de 3 segundos**, registro de préstamos/deudas personales y gestos móviles fluidos | Recordatorio clave: aun con captura por correo, el gasto en efectivo debe poder anotarse en 3 segundos |
| **Buddy** | Barras de salud con gradientes de color intuitivos y presupuestos compartidos sin fricción | Gran referente visual para el modo Normal |
| **Toshl Finance** | Etiquetas transversales flexibles y tono con humor ligero (monstruos financieros) | Refuerza que hablar de dinero no tiene por qué ser frío ni punitivo |
| **PocketSmith** | **Calendario interactivo de flujo de caja** que muestra cuándo caen pagos frente a días de cobro y escenarios futuros | Equio ya tiene `HistoryCalendar`; extenderlo hacia adelante con cobros esperados lo vuelve único |
| **Bluecoins** | **Privacidad sin login bancario** (captura por notificaciones/SMS locales) y reportes potentes | Valida el posicionamiento de "cero contraseñas bancarias" como argumento central de confianza |
| **Spendee / Money Lover** | Presupuestos por **evento temporal** (un viaje, una boda, una mudanza) y carteras compartidas | Muy útil para gastos extraordinarios que no deben distorsionar el presupuesto mensual habitual |

---

## 9. Nuevas innovaciones sugeridas tras el benchmark ampliado

Las siguientes ideas **complementan** las de las secciones 1–7 y cubren oportunidades concretas descubiertas en el benchmark anterior, manteniendo siempre el equilibrio entre usuario común y usuario avanzado.

### 9.1 Modo Privacidad en 1 clic ("Modo discreto") — *inspirado en Actual Budget*
- Un ícono de ojo en la barra lateral o superior (y atajo de teclado, ej. `Shift + P`) que difumina o reemplaza todos los montos visibles (`S/ ••••`) manteniendo intactas las proporciones, porcentajes y colores.
- Ideal para abrir Equio en el trabajo, el bus o al recomendar la app a un amigo sin exponer tus ingresos ni tu saldo.
- **Encaje técnico:** 100 % frontend (contexto de preferencia visual en memoria/localStorage, cero impacto en backend).

### 9.2 Pausa anti-impulso ("Lo dejo enfriar 48 h") conectada al Pozo de Ahorro — *Finanzas conductuales + Qube*
- Cuando el usuario tiene ganas de una compra no planeada, la guarda en una lista rápida *"En pausa"* con monto y temporizador (24 h, 48 h o 7 días).
- Al terminar el conteo, Equio pregunta: *"¿Todavía quieres estos audífonos de S/ 180?"*.
  - Si responde **"Sí, lo compro"**: se registra con tranquilidad (y puede simularse antes con "¿Y si…?").
  - Si responde **"Ya se me pasó"**: aparece un botón heroico **"Enviar S/ 180 al Pozo de Ahorro"** (o a una meta).
- **Por qué diferencia:** convierte una tentación evitada en una recompensa inmediata y visible dentro del Pozo que ya tiene Equio.

### 9.3 Granja de Deseos ("Wish Farm") — *inspirado en YNAB*
- Una pestaña o sección ligera dentro de Metas pensada para **gustos sin culpa** (a diferencia de metas serias como fondo de emergencia o estudios).
- El usuario anota todos sus deseos, pero solo puede tener **2 o 3 activos ("regándose")** al mismo tiempo usando sobrantes del pozo de ahorro.
- Combate la "fatiga presupuestaria": ahorrar deja de sentirse como castigo porque siempre hay un gusto cercano avanzando.

### 9.4 Ritual de Día de Pago — *inspirado en Monzo Salary Sorter + Kakeibo + Sequence*
- Al registrar el ingreso principal del ciclo (o al abrir un ciclo nuevo), Equio ofrece un asistente sereno de 30 segundos en 3 pasos:
  1. Confirmar cuánto entró este ciclo.
  2. Repartir con deslizadores visuales: presupuesto global, apartado a ahorro/sobres de fechas especiales y metas.
  3. Elegir opcionalmente un **foco del ciclo** (*"Este mes quiero cuidar delivery"* o *"Priorizar mi meta de viaje"*).
- En modo **Avanzado**, el usuario puede guardar **plantillas de reparto** (ej. "Mes normal" vs. "Mes con gratificación") para aplicarlas en un toque.

### 9.5 Gestión ligera de Tarjeta de Crédito y Compras en Cuotas — *inspirado en Mobills / Organizze*
- En Perú y LATAM, las compras en cuotas sin intereses son el principal origen de desorden financiero y **casi ninguna app moderna en inglés las entiende bien**.
- Sin introducir contabilidad compleja de doble partida:
  - Al crear o confirmar un borrador de correo, el usuario puede activar **"En cuotas"** (ej. `3 cuotas de S/ 120` o `S/ 360 en 3 cuotas`).
  - Equio imputa la cuota correspondiente al ciclo actual y proyecta automáticamente las cuotas restantes en los ciclos futuros, avisando cuánto ya tienes comprometido del próximo mes antes de que empiece.
  - Opcionalmente en Avanzado, configurar el **día de corte y día de pago** de 1 o 2 tarjetas para ver el monto estimado del próximo recibo.

### 9.6 Diagrama de Flujo de Dinero (Sankey) en el Cierre de Ciclo — *inspirado en Monarch + Kakeibo*
- **Equio ya incluye Apache ECharts 6** (`equio_frontend/src/components/charts/EChartRenderer.tsx`), que soporta gráficos `SankeyChart` de forma nativa sin agregar nuevas dependencias pesadas.
- En el reporte de presupuesto cerrado (junto al *Wrapped* y el PDF), un flujo visual muestra: `Ingresos / Presupuesto → Categorías principales + Ahorro reservado + Sobrante al Pozo`.
- Al hacer clic en cualquier flujo se filtran los movimientos de esa rama. Es inmediato de entender para el usuario común y profundamente informativo para el avanzado.

### 9.7 Calendario Mixto: Pasado + Futuro — *inspirado en PocketSmith + Rocket Money*
- Equio ya cuenta con `HistoryCalendar.tsx` y el endpoint `/api/v1/movements/dates`.
- Evolucionarlo para mostrar en la misma vista mensual:
  - **Días pasados:** puntos de actividad real (ingresos/gastos ya ocurridos).
  - **Días futuros del ciclo:** compromisos previstos (suscripciones detectadas, cuotas de tarjeta, fecha de cierre/renovación del ciclo).
- Permite detectar de un vistazo "semanas pesadas" antes de gastar de más el fin de semana anterior.

### 9.8 Etiqueta emocional rápida ("¿Por qué / valió la pena?") — *inspirado en Kakeibo*
- Totalmente opcional y nunca obligatoria: al confirmar un borrador en la bandeja *swipe* (o al revisar un gasto), el usuario puede tocar un ícono discreto de contexto: **Planeado** · **Gusto consciente** · **Impulso/Antojo** · **Estrés/Cansancio** · **Imprevisto**.
- Al cierre del ciclo, Equio revela un hallazgo conductual humano: *"El 85 % de tus gastos planeados estuvieron en presupuesto; tus 6 excesos del mes ocurrieron viernes por la noche marcados como 'cansancio'"*.

### 9.9 Listas de Vigilancia y Presupuestos por Evento ("Watchlists") — *inspirado en Simplifi + Money Lover + Toshl*
- Etiquetas o contenedores temporales transversales (ej. `#ViajeArequipa`, `#Mudanza`, `#RegalosNavidad`, `#Delivery`) que agrupan gastos de distintas categorías sin ensuciar ni desbalancear tus categorías base.
- Un presupuesto por evento tiene inicio, fin y tope propio (opcionalmente excluible del presupuesto mensual normal si se financia desde una meta o el pozo).

### 9.10 División de boleta en la bandeja ("Quick Split") — *inspirado en Kakeibo / Receipt Itemization*
- Cuando llega un correo de supermercado o tienda por departamentos (`Tottus S/ 210`), en la misma tarjeta de confirmación el usuario puede pulsar **"Dividir"** y repartir rápidamente (`S/ 145 Comida` + `S/ 65 Hogar`).
- Resuelve el problema clásico donde una sola compra grande distorsiona toda una categoría.

### 9.11 Rollover opcional por categoría — *inspirado en Copilot Money + YNAB*
- Hoy el remanente del ciclo global alimenta el **pozo de ahorro**, lo cual es excelente.
- En modo **Avanzado**, permitir marcar categorías puntuales de gasto irregular (*Salud*, *Ropa*, *Mantenimiento*) con la opción **"Acumular sobrante"**: si este mes gastaste S/ 50 de S/ 150 en Ropa, el próximo ciclo arranca con S/ 250 en esa categoría sin mezclarlo con el pozo general.

### 9.12 Alertas de velocidad de gasto y estacionalidad — *inspirado en Snoop + Origin*
- Mensajes breves y no intrusivos en el dashboard cuando una categoría acelera demasiado pronto: *"Vas al 65 % de Comida cuando recién llevas 10 días del ciclo"*.
- Al crear un nuevo ciclo en meses históricamente altos (julio, diciembre, marzo), sugerir ajustes basados en el cierre del mismo mes del año anterior si existe historial.

### 9.13 Entrada manual en < 3 segundos + Webhook/Atajos personales — *inspirado en Cashew + Lunch Money*
- **Para el usuario común (efectivo/calle):** botón rápido con teclado numérico directo (monto primero), sugerencia inteligente de categoría por hora del día (ej. 1:00 p. m. → *Comida*, 8:00 a. m. → *Transporte*) y guardado en 2 toques.
- **Para el usuario avanzado:** un endpoint personal autenticado por token revocable (sin exponer la sesión principal) para enviar borradores desde **Atajos de iPhone (al pagar con Apple Pay o doble toque trasero)** o automatizaciones de Android (MacroDroid/Tasker). Todos caen en la misma bandeja de confirmación.

### 9.14 Modo Pareja / Hogar con privacidad granular (visión a mediano plazo) — *inspirado en Monarch + Honeydue*
- Más allá de dividir un gasto puntual con amigos, ofrecer un **"Sobre Compartido de Hogar"** entre dos cuentas de Equio:
  - Solo los movimientos etiquetados o creados en el sobre compartido son visibles para ambos (con reacciones o notas breves).
  - Los ingresos personales, metas privadas y gastos individuales permanecen 100 % aislados bajo el modelo RLS de cada usuario.

---

## 10. Mapa de posicionamiento: el espacio libre donde Equio puede ganar

```mermaid
flowchart TB
    subgraph LocalWA["Apps locales por WhatsApp (Neto, Luka, Ordenito)"]
        L1["Entrada fácil (Yape/Plin/voz) pero baja profundidad de presupuesto y OAuth amplio de Gmail"]
    end

    subgraph GlobalUS["Apps globales modernas (Monarch, Copilot, Cleo, YNAB)"]
        G1["Gran UX/IA pero pensadas para EE. UU.: Plaid, cobro en USD, sin cuotas ni contexto peruano"]
    end

    subgraph Classic["Trackers clásicos (Wallet, Mobills, Cashew, Actual)"]
        C1["Buenos registros y reportes pero miran hacia atrás y exigen disciplina manual"]
    end

    subgraph EquioSpace["Espacio único de Equio"]
        E1["Captura por alias de correo (privacidad real) + Bandeja swipe + Disponible hoy + Ciclos y Pozo de ahorro + Adaptación Perú + Modo Normal y Avanzado"]
    end

    LocalWA -.->|"Equio supera en rigor, privacidad y planificación"| EquioSpace
    GlobalUS -.->|"Equio supera en contexto local y accesibilidad"| EquioSpace
    Classic -.->|"Equio supera en automatización y guía prospectiva"| EquioSpace
```

| Dimensión | Neto / Luka / Ordenito | Cleo / Monarch / Copilot | Wallet / Mobills / Actual | **Propuesta de Equio** |
| --- | --- | --- | --- | --- |
| Privacidad en captura | OAuth a todo Gmail o envío a bots externos | Plaid / credenciales bancarias (no funciona en Perú) | Manual o agregadores pagados | **Alias dedicado de reenvío selectivo** + RLS forzado en BD |
| Esfuerzo diario | Muy bajo (chat/screenshot) | Muy bajo (solo EE. UU./Europa) | Medio–alto (manual) | **Muy bajo**: bandeja swipe + aprendizaje por comercio + entrada < 3 s |
| Rigor presupuestario | Básico | Alto (Monarch/YNAB) o bajo (Cleo) | Alto (Actual/Mobills) | **Alto sin fricción**: ciclos con día ancla, cierres inmutables, Normal/Avanzado y Pozo |
| Guía hacia adelante | Limitada | Buena (Copilot/Simplifi) | Baja (salvo PocketSmith) | **Central**: "Disponible hoy", clima del mes, "¿Y si…?" y pausa anti-impulso |
| Contexto Perú/LATAM | Muy alto | Nulo | Parcial (Mobills en cuotas) | **Muy alto**: bancos locales, cuotas, gratificación/CTS, S/ y USD |

---

## 11. Priorización de las nuevas ideas sobre la arquitectura actual de Equio

| Prioridad | Funcionalidad | Beneficia a | Esfuerzo estimado | Piezas existentes que aprovecha |
| --- | --- | --- | --- | --- |
| **Quick Win** | Modo Privacidad (ojito / `Shift+P`) | Común y Avanzado | Muy bajo | Solo frontend (contexto UI + utilidad `formatCurrency.ts`) |
| **Quick Win** | Diagrama Sankey en cierre de ciclo | Común y Avanzado | Bajo | **Apache ECharts 6** ya instalado + `BudgetHistoryReportService` |
| **Quick Win** | Alertas de velocidad de gasto | Común | Bajo | `DashboardService` + fechas de ciclo actuales |
| **Quick Win** | División rápida de boleta en bandeja | Común y Avanzado | Bajo–medio | Bandeja de borradores + `CreateMovementService` |
| **Quick Win** | Entrada rápida < 3 s (monto primero + sugerencia por hora) | Común | Bajo–medio | `NewMovementModal.tsx` + historial reciente |
| **Alto Valor** | Pausa anti-impulso (48 h) conectada al Pozo | Común y Avanzado | Medio | `SavingsPoolService` + tabla ligera de deseos pausados |
| **Alto Valor** | Ritual de Día de Pago (reparto en 1 toque) | Común y Avanzado | Medio | `BudgetService`, `SavingGoalService` y plantillas de usuario |
| **Alto Valor** | Calendario Mixto (pasado + futuros vencimientos) | Común y Avanzado | Medio | `HistoryCalendar.tsx` + detector de recurrentes |
| **Alto Valor** | Etiqueta emocional opcional ("¿Valió la pena?") | Común | Bajo–medio | Campo opcional en `movements` + resumen en Wrapped/reporte |
| **Alto Valor** | Granja de Deseos ("Wish Farm") | Común | Medio | Extensión de `SavingGoal` + transferencias desde `SavingsPool` |
| **Alto Valor** | Watchlists / Presupuestos por Evento | Avanzado | Medio | Tabla de etiquetas por movimiento + vista filtrada |
| **Alto Valor** | Rollover opcional por categoría | Avanzado | Medio | `BudgetCycleProcessor` + bandera por presupuesto |
| **Estratégico** | Tarjetas de crédito y compras en cuotas ligeras | Común y Avanzado | Medio–alto | Nuevo concepto ligero de plan de cuotas conectado a ciclos futuros |
| **Estratégico** | Webhook / Atajos iOS-Android a bandeja | Avanzado | Medio | Token personal revocable + mismo pipeline de borradores del correo |
| **Estratégico** | Modo Pareja / Sobre Compartido con privacidad granular | Común y Avanzado | Alto | Nuevo dominio de membresía compartida cuidando políticas RLS |
| **Quick Win** | Centro de Preferencias y restablecimiento de avisos en Ajustes | Común y Avanzado | Bajo | `SettingsPage.tsx` + `browserStorage.ts` (preferencias locales no sensibles) |

---

## 12. Centro de preferencias de interfaz y restablecimiento en Ajustes *(pendiente / aún sin implementar)*

A medida que Equio incorpora opciones de "No volver a mostrar" (como el checkbox del modal de cierre de presupuesto para ocultar la explicación en futuros cierres) o futuras ayudas contextuales, el usuario necesita un lugar único y predecible para cambiar de opinión.

### Qué incluiría esta vista en `Ajustes` (`SettingsPage`)
1. **Confirmaciones y ayudas:**
   - Interruptor para activar o desactivar el modo compacto al cerrar un presupuesto (`equio.budgets.compactClosePrompt`, sincronizado con el checkbox *"No volver a mostrar esta explicación"*).
   - Interruptores equivalentes para futuros avisos u onboarding (bandeja *swipe*, tutorial de historial, recordatorios de metas).
2. **Visualización y privacidad de interfaz:**
   - Preferencia del **Modo discreto / privacidad** (ocultar montos por defecto al abrir la app).
   - Preferencias visuales locales (ej. orden de tarjetas de presupuestos, estado de animaciones reducidas).
3. **Botón "Restablecer avisos y preferencias locales":**
   - Un único botón con confirmación ligera que devuelve todas las ayudas, explicaciones y preferencias visuales del navegador a su estado inicial, **sin tocar datos financieros ni la sesión activa**.

> [!NOTE]
> Este panel forma parte de la capa de preferencias locales del navegador (`browserStorage.ts`) y puede crecer sin migraciones de base de datos, salvo las preferencias que ya viven en el perfil del usuario (idioma, moneda, tema, formato horario y modo de presupuestos).
