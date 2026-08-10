# FIME — Plan de implementación

App **Android nativa** (Kotlin + Jetpack Compose + Room) para el control de tarjetas de crédito.
100% **offline / local**: sin backend, sin nube. La app **no pide permiso de INTERNET**, lo que
garantiza por diseño que ningún dato sale del teléfono.

---

## 1. Objetivo

Una app simple que:

1. **Lee automáticamente los SMS** del banco tipo *"Bancolombia le informa Compra por $X en COMERCIO
   con TCredito *5678…"* y guarda cada movimiento en una base de datos local.
2. **Dashboard**: muestra las tarjetas del usuario y cuánto debe en cada una.
3. **Importa extractos** (archivo `.xlsx` como el de Bancolombia) hacia la base de datos.
4. **Amortización + escenarios**: cuánto es el pago mínimo del mes, cuánto interés lleva/va a pagar,
   y un simulador donde el usuario define cuánto quiere abonar y ve el impacto.

---

## 2. Stack técnico

| Capa            | Tecnología |
|-----------------|-----------|
| Lenguaje        | Kotlin |
| UI              | Jetpack Compose + Material 3 |
| Arquitectura    | MVVM (ViewModel + StateFlow) + Repository |
| Base de datos   | Room (SQLite) — local |
| SMS             | `BroadcastReceiver` + permisos `RECEIVE_SMS` / `READ_SMS` |
| Import `.xlsx`  | `org.dhatim:fastexcel-reader` (ligero, sin las 15 MB de Apache POI) |
| Inyección deps  | Hilt (opcional; se puede empezar manual) |
| Mín. SDK        | API 26 (Android 8) |

> **Privacidad por diseño:** el `AndroidManifest` no declara `android.permission.INTERNET`.
> Aunque una librería intentara enviar datos, el sistema lo bloquea.

---

## 3. Modelo de datos (entidades Room)

El SMS del banco reporta **tarjetas de crédito Y cuentas**, así que el modelo se generaliza a un
**`Instrumento`** (no solo "tarjeta").

```
Instrumento
  id, tipo (TARJETA_CREDITO | CUENTA), alias, last4 (5678 / 1234),
  issuer (Bancolombia), moneda (COP), activa
  -- solo TARJETA_CREDITO: cupoTotal, tasaMensual (0.021285), tasaEA (0.287548)
  -- solo CUENTA:          saldoInicial (opcional, para poder llevar saldo corrido)

Statement (Extracto)   -- aplica sobre todo a tarjetas
  id, instrumentoId, periodoInicio, periodoFin, pagarAntesDe,
  pagoMinimo, pagoTotal, saldoAnterior, comprasDelMes,
  interesesCorrientes, otrosCargos, cupoDisponible, fuente (xlsx|manual)

Movimiento (Transacción)
  id, instrumentoId, statementId?, tipo, fecha, hora,
  valor, moneda,
  contraparte,          -- comercio / beneficiario / llave / cuenta destino
  numeroAutorizacion?,  -- solo compras con tarjeta / extracto
  cuotaActual?, cuotaTotal? (de "5/36"), valorCuota?,
  interesMensual?, interesAnual?, saldoPendiente?,
  fuente (sms|xlsx|manual), rawSms, conciliado (bool)

  tipo ∈ { COMPRA, PAGO, AVANCE, ABONO, TRANSFERENCIA_SALIDA,
           TRANSFERENCIA_ENTRADA, OTRO }
  -- COMPRA/AVANCE en TARJETA  → aumenta deuda
  -- ABONO/PAGO en TARJETA     → reduce deuda
  -- TRANSFERENCIA_SALIDA en CUENTA → reduce saldo
  -- TRANSFERENCIA_ENTRADA en CUENTA → aumenta saldo

PaymentScenario (Escenario)   -- solo tarjetas
  id, instrumentoId, nombre, montoMensual, fechaCreacion
```

Relaciones: `Instrumento 1—N Statement`, `Instrumento 1—N Movimiento`, `Statement 1—N Movimiento`.

> **Nota sobre saldo de cuentas:** el SMS solo reporta **salidas** (transferencias que haces),
> no las entradas ni el saldo real. Para mostrar el saldo de una cuenta hará falta un
> `saldoInicial` manual o importar su extracto. Las tarjetas sí quedan completas con SMS + extracto.

---

## 4. Desglose por funcionalidad

