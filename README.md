# Fime

App Android para llevar el control de tarjetas de crédito y cuentas bancarias.

Fime registra los movimientos a partir de lo que ya reporta el banco —los SMS de
notificación y los extractos en `.xlsx`— y con eso muestra cuánto se debe en cada
tarjeta, cuánto es el pago mínimo del mes, cuántos intereses se están pagando y
qué pasa si se abona más de lo mínimo.

Todo funciona **en el teléfono, sin servidor y sin nube**: los datos se guardan en
una base de datos local y la app no declara el permiso de internet, así que nada
sale del dispositivo.

Hecha en Kotlin con Jetpack Compose y Room.
