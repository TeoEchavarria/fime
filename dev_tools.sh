#!/usr/bin/env bash
set -euo pipefail

# Compila e instala Fime en un dispositivo Android conectado.
#
# Uso: ./dev_tools.sh [debug|release] [--clean] [--wifi] [--grant] [--launch] [--logs]

BUILD_TYPE="debug"
CLEAN_BUILD=false
FORCE_WIFI=false
GRANT_PERMS=false
LAUNCH_APP=false
TAIL_LOGS=false
BORRAR_DATOS=false

uso() {
  cat <<'EOF'
Uso: ./dev_tools.sh [debug|release] [opciones]

  debug     Compila e instala la versión de desarrollo (default)
  release   Compila la versión de producción (requiere signingConfig, ver nota)

Opciones:
  --clean,  -c   Ejecuta clean antes de compilar (soluciona problemas de caché)
  --wifi,   -w   Fuerza conexión por WiFi usando la IP de config/ips.env
  --grant,  -g   Otorga los permisos de SMS tras instalar (evita el diálogo manual)
  --launch, -l   Abre la app al terminar
  --logs         Se queda escuchando los logs del receptor de SMS (Ctrl+C para salir)
  --fresh        Borra los datos de la app antes de instalar (extractos, movimientos)

Ejemplos:
  ./dev_tools.sh                      # compila debug e instala por USB
  ./dev_tools.sh --grant --launch     # instala, da permisos de SMS y abre la app
  ./dev_tools.sh --grant --logs       # instala y muestra los SMS que van llegando
  ./dev_tools.sh --clean              # build limpio
  ./dev_tools.sh --fresh              # empieza con la base de datos vacía

Por defecto la instalación CONSERVA los datos de la app (extractos importados,
movimientos y permisos). Usa --fresh solo si quieres empezar de cero.
EOF
}

for arg in "$@"; do
  case "$arg" in
    --clean|-c)   CLEAN_BUILD=true ;;
    --wifi|-w)    FORCE_WIFI=true ;;
    --grant|-g)   GRANT_PERMS=true ;;
    --launch|-l)  LAUNCH_APP=true ;;
    --logs)       TAIL_LOGS=true ;;
    --fresh)      BORRAR_DATOS=true ;;
    debug|release) BUILD_TYPE="$arg" ;;
    --help|-h)    uso; exit 0 ;;
    *)
      echo "Opción desconocida: $arg"
      echo
      uso
      exit 1
      ;;
  esac
done

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="$ROOT_DIR/config/ips.env"

# --- JAVA_HOME -------------------------------------------------------------
# AGP 8.7 exige JDK 17+. El java del sistema suele ser 11, así que si no hay un
# JAVA_HOME válido se usa el JDK que trae Android Studio (el mismo que usa el IDE).
java_mayor() {
  local java_bin="$1"
  "$java_bin" -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+).*/\1/'
}

if [[ -z "${JAVA_HOME:-}" || ! -x "${JAVA_HOME:-}/bin/java" ]] || [[ "$(java_mayor "$JAVA_HOME/bin/java")" -lt 17 ]]; then
  STUDIO_JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  if [[ -x "$STUDIO_JBR/bin/java" ]]; then
    export JAVA_HOME="$STUDIO_JBR"
    echo "☕ Usando el JDK de Android Studio (JDK $(java_mayor "$JAVA_HOME/bin/java"))"
  else
    echo "❌ Se necesita JDK 17 o superior y no se encontró uno."
    echo "   Instala Android Studio o define JAVA_HOME apuntando a un JDK 17+."
    exit 1
  fi
fi

# --- adb -------------------------------------------------------------------
if ! command -v adb >/dev/null 2>&1; then
  # Fallback al adb del SDK si no está en el PATH.
  SDK_ADB="$HOME/Library/Android/sdk/platform-tools/adb"
  if [[ -x "$SDK_ADB" ]]; then
    PATH="$HOME/Library/Android/sdk/platform-tools:$PATH"
    export PATH
  else
    echo "❌ adb no está disponible en el PATH ni en el SDK."
    exit 1
  fi
fi

ADB_PORT="${ADB_PORT:-5555}"

normalize_ip() {
  local ip="$1"
  if [[ "$ip" == *:* ]]; then echo "$ip"; else echo "${ip}:${ADB_PORT}"; fi
}