### 4.1 Lectura de SMS  (feature #1)
- `SmsBroadcastReceiver` escucha `SMS_RECEIVED` (filtra remitente que empiece por "Bancolombia:").
- **Parser con varios patrones regex** (uno por tipo de mensaje) + clasificador. Calibrado contra
  los SMS reales:

  | Patrón | Detecta | Campos extraídos |
  |--------|---------|------------------|
  | **A – Compra tarjeta** | `Compraste <monto> en <comercio> con tu T.Cred *<last4>, el <fecha> a las <hora>` | monto, comercio, tarjeta, fecha, hora → `COMPRA` |
  | **B – Transf. por llave (Bre-b)** | `transferiste <monto> a la llave <llave> desde tu cuenta *<last4> a <beneficiario> el <fecha>` | monto, llave, cuenta, beneficiario, fecha → `TRANSFERENCIA_SALIDA` |
  | **C – Transf. a cuenta** | `Transferiste <monto> desde tu cuenta *<last4> a la cuenta *<destino> el <fecha>` | monto, cuenta origen, cuenta destino, fecha → `TRANSFERENCIA_SALIDA` |

  Monto capturado como `(COP|\$)?([\d.,]+)` y pasado por el **normalizador** (maneja
  `COP5.600,00`, `$5,000.00` y `$4,500`). Fecha admite año de 2 o 4 dígitos (`28/07/26` y `27/07/2026`).
  La **cuenta propia** llega con asterisco y sin él (`tu cuenta *1234` y `tu cuenta 7462`),
  así que en los patrones B, C y D es opcional; la cuenta **destino** siempre lo trae.

- Empareja el `last4` con un `Instrumento` existente (tarjeta o cuenta); si no existe, lo crea
  automáticamente en estado "pendiente de nombrar".
- Guarda como `Movimiento(fuente = sms)` con el texto crudo en `rawSms`.
- Si un SMS no encaja en ningún patrón → **bandeja de "no reconocidos"** para revisión/ajuste.
- Permiso `RECEIVE_SMS`/`READ_SMS` solicitado en runtime con pantalla explicativa del *por qué*.
- Diseño extensible: agregar un nuevo formato = agregar un patrón a una lista, sin tocar el resto.

### 4.2 Dashboard  (feature #2)
- **Sección Tarjetas de crédito**: card visual por cada una con alias, `*5678`, **deuda actual**,
  cupo usado vs disponible (barra de progreso), fecha límite de pago, pago mínimo.
- **Sección Cuentas**: saldo corrido (si hay `saldoInicial`), salidas del mes, últimos movimientos.
- Total consolidado de **deuda** (tarjetas) y de **egresos** (cuentas).
- Lista de movimientos recientes por instrumento, con filtro por tipo.

### 4.3 Importar extracto `.xlsx`  (feature #3)
- Selector de archivo (Storage Access Framework — no requiere permiso de almacenamiento).
- **Parser del formato Bancolombia** (mapeado ya validado contra el extracto real):
  - Encabezado → `Card` + `Statement` (cupo, tasas, pago mínimo/total, fechas).
  - Bloque "Movimientos durante el periodo" → filas `Movimiento`.
- **Normalización de números mezclados**: el extracto trae `2,511,457.00` (coma miles/punto
  decimal) **y** `6.306.724,00` (punto miles/coma decimal) en el mismo archivo → función única
  que detecta el separador decimal por el último símbolo y limpia el resto.
- **De-duplicación** contra movimientos que ya entraron por SMS (match por
  autorización / fecha+monto+comercio) para no contar doble.

### 4.4 Amortización y escenarios  (feature #4)
Motor de cálculo puro (Kotlin, testeable sin Android):

- **Interés del mes** = `saldo × tasaMensual` (2.1285%).
- **Pago mínimo**: tomado del extracto + validación con la fórmula de cuotas.
- **Interés pagado / acumulado**: suma de `interesesCorrientes` de los extractos.
- **Simulador de escenarios**: el usuario ingresa un monto mensual `P`; la app proyecta:
  - meses para saldar: `n = -ln(1 − r·B/P) / ln(1 + r)`  (B=saldo, r=tasa mensual)
  - interés total pagado en ese escenario
  - tabla mes a mes (saldo inicial, interés, abono a capital, saldo final)
  - comparación **pago mínimo vs. abono personalizado** (cuánto interés se ahorra).
- Alerta si `P ≤ interés del mes` (nunca se termina de pagar).

---

## 5. Fases de desarrollo (milestones)

| Fase | Estado | Entregable | Contenido |
|------|--------|-----------|-----------|
| **0** | ✅ hecho | Esqueleto | Proyecto Gradle + AGP 8.7.3 / Kotlin 2.0.21, paquetes, tema Compose, manifiesto sin INTERNET |
| **1** | ✅ hecho | Persistencia | 5 entidades Room, 5 DAOs, 3 repositorios, `MoneyNormalizer` + `Deduplicator` con tests |
| **2** | ✅ hecho | SMS | Receiver + parser (patrones A/B/C/D) + `SmsProcessor` + permisos en runtime + bandeja no-reconocidos |
| **3** | ✅ hecho | Import xlsx | `XlsxReader` propio (ZIP+SAX) + parser Bancolombia + de-dup |
| **4** | ✅ hecho | Dashboard | Menú inferior, pantalla Cuentas con colores por instrumento, registro manual |
| **5** | ✅ hecho | Amortización | `AmortizationEngine` + tests + simulador de escenarios |
| **6** | ✅ hecho | Vista mensual | Pestañas Mes/Global, navegación mes a mes, desglose por producto hasta cada cuota, categorías de gasto |
| **7** | ⬜ siguiente | Pulido | Editar/borrar, renombrar instrumentos, bandeja de no reconocidos, respaldo local |

### 4.5 Vista mensual y categorías (feature #5)

