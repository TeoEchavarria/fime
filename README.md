# Fime

App Android para llevar el control de tarjetas de crédito y cuentas bancarias.

Fime registra los movimientos a partir de lo que ya reporta el banco —los SMS de
notificación y los extractos en `.xlsx`— y con eso muestra cuánto se debe en cada
tarjeta, cuánto es el pago mínimo del mes, cuántos intereses se están pagando y
qué pasa si se abona más de lo mínimo.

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
