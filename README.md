# Fime

App Android para llevar el control de tarjetas de crédito y cuentas bancarias.

Fime registra los movimientos a partir de lo que ya reporta el banco —los SMS de
notificación y los extractos en `.xlsx`, `.pdf` o `.json`— y con eso muestra cuánto
se debe en cada tarjeta, cuánto es el pago mínimo del mes, cuántos intereses se
están pagando y qué pasa si se abona más de lo mínimo.

Entiende los extractos de **Bancolombia** (tarjeta, crédito de cuota fija y cuenta
de ahorros) y los de **Nu** (tarjeta de crédito y Cuenta Nu). Los PDF protegidos se
abren dentro de la app con la cédula, sin tener que desbloquearlos aparte.

Todo funciona **en el teléfono, sin servidor y sin nube**: los datos se guardan en
una base de datos local y la app no declara el permiso de internet, así que nada
sale del dispositivo.

Desde el simulador se puede descargar un **Excel funcional** con todo lo que la app
calcula. No es una exportación de cifras: las hojas de datos son las únicas con
números escritos y el resto del libro son fórmulas sobre ellas, así que cambiar una
tasa, alargar unas cuotas o añadir una deuda recalcula el plan, los escenarios y los
totales. La pestaña «Cómo se calcula» explica de dónde sale cada valor y por qué se
calcula así.

El libro se puede guardar donde el usuario diga o pasárselo a otra app (WhatsApp,
Gmail, Drive) desde el menú de compartir. Es la única vía por la que estos datos
salen del teléfono, y siempre por decisión explícita: Fime sigue sin permiso de
internet, así que quien los envía es la app que se escoge en ese menú.

Hecha en Kotlin con Jetpack Compose y Room.

## Bolsillos y reloj

Un **bolsillo** es un tope de gasto —«Mercado: $800.000 al mes»— que agrupa una o más
categorías. Cada compra, cargo o salida de cuenta se descuenta del bolsillo de su
categoría, así que corregir la categoría de una compra la mueve también de bolsillo.
No cuentan los abonos, los avances ni el pago de tarjetas desde la cuenta (la compra
ya contó cuando se hizo). El periodo puede ser semanal, quincenal o mensual, y el
mensual puede arrancar el día que cobra el usuario. Se administran desde la tarjeta
«Bolsillos» de la pantalla principal, donde también se navega a periodos anteriores.

El módulo `:reloj` es la app de **Wear OS** (Galaxy Watch4 o posterior):

- Cada movimiento que Fime registra (SMS o a mano) llega al reloj como aviso, con el
  **bolsillo —o la categoría si no tiene bolsillo— como título**, y debajo el monto,
  el comercio y cuánto queda del tope. Si el reloj no tiene la app, el teléfono notifica
  igual y Wear OS la puentea con el mismo título.
- La app del reloj muestra los bolsillos del periodo en texto (emoji, nombre y lo gastado de
  su tope, con el mes navegable con ‹ ›). Tocar uno abre su **arco a pantalla completa**,
  con lo gastado, lo que queda y el emoji que lo identifica.
- Cada bolsillo tiene un **emoji** (sugerido por su nombre, editable): es lo que lo
  identifica en la muñeca.
- El usuario elige **cuáles se ven en el reloj** (hasta 5) y cuáles se **destacan en el
  tile**: dos tiles de pantalla completa, uno por bolsillo, que se pasan deslizando en el
  carrusel de tiles de la esfera.

Teléfono y reloj hablan por la capa de datos de Wear OS (Bluetooth), no por internet:
ninguna de las dos apps declara el permiso `INTERNET`. El formato de los mensajes está
en `protocolo/` y lo compilan los dos módulos desde la misma carpeta. La app del reloj
usa el mismo `applicationId` que la del teléfono: sin eso Wear OS no las conecta.

```bash
./gradlew :app:installFullDebug :reloj:installDebug   # el segundo, con el reloj en adb
```

### Organizar los movimientos

Un bolsillo solo descuenta lo que está bien categorizado, así que **Bolsillos → Organizar
movimientos** sirve para repasar los gastos —del mes o de todo el historial— y decidir a
qué categoría (y por tanto a qué bolsillo) va cada uno. Hay dos maneras: la **lista**
(todo a la vista, se corrige lo que se quiera) y **uno por uno** (la app presenta el
siguiente pendiente y se decide con un toque). Lo que la app ya reconoció sola se puede
**confirmar de una vez**.

Las **transferencias** (Nequi, otra cuenta, QR) se organizan una por una y nunca por
comercio, porque el mismo destino es el bus o el almuerzo según el día. Para ayudar, la
app **sugiere** la categoría mirando lo que el usuario ya organizó con ese mismo destino y
qué tan parecidos son el **monto y la hora**: un Nequi de $6.000 a las 7 a. m. se parece a
los pasajes anteriores, no a los almuerzos. Si no hay historia suficiente o los casos
parecidos no coinciden, no sugiere nada. Aprende conforme se confirma.

### Lugar de los gastos (opcional)

Si el usuario lo activa en **Organizar → Lugar de los gastos**, cada gasto nuevo guarda
dónde se hizo (latitud, longitud y la precisión del GPS en ese momento): el de un SMS, al
llegar, y el manual, al registrarlo. Sirve para sugerir la categoría por lugar: lo que se
paga en un mismo sitio suele ser lo mismo, y distingue casos que el nombre no puede (el
mismo Nequi que es el bus en el paradero y el almuerzo en el restaurante).

Dos gastos se consideran **del mismo lugar** si su distancia cabe en la suma de sus
precisiones, con un mínimo de 15 m: el menor radio que permite cada fix, sin inventar
precisión que el GPS no dio. Un GPS de teléfono no baja de unos 5 m al aire libre y en
interiores pasa de 30 m, así que 2-3 m no es alcanzable.

Es de mejor esfuerzo: sin permiso, sin señal o sin tiempo el gasto se registra igual, solo
sin lugar. Los movimientos importados de extractos y los anteriores a activarlo no tienen
ubicación. Los datos no salen del teléfono ni van en el Excel, y se pueden borrar desde la
misma tarjeta. Leerla con la app cerrada (SMS) exige el permiso «todo el tiempo», que se
concede a mano en Ajustes y solo existe en el sabor `full`.

<!-- memo-agente sandbox test: safe to delete -->

