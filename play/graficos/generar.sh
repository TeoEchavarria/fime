#!/usr/bin/env bash
# Convierte los SVG de la ficha de Play a los PNG que pide la consola.
#
# Play exige PNG de 32 bits con tamaño exacto: 512x512 el icono y 1024x500 el
# gráfico destacado. Se fuerza el fondo opaco porque la consola rechaza el icono
# si tiene canal alfa.
#
# Requiere rsvg-convert:  brew install librsvg
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SALIDA="$DIR/../../fastlane/metadata/android/es-419/images"

if ! command -v rsvg-convert >/dev/null; then
  echo "❌ Falta rsvg-convert. Instálalo con: brew install librsvg"
  exit 1
fi

mkdir -p "$SALIDA"

rsvg-convert -w 512 -h 512  -b '#1B6B4A' "$DIR/icono.svg"     -o "$SALIDA/icon.png"
rsvg-convert -w 1024 -h 500 -b '#1B6B4A' "$DIR/destacado.svg" -o "$SALIDA/featureGraphic.png"

echo "✅ Generados en $SALIDA:"
for f in "$SALIDA/icon.png" "$SALIDA/featureGraphic.png"; do
  echo "   $(basename "$f") — $(file -b "$f" | sed 's/PNG image data, //')"
done
