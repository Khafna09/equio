# D004: Radar local, español de Perú

Cuenta desechable **6**, moneda PEN, límite S/ 15,00, segunda pasada activa. Son 511 movimientos (504 gastos y 7 ingresos) en 90 días. En la ventana inicial de 30 días hay 250 gastos y 4 ingresos antes de aplicar el límite u otros filtros. Las etiquetas de este documento no se cargan en la base ni se envían a Jev.

## Carga

1. En la cuenta 6, activa el Radar y el permiso para usar Jev. Fija el límite en S/ 15,00 y la moneda en PEN.
2. Crea, solo si faltan, **Comida, Mercado, Transporte, Educación, Servicios, Ocio y Salud**. No borres categorías ajenas. Debe existir una sola categoría con cada nombre en esa cuenta.
3. Detén el backend con Ctrl+C. En pgAdmin, abre Query Tool conectado a la base local `equio`. En `../backend/scripts/radar-local/D004_cargar.sql` sustituye el `NULL` de `account_email` por el correo de la cuenta 6 y ejecuta todo el archivo. Debe aparecer un aviso con 511 movimientos, ID 6 y la ventana. El script aborta si ya hay movimientos, por lo que no hay que ejecutarlo dos veces.
4. Reinicia el backend y el frontend. En Preferencias > Resumen de gastos frecuentes > Pruebas locales del Radar, selecciona **Mis movimientos**. Ejecuta **Reevaluar sin IA** y luego **Simular con Jev** en la misma ventana y con el mismo límite. No hace falta activar la generación programada.

## Casos esperados

Estos subtotales corresponden a la ventana inicial indicada por el aviso de carga. Si cambia el día de corte, vuelve a comparar ambas variantes con la misma ventana; los importes esperados pueden variar.

| Clase | Notas | Referencia sin unir | Resultado a comprobar |
|---|---|---|---|
| Variante local | sánguche pollo / sanguche de pollo | 6 × S/ 6 + 4 × S/ 6,50 | 10 por S/ 62,00 con o sin Jev |
| Variante local | agua gas / agua con gas | 5 × S/ 3 + 4 × S/ 3,50 | 9 por S/ 29,00 con o sin Jev |
| Equivalencia | mototaxi / pasaje mototaxi | S/ 24 + S/ 15 | 13 por S/ 39,00 |
| Equivalencia | estacionamiento / parqueo | S/ 25 + S/ 20 | 9 por S/ 45,00 |
| Equivalencia | bici pública / bicicleta pública | S/ 20 + S/ 16 | 9 por S/ 36,00 |
| Variante de consumo | helado / helado de lúcuma | S/ 30 + S/ 24 | 9 por S/ 54,00; excluir helado en caja |
| Equivalencia | impresión separata / impresiones separatas | S/ 10 + S/ 10 | 9 por S/ 20,00 |
| Variante de consumo | chifles / chifles salados | S/ 24 + S/ 18 | 10 por S/ 42,00 |
| Ambiguo | refresco / limonada | S/ 25 y S/ 20 | Abstenerse sin evidencia adicional |
| Ambiguo | desayuno / pan con huevo | S/ 45 y S/ 36 | La ocasión no prueba la compra |
| Ambiguo | recarga / saldo celular | S/ 25 y S/ 20 | No asumir que la recarga es móvil, ni unir con recarga bus |
| Ambiguo | gasolina / combustible | S/ 48 y S/ 48 | La nota genérica no identifica el tipo |

**Controles:** mantener separados el sánguche de pavo y el de pollo aun al mismo precio, helado en caja y helado preparado, pasaje de mototaxi y lavado de moto, agua en bidón y agua con gas, y recarga de bus y saldo celular. `Tambo` puede normalizar mayúsculas pero no identificar un producto. `Mazamorra` concentra 6 compras en 2 días: no debe avisar por frecuencia sola. `Anticuchos`: S/ 30,00 dentro del límite y S/ 45,01 de total. Los ingresos llamados `mototaxi` y `chifles` no se suman a los gastos. Notas ausentes, `yape` y `pago qr` no identifican una compra.

## Cuota local

Mantén 20.000 tokens estimados por evaluación para comparar con D003. Sube el presupuesto mensual local a 300.000 por usuario y 2.000.000 globales. No borres los contadores. Si la cuenta 6 parte sin consumo, tiene margen local para 15 evaluaciones de 20.000 estimados si la cuota global tiene espacio; el consumo reportado, los reintentos o el límite del proveedor pueden reducir ese margen. Esto no recarga TypeSafe ni cambia Render.

Registra ventana, lote, tokens estimados y reportados, grupos y top 3 por separado. Distingue par no enviado, par evaluado pero no confirmado, ambigüedad razonable y unión incorrecta. Primero compara contra la tabla fija; no cambies categorías ni umbrales entre las dos ejecuciones.