# Dispositivo por USB: excluye emuladores y conexiones por IP.
detect_usb_device() {
  adb devices \
    | grep -E "^[a-zA-Z0-9._:-]+[[:space:]]+device$" \
    | grep -v "emulator" \
    | grep -v ":[0-9]" \
    | head -1 | awk '{print $1}' || true
}

detect_emulator() {
  adb devices | grep -E "^emulator-[0-9]+" | head -1 | awk '{print $1}' || true
}

# --- Elegir dispositivo ----------------------------------------------------
DEVICE=""

if [[ "$FORCE_WIFI" == true ]]; then
  if [[ ! -f "$ENV_FILE" ]]; then
    echo "❌ --wifi necesita $ENV_FILE con la línea: PHONE_IP=192.168.x.x"
    echo "   Copia config/ips.env.template y pon la IP de tu celular."
    exit 1
  fi
  set -a; source "$ENV_FILE"; set +a
  if [[ -z "${PHONE_IP:-}" ]]; then
    echo "❌ Debes definir PHONE_IP en $ENV_FILE."
    exit 1
  fi
  DEVICE="$(normalize_ip "$PHONE_IP")"
  echo "📶 Conectando por WiFi: $DEVICE"
  adb connect "$DEVICE" >/dev/null 2>&1 || true
else
  DEVICE="$(detect_usb_device)"
  if [[ -n "$DEVICE" ]]; then
    echo "📱 Celular detectado por USB: $DEVICE"
  else
    DEVICE="$(detect_emulator)"
    if [[ -n "$DEVICE" ]]; then
      echo "💻 Emulador detectado: $DEVICE"
      echo "⚠️  Un emulador no recibe SMS reales; para probar la lectura de mensajes"
      echo "   usa un celular por USB, o simula un SMS desde Extended Controls."
    fi
  fi
fi

if [[ -z "$DEVICE" ]]; then
  echo "❌ No hay ningún dispositivo conectado."
  echo "   - Por USB: conecta el celular y activa la Depuración USB."
  echo "   - Por WiFi: usa --wifi con la IP en config/ips.env."
  exit 1
fi

if ! adb devices | grep -qF "$DEVICE"; then
  echo "❌ El dispositivo $DEVICE no aparece en 'adb devices'."
  exit 1
fi

# --- applicationId ---------------------------------------------------------
# Se lee de build.gradle.kts para que el script no se desincronice de la app.
# Es el applicationId, NO el namespace (que solo define el paquete de la clase R).
APP_BUILD_GRADLE="$ROOT_DIR/app/build.gradle.kts"
APP_ID="$(grep -E "^[[:space:]]*applicationId[[:space:]]*=" "$APP_BUILD_GRADLE" | head -1 | awk -F'"' '{print $2}')"
APP_ID="${APP_ID:-fime.echavarrias}"
# La clase va con nombre completo porque el namespace del código (com.fime) ya no
# coincide con el applicationId: el atajo "$APP_ID/.MainActivity" apuntaría a
# fime.echavarrias.MainActivity, que no existe.
MAIN_ACTIVITY="$APP_ID/com.fime.MainActivity"
echo "🆔 applicationId: $APP_ID"

# --- Compilar --------------------------------------------------------------
# Siempre el sabor "full": es el que trae la captura de SMS, o sea el que tiene
# sentido probar en el teléfono. El sabor "play" (sin SMS) sólo se compila para
# subirlo a la tienda, y eso lo hace ./gradlew :app:bundlePlayRelease.
case "$BUILD_TYPE" in
  debug)   GRADLE_TASK="assembleFullDebug" ;;
  release) GRADLE_TASK="assembleFullRelease" ;;
esac

pushd "$ROOT_DIR" >/dev/null
if [[ "$CLEAN_BUILD" == true ]]; then
  echo "🧹 Ejecutando clean..."
  ./gradlew clean
fi
echo "🔨 Compilando ($BUILD_TYPE)..."
./gradlew ":app:$GRADLE_TASK"
popd >/dev/null

# --- Localizar el APK ------------------------------------------------------
APK_DIR="$ROOT_DIR/app/build/outputs/apk/full/$BUILD_TYPE"

