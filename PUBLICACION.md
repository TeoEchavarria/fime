# Publicar Fime en Google Play

Todo lo que hace falta para subir la app, en el orden en que hay que hacerlo.
Identificador de la aplicación en Play: **`fime.echavarrias`**.

---

## ⚠️ Dos cosas que hay que leer antes de nada

### 1. El cambio de applicationId reinstala la app desde cero

Antes la app era `com.fime`; ahora es `fime.echavarrias`. Para Android son dos
aplicaciones distintas: al instalar la nueva **no se hereda la base de datos** y,
como `allowBackup="false"`, tampoco hay copia de la que tirar.

Si en el teléfono hay movimientos que no quieres perder, sácalos antes:

```bash
adb shell am force-stop com.fime && adb exec-out run-as com.fime tar c databases/fime.db databases/fime.db-wal > ~/fime-backup.tar
```

Baja **sólo `.db` y `.db-wal`, nunca el `.db-shm`**, y con la app detenida: un
`-shm` inconsistente hace que SQLite descarte el WAL entero y te quedas con un
estado viejo sin darte cuenta. Comprueba la copia contra algo reconocible (los
alias de las tarjetas, el número de movimientos) antes de dar por buena la
migración y desinstalar la versión vieja.

Si prefieres no arriesgarte, la alternativa es dejar el `applicationId` en
`com.fime` y publicar con ese: para Play es igual de válido.

### 2. La versión de Play no lee SMS

Google Play sólo concede `READ_SMS` / `RECEIVE_SMS` al gestor de SMS por defecto
y a un puñado de casos concretos. Leer los mensajes del banco para registrar
gastos **no está en esa lista**, y la solicitud de excepción se rechaza —le pasó
a Bluecoins y a otras apps de finanzas personales. No es algo que se pueda
negociar en el formulario de declaración.

Por eso el proyecto tiene dos sabores:

| Sabor  | SMS | Para qué                                     | Build                              |
| ------ | --- | -------------------------------------------- | ---------------------------------- |
| `play` | no  | lo que se sube a la tienda                   | `./gradlew :app:bundlePlayRelease` |
| `full` | sí  | APK que instalas a mano en tu teléfono       | `./gradlew :app:assembleFullRelease` |

Los permisos y el receptor viven en `app/src/full/AndroidManifest.xml`; el sabor
`play` sale sin ellos y la UI se dibuja sin la sección de SMS gracias a la bandera
`BuildConfig.SMS_HABILITADO`.

`./dev_tools.sh` sigue compilando el sabor `full`, que es el que tiene sentido
probar en el teléfono.

---

## Paso 1 · Crear la clave de firma (una sola vez)

```bash
keytool -genkeypair -v -keystore ~/llaves/fime-release.jks -alias fime -keyalg RSA -keysize 4096 -validity 10000 -storetype PKCS12
```

Luego copia la plantilla y rellénala:

```bash
cp keystore.properties.example keystore.properties
```

`keystore.properties`, `*.jks` y `*.keystore` están en `.gitignore`. **Guarda el
`.jks` y las contraseñas con copia de seguridad fuera del portátil.** Con Play App
Signing activado (recomendado, viene por defecto) Google guarda la clave con la
que se firma lo que llega al usuario, pero esta clave de subida sigue siendo la
única con la que Play acepta tus AAB.

## Paso 2 · Cuenta de Play Console

- Alta en <https://play.google.com/console>, 25 USD de pago único.
- Verificación de identidad: puede tardar días. Empieza por aquí.
- **Si la cuenta es personal y se creó después del 13 de noviembre de 2023**, no
  se puede publicar en producción sin antes correr una **prueba cerrada con 12
  probadores opted-in durante 14 días seguidos**. Cuentan sólo los que aceptan la
  invitación e instalan la app; los 14 días empiezan cuando Google aprueba la
  versión y hay 12 dentro. Después se solicita el acceso a producción y la
  revisión tarda una semana o menos. Cuenta con un mes largo desde hoy hasta
  estar en producción, y ve reclutando probadores desde ya.

## Paso 3 · Compilar el AAB

```bash
./gradlew :app:bundlePlayRelease
```

Sale en `app/build/outputs/bundle/playRelease/app-play-release.aab`.

El `mapping.txt` de R8 queda en `app/build/outputs/mapping/playRelease/`. Súbelo
en Play Console junto al AAB o los informes de fallo llegarán ofuscados.

Antes de la primera subida conviene probar el release ofuscado en el teléfono,
porque `isMinifyEnabled` está activo por primera vez y R8 puede romper algo que
en debug funciona:

```bash
./gradlew :app:assemblePlayRelease && adb install -r app/build/outputs/apk/play/release/app-play-release.apk
```

Recorre importación de Excel, de PDF con contraseña, de JSON, el simulador y la
tabla de amortización. Si algo peta, la regla que falte va en `app/proguard-rules.pro`.

## Paso 4 · Rellenar la ficha en Play Console

