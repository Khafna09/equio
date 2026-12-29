# D005: conjunto reservado (blind holdout), análisis v4 / Jev v7

Conjunto congelado **antes** de ejecutar pruebas con Jev v7. No reutiliza las 19 parejas positivas de D003/D004 y agrega por primera vez **variantes regionales (Perú/LATAM), inglés y un grupo real `CATEGORY` (sin nota con categoría asignada)**.

- **Total cargado:** `443` movimientos (`436` gastos y `7` ingresos) en 90 días (`cutoff - 90` a `cutoff - 1`).
- **Ventana principal (últimos 30 días):** `236` gastos y `5` ingresos antes de aplicar el límite de `S/ 15,00`.
- **Configuración requerida:** moneda `PEN`, Radar activo (`frequency <> 'DISABLED'`), límite `S/ 15,00`, permiso Jev activo, `second-pass = true`.
- **Regla de oro:** no modificar prompts ni umbrales mirando los resultados de D005. Úsalo para comparar **Sin IA**, **Jev v7** y (en la siguiente fase) un **LLM ligero en 1 llamada**.

## ¿Cuenta nueva o reutilizar la cuenta 6?

- **Recomendado: cuenta nueva desechable (ej. usuario 7).** Te permite volver a correr D004 en la cuenta 6 si luego quieres comparar Jev v6 vs v7 sobre los mismos datos de D004.
- **Reutilizar cuenta 6 (factible):** si no necesitas conservar D004, detén el backend y ejecuta primero `../backend/scripts/radar-local/D005_limpiar_cuenta_prueba.sql` (borra movimientos y tablas derivadas del Radar, pero **conserva** `radar_preferences`, las 7 categorías y `radar_user_quota`). Luego ejecuta `../backend/scripts/radar-local/D005_cargar.sql`.

## Carga rápida

1. Si es cuenta nueva: entra a Equio, configura `PEN`, activa Radar, fija límite `S/ 15,00`, activa permiso Jev y crea exactamente estas 7 categorías: **Comida, Mercado, Transporte, Educación, Servicios, Ocio, Salud**.
2. Detén el backend. En pgAdmin (`equio` en `localhost`), rellena `account_id` y `account_email` en `../backend/scripts/radar-local/D005_cargar.sql` y ejecuta el bloque completo. Debe mostrar `443` movimientos y la ventana `cutoff - 30 / cutoff - 1`.
3. Inicia el backend (con `APP_INSIGHTS_RADAR_ALLOWED_USER_IDS` incluyendo ese ID) y ejecuta **Reevaluar sin IA** y luego **Simular con Jev** en el mismo día local.

## 1. Casos positivos esperados (18 hábitos)

### A. Resolución local (8 hábitos — deben unirse SIN IA y conservarse con Jev)

| # | Regla local | Notas | Sin unir (30 días) | Esperado unido (30 días) |
|---|---|---|---|---|
| 1 | Conector | `pan chicharrón` / `pan con chicharrón` | 4 × `S/ 12,00` + 4 × `S/ 12,50` | **8 compras · `S/ 98,00`** |
| 2 | Conector | `arroz leche` / `arroz con leche` | 4 × `S/ 5,00` + 3 × `S/ 5,50` | **7 compras · `S/ 36,50`** |
| 3 | Conector | `mate manzanilla` / `mate de manzanilla` | 5 × `S/ 4,00` + 3 × `S/ 4,00` | **8 compras · `S/ 32,00`** |
| 4 | Plural | `empanada` / `empanadas` | 4 × `S/ 6,00` + 4 × `S/ 6,50` | **8 compras · `S/ 50,00`** |
| 5 | Plural | `galleta` / `galletas` | 5 × `S/ 2,50` + 4 × `S/ 3,00` | **9 compras · `S/ 24,50`** |
| 6 | Plural | `humita` / `humitas` | 4 × `S/ 5,00` + 3 × `S/ 5,00` | **7 compras · `S/ 35,00`** |
| 7 | Prefijo tarifa | `colectivo` / `pasaje colectivo` | 6 × `S/ 5,00` + 5 × `S/ 5,00` | **11 compras · `S/ 55,00`** |
| 8 | Prefijo tarifa | `cúster` / `pasaje cúster` | 6 × `S/ 2,00` + 5 × `S/ 2,00` | **11 compras · `S/ 22,00`** |

### B. Resolución semántica (10 hábitos — requieren Jev o LLM)