pick_apk() {
  local dir="$1"
  shopt -s nullglob
  local apks=("$dir"/*.apk)
  shopt -u nullglob
  [[ "${#apks[@]}" -eq 0 ]] && { echo ""; return 0; }
  echo "${apks[0]}"
}

APK="$(pick_apk "$APK_DIR")"

if [[ -z "$APK" ]]; then
  echo "❌ No se encontró el APK en $APK_DIR"
  exit 1
fi

# El signingConfig de release lee keystore.properties, que no está en el repo. Si
# falta, Gradle produce un APK sin firmar que adb rechaza; se avisa aquí en vez de
# dejar que la instalación falle con un error críptico.
if [[ "$APK" == *"unsigned"* ]]; then
  echo "❌ El APK generado está sin firmar: $(basename "$APK")"
  echo "   Falta keystore.properties en la raíz (ver keystore.properties.example)."
  echo "   Usa './dev_tools.sh debug' mientras tanto."
  exit 1
fi

echo "📦 APK: $(basename "$APK") ($(du -h "$APK" | cut -f1))"

# --- Instalar --------------------------------------------------------------
# Se instala ENCIMA (-r) para conservar la base de datos y los permisos. Antes se
# desinstalaba primero "por si acaso", y eso borraba los extractos importados en
# cada build. Solo se desinstala si el sistema lo exige (firma o versión
# incompatibles) o si se pide con --fresh.
if [[ "$BORRAR_DATOS" == true ]]; then
  echo "🧨 Desinstalando para empezar con datos limpios..."
  adb -s "$DEVICE" uninstall "$APP_ID" >/dev/null 2>&1 || true
fi

echo "⬇️  Instalando en $DEVICE..."
if out="$(adb -s "$DEVICE" install -r "$APK" 2>&1)"; then
  echo "  ✓ Instalado (datos conservados)"
elif out="$(adb -s "$DEVICE" install -r -d "$APK" 2>&1)"; then
  echo "  ✓ Instalado permitiendo versión anterior (datos conservados)"
else
  # INSTALL_FAILED_UPDATE_INCOMPATIBLE y similares solo se resuelven borrando la
  # copia anterior. Se avisa, porque implica perder lo que hubiera guardado.
  echo "  ⚠ No se pudo actualizar conservando los datos:"
  echo "    $(echo "$out" | grep -iE 'failure|install_failed' | head -1)"
  echo "  🧨 Reinstalando desde cero (se pierden los datos de la app)..."

  adb -s "$DEVICE" uninstall "$APP_ID" >/dev/null 2>&1 || true
  if out="$(adb -s "$DEVICE" install "$APK" 2>&1)"; then
    echo "  ✓ Instalado"
  else
    echo "  ✗ Error instalando en $DEVICE"
    echo "    Razón: $(echo "$out" | grep -iE 'failure|error|install_failed|adb:' | head -1)"
    echo "$out" | sed 's/^/    /'
    exit 1
  fi
fi

# --- Permisos de SMS -------------------------------------------------------
# Son permisos peligrosos: sin esto hay que aceptarlos a mano en el celular.
if [[ "$GRANT_PERMS" == true ]]; then
  echo "🔐 Otorgando permisos de SMS..."
  for permiso in android.permission.RECEIVE_SMS android.permission.READ_SMS; do
    if adb -s "$DEVICE" shell pm grant "$APP_ID" "$permiso" >/dev/null 2>&1; then
      echo "  ✓ ${permiso##*.}"
    else
      # Algunos fabricantes bloquean el grant por adb; hay que aceptarlo en pantalla.
      echo "  ⚠ ${permiso##*.} no se pudo otorgar por adb, acéptalo en el celular"
    fi
  done
fi

# --- Abrir la app ----------------------------------------------------------
if [[ "$LAUNCH_APP" == true || "$TAIL_LOGS" == true ]]; then
  echo "🚀 Abriendo la app..."
  adb -s "$DEVICE" shell am start -n "$MAIN_ACTIVITY" >/dev/null 2>&1 \
    || echo "  ⚠ No se pudo abrir automáticamente, ábrela desde el celular"
fi

echo ""
echo "✅ Listo! Build $BUILD_TYPE instalado en $DEVICE"

# --- Logs del receptor de SMS ---------------------------------------------
# El SmsBroadcastReceiver escribe con el tag FimeSms; esto permite confirmar en
# vivo que los mensajes del banco están llegando a la app.
if [[ "$TAIL_LOGS" == true ]]; then
  echo ""
  echo "📡 Escuchando SMS entrantes (tag FimeSms). Ctrl+C para salir."
  echo "   Envíate un SMS de prueba o espera uno del banco."
  echo ""
  adb -s "$DEVICE" logcat -c
  adb -s "$DEVICE" logcat -s FimeSms:D
fi