Los textos ya están escritos en `fastlane/metadata/android/es-419/`:

| Campo de la consola   | Archivo                  |
| --------------------- | ------------------------ |
| Nombre de la app      | `title.txt`              |
| Descripción breve     | `short_description.txt`  |
| Descripción completa  | `full_description.txt`   |
| Novedades             | `changelogs/1.txt`       |

Gráficos en `fastlane/metadata/android/es-419/images/` (regenerables con
`./play/graficos/generar.sh`):

- `icon.png` — 512×512 ✅ generado
- `featureGraphic.png` — 1024×500 ✅ generado
- **Capturas de pantalla — faltan.** Mínimo 2, recomendable 4-8. Entre 320 y
  3840 px de lado, proporción máxima 2:1. Sácalas del teléfono con
  `adb exec-out screencap -p > captura.png` y guárdalas en
  `images/phoneScreenshots/`. Ojo: **no uses capturas con tus movimientos
  reales** —quedan públicas en la tienda. Mete datos de prueba antes.

## Paso 5 · Cuestionario de seguridad de los datos

Es la sección que más se equivoca la gente. Para Fime las respuestas son:

| Pregunta                                       | Respuesta |
| ---------------------------------------------- | --------- |
| ¿Recopila o comparte datos de usuario?         | **No**    |
| ¿Se cifran los datos en tránsito?              | N/A (no hay tránsito) |
| ¿Puede el usuario pedir que se borren?         | Sí — desinstalando o borrando desde la app |
| ¿Hay anuncios?                                 | No        |
| ¿Contiene SDK de terceros que recojan datos?   | No        |

La justificación es fuerte y verificable: la app **no declara el permiso de
INTERNET**, así que el sistema operativo le bloquea cualquier salida de red. Si
alguna vez se añade ese permiso, esta sección deja de ser cierta y hay que
rehacerla.

Otros campos:

- **Política de privacidad**: ya está publicada en
  <https://www.echavarrias.com/projects/fime/privacidad>, dentro del portafolio
  (repo `the-frontend-blueprint`, `src/pages/FimePrivacidad.tsx`). Esa es la URL
  que va en la consola; también aparece en `full_description.txt` —
  actualízala en los dos sitios si cambia. El texto original sigue en
  `docs/index.html`, que ya no hace falta publicar por GitHub Pages.
- **Categoría**: Finanzas.
- **Clasificación de contenido**: cuestionario de IARC. Todo "no" → apta para
  todos.
- **Público objetivo**: 18+ (es una app de finanzas; marcar menores activa las
  reglas de Play Families).
- **Sección de finanzas**: Play pregunta si la app es de préstamos o de servicios
  financieros regulados. Fime **no** lo es: no presta dinero, no mueve dinero y
  no se conecta a ningún banco. Es una herramienta de registro personal. Dilo así
  en la declaración.
- **App de acceso anticipado / Sólo para pruebas**: no.

## Paso 6 · Publicar

1. Prueba interna primero (hasta 100 probadores, sin espera).
2. Prueba cerrada si te aplica el requisito de los 12 × 14 días.
3. Producción.

---

## Subir una versión nueva

1. Sube `versionCode` (**siempre**, aunque el `versionName` no cambie) y
   `versionName` en `app/build.gradle.kts`.
2. Escribe `fastlane/metadata/android/es-419/changelogs/<versionCode>.txt`.
3. Etiqueta: `git tag v1.0.1 && git push --tags`.

El workflow `.github/workflows/release.yml` compila el AAB firmado y el APK del
sabor `full`, y los deja en una release en borrador. Necesita cuatro secretos en
el repo: `KEYSTORE_BASE64` (`base64 -i fime-release.jks | pbcopy`),
`KEYSTORE_PASSWORD`, `KEY_ALIAS` y `KEY_PASSWORD`.

## Lo que queda pendiente

- [ ] Capturas de pantalla con datos de prueba
- [ ] Publicar la política de privacidad. La página ya está escrita en el
      portafolio y la URL destino (<https://www.echavarrias.com/projects/fime/privacidad>)
      ya quedó en `full_description.txt`, pero **no estará viva hasta desplegar
      `the-frontend-blueprint`**. Compruébala en el navegador antes de pegarla
      en la consola.
- [ ] Probar el APK de release ofuscado (R8) de punta a punta
- [ ] Decidir qué hacer con los datos que ya hay en el teléfono bajo `com.fime`

## Ubicación (ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION)

El sabor `play` declara ahora ubicación precisa y aproximada, solo para guardar dónde se
registra a mano un gasto y sugerir su categoría por lugar. Es opcional y está apagada por
defecto. Si se sube a Play hay que declararlo: el formulario de «Seguridad de los datos»
(ubicación precisa, recopilada, **no** compartida, procesada solo en el dispositivo) y la
justificación del permiso. `ACCESS_BACKGROUND_LOCATION` solo está en el manifiesto de
`full`, igual que los de SMS.