La pantalla principal tiene dos vistas: **Mes** (la de arranque) y **Global** (la que había).

**Mes** se desplaza 24 meses atrás y 36 adelante. Pasado y futuro salen de la **misma
fórmula**, no de dos motores: en una compra diferida el capital de la cuota es constante,
así que a `d` meses de hoy le quedan `r − d` cuotas, su saldo es `capital · (r − d)` y su
interés `tasa · saldo`. El crédito francés recorre la recurrencia, que es invertible:
`S(t−1) = (S(t) + D) / (1 + i)`.

Cada producto se despliega hasta la compra concreta ("HOMECENTER · cuota 6 de 12 ·
$2.482 de interés"), que es lo que hace verificable el total del mes.

**Categorías**: Personal, Alimentación, Transporte y Varios vienen creadas; el usuario
puede añadir las suyas. La categoría de una compra se decide, en este orden, por lo
marcado en esa compra, por la regla de su comercio, por el diccionario local de comercios
frecuentes y, si nada la explica, por `Varios`. Corregir una compra guarda la regla del
comercio, así que las otras cincuenta filas de ese sitio se acomodan solas.

### Nota financiera: el mínimo del banco no es la suma de las cuotas

En la Gold, el extracto exige un mínimo de **$2.511.457** mientras que las 19 cuotas
diferidas suman **$1.053.909**. La diferencia son las **compras a una cuota**
($1.457.545), que el corte cobra completas. Por eso, cuando un mes tiene extracto, las
tres líneas del desglose (capital, intereses, cargos) salen del extracto y no del modelo:
mezclarlos daba un titular de $3.393.106 sobre unas líneas que sumaban $1.974.275.

### Nota financiera: un abono cuenta contra el corte que paga

Los extractos que cortaron el 15 de julio vencían el **3 de agosto** y se pagaron el 30 y
31 de julio. Imputar el abono por la fecha del movimiento dejaba julio "al día" sin deber
nada y agosto pidiendo $2.9 M ya pagados. Un abono se imputa al primer corte ya emitido
(`periodoFin ≤ pago`) y aún no vencido (`pagarAntesDe ≥ pago`); sin corte que encaje,
manda la fecha del movimiento.

### Nota técnica: por qué el lector de `.xlsx` es propio

`fastexcel-reader` **no funciona en Android**: depende de `aalto-xml`, que necesita la
API StAX (`javax.xml.stream`) que Android no incluye. Falla en runtime con
`ClassNotFoundException: com.fasterxml.aalto.AsyncXMLInputFactory`. Apache POI sí
funciona pero pesa decenas de megas. `XlsxReader` lee el ZIP con `java.util.zip` y
el XML con SAX, ambos nativos de Android: cero dependencias.

### Nota financiera: no toda la deuda genera intereses

En el extracto, las compras a **1 cuota están al 0 %** y solo las diferidas a 2-36
meses causan el 2.1285 %. Aplicar la tasa al saldo total sobreestima el interés en
más del 50 % (daría $120.277 donde el banco cobró $78.768). Por eso el motor separa
`deudaTotal` de `saldoQueCausaIntereses`.

---

## 6. Estructura de paquetes propuesta

```
com.fime
 ├─ data
 │   ├─ db        (AppDatabase, entidades, DAOs)
 │   ├─ repo      (CardRepository, MovimientoRepository, ...)
 ├─ sms           (SmsBroadcastReceiver, SmsParser)
 ├─ importer      (XlsxStatementParser, NumberNormalizer, Deduplicator)
 ├─ domain        (AmortizationEngine, ScenarioCalculator)  ← Kotlin puro, testeable
 ├─ ui
 │   ├─ dashboard
 │   ├─ import
 │   ├─ amortization
 │   ├─ sms
 │   └─ theme
 └─ FimeApp.kt
```

---

## 7. Riesgos y decisiones abiertas

1. **Variabilidad de los SMS** → parser por regex configurable + bandeja de no-reconocidos.
   *Necesito 2–3 ejemplos reales del SMS del banco (censurando datos) para calibrar el regex.*
2. **`READ_SMS` es permiso restringido en Google Play.** Para uso personal (instalación directa /
   sideload) no hay problema. Publicar en Play Store exigiría una declaración de uso.
3. **Parseo de `.xlsx` en Android**: Apache POI es muy pesado; se usa `fastexcel-reader`.
   Alternativa si diera problemas: pedir el extracto en CSV.
4. **Formatos numéricos mezclados** en el extracto (ya identificado) → normalizador dedicado + tests.
5. **De-duplicación SMS vs. extracto**: definir la clave de match (autorización cuando exista;
   si no, fecha+monto+comercio).

---

## 8. Estado de arranque

- [x] Ejemplos reales de SMS recibidos → 3 patrones (A/B/C) ya calibrados en §4.1.
- [x] Alcance: **varias tarjetas y varias cuentas** (modelo `Instrumento`).
- [x] Android Studio instalado.

**Pendiente por confirmar (no bloquea la Fase 0):**
- Ejemplos de SMS de **pago/abono a tarjeta** y **avance**, cuando lleguen, para cerrar esos patrones.
```