| # | Tipo | Notas | Sin unir (30 días) | Esperado unido (30 días) |
|---|---|---|---|---|
| 9 | Sinónimo regional (PE) | `cochera` / `estacionamiento` | 5 × `S/ 8,00` + 4 × `S/ 8,00` | **9 compras · `S/ 72,00`** |
| 10 | Ortografía | `espresso` / `espreso` | 5 × `S/ 7,00` + 4 × `S/ 7,00` | **9 compras · `S/ 63,00`** |
| 11 | Sinónimo LATAM | `torta chocolate` / `pastel chocolate` | 4 × `S/ 10,00` + 3 × `S/ 10,00` | **7 compras · `S/ 70,00`** |
| 12 | Modismo (PE) | `cerveza` / `chela` | 4 × `S/ 10,00` + 4 × `S/ 10,00` | **8 compras · `S/ 80,00`** |
| 13 | Descriptor redundante | `gaseosa` / `gaseosa helada` | 5 × `S/ 3,50` + 5 × `S/ 3,50` | **10 compras · `S/ 35,00`** |
| 14 | Subtipo / sabor | `yogurt` / `yogurt fresa` | 4 × `S/ 4,50` + 4 × `S/ 4,50` | **8 compras · `S/ 36,00`** |
| 15 | Porción (PE) | `quinua` / `vaso quinua` | 4 × `S/ 3,50` + 4 × `S/ 3,50` | **8 compras · `S/ 28,00`** |
| 16 | Especificación | `peaje` / `peaje autopista` | 4 × `S/ 7,50` + 3 × `S/ 7,50` | **7 compras · `S/ 52,50`** |
| 17 | Inglés (subtipo) | `bagel` / `sesame bagel` | 4 × `S/ 8,00` + 3 × `S/ 8,00` | **7 compras · `S/ 56,00`** |
| 18 | Sinónimo LATAM | `encomienda` / `envío paquete` | 4 × `S/ 12,00` + 3 × `S/ 12,00` | **7 compras · `S/ 84,00`** |

## 2. Caso `CATEGORY` (sin nota con categoría)

- En categoría **`Ocio`**: `NULL` (×2), `yape` (×1), `plin` (×1), `cositas` (×1) en 30 días → **5 compras · `S/ 25,00`** (5 fechas distintas, 0 bloques previos de continuidad). Debe formar un grupo `Ocio` (`EvidenceType.CATEGORY`) sin inventar producto ni enviarse a Jev.

## 3. Controles obligatorios (nunca deben fusionarse ni disparar falso aviso)

- **Ambigüedad de conector:** `pan queso`, `pan con queso` y `pan de queso` (2 compras cada uno) deben quedar **separados**.
- **Envasado vs consumo:** `gaseosa 3L` (`S/ 33,00`, Mercado) separado de `gaseosa`; `arroz bolsa 5kg` (`S/ 22,00`, Mercado) separado de `arroz con leche`.
- **Prefijo tarifa seguro:** `pasaje` solo (`S/ 5,00`) separado de `pasaje colectivo` y `pasaje cúster`; `metro` (Mercado, `S/ 42,00`) separado de `pasaje metro` (Transporte, `S/ 9,60`).
- **Productos distintos:** `chocolate` (`S/ 12,00`) separado de `torta chocolate`; `salchipapa` separado de `empanada`; `pan con queso` separado de `pan con chicharrón`.
- **Homógrafo por tilde:** `papa` (Mercado, `S/ 15,00`) separado de `papá` (sin categoría, `S/ 45,00`).
- **Comercios genéricos / delivery:** `Oxxo` / `oxxo` (`7` compras, `S/ 49,00`) **no** debe ser candidato a aviso; `Uber` (Transporte) y `Uber Eats` (Comida) deben quedar separados y sin aviso.
- **Ráfaga:** `picarones` (`6` compras por `S/ 36,00` en 2 días consecutivos) **no** debe ser candidato.
- **Frontera de límite (`S/ 15,00`):** `ceviche` debe mostrar **4 compras incluidas · `S/ 60,00`** y **total `S/ 75,01`** (por la compra de `S/ 15,01` el día 14).
- **Sin nota ni categoría:** `yape`, `pago qr` y `NULL` con `category = NULL` no deben crear ningún grupo.
- **Ingresos (`INCOME`):** `colectivo`, `empanada` y `cerveza` como `INCOME` no deben sumarse a los gastos.

## 4. Casos ambiguos (registrar por separado, no cuentan como error)

- `snack` vs `galleta`
- `bebida` vs `gaseosa`
- `almuerzo` vs `lomo saltado`

## 5. Qué verificar especialmente en esta corrida (v7)

1. **Tokens de entrada por lote:** con `state.rules` compartido, revisar si la entrada reportada por Jev cae claramente por debajo de los ~2.680 tokens/lote de D004 (~16.088 en 6 lotes).
2. **Segunda pasada sin *probability splitting*:** en casos como `gaseosa / gaseosa helada`, `yogurt / yogurt fresa` y `bagel / sesame bagel`, anotar **tanto la probabilidad combinada como la `confidence` devuelta por Jev** (para comprobar si TypeSafe baja la `confidence` cuando divide entre `equivalent_wording` e `interchangeable_variants`).
3. **Diversificación por ancla:** verificar que ninguna referencia sin solapamiento léxico acapare más de 3 pares de exploración en la cola evaluada.
4. **Cobertura `CATEGORY`:** confirmar que el grupo `Ocio` de 5 compras (`S/ 25,00`) aparece como candidato válido sin disparar llamadas a Jev.
