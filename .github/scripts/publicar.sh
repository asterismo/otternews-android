#!/bin/bash
# Uso: publicar.sh APK NOMBRE
# Deja APK como NOMBRE.apk en la publicación «ultimo» de GitHub, que es adonde lleva el enlace del README.
# Es una versión preliminar que se pisa con cada compilación: las versiones con número van aparte.
# Necesita GH_TOKEN, GITHUB_REPOSITORY y GITHUB_SHA.
set -euo pipefail
R=$GITHUB_REPOSITORY
TAG=ultimo
CERT=bd2fb5eb34b3814da3c6aa02b08abaf4135f648bdcc36895f1a74e4e3a48f99b

# Android no actualiza una app si cambia la clave: con otra firma no se publica.
apksigner=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner
huella=$("$apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
if [ "$huella" != "$CERT" ]; then
    echo "::error title=Sin publicar::El APK está firmado con otra clave: $huella"
    exit 1
fi

# Si mientras tanto entró otro cambio, publica la corrida de ese.
if [ "$(gh api "repos/$R/commits/main" --jq .sha)" != "$GITHUB_SHA" ]; then
    echo "::notice title=Sin publicar::Hay un cambio más nuevo en main."
    exit 0
fi

tmp=$(mktemp -d)
cp "$1" "$tmp/$2.apk"
cat > "$tmp/notas.md" <<FIN
La compilación más reciente de \`main\`, firmada y probada en el emulador. No es una versión final: se reemplaza sola con cada cambio.

- Cambio: $GITHUB_SHA
- Fecha: $(date -u '+%Y-%m-%d %H:%M') UTC
- SHA-256 de \`$2.apk\`: \`$(sha256sum "$tmp/$2.apk" | cut -d' ' -f1)\`
- SHA-256 del certificado: \`$CERT\`
FIN

if gh release view "$TAG" -R "$R" >/dev/null 2>&1; then
    gh api -X PATCH "repos/$R/git/refs/tags/$TAG" -f sha="$GITHUB_SHA" -F force=true --silent
    gh release upload "$TAG" "$tmp/$2.apk" -R "$R" --clobber
    gh release edit "$TAG" -R "$R" --title "Última compilación" --notes-file "$tmp/notas.md" --prerelease
else
    gh release create "$TAG" "$tmp/$2.apk" -R "$R" --target "$GITHUB_SHA" --title "Última compilación" \
        --notes-file "$tmp/notas.md" --prerelease
fi
echo "::notice title=APK publicado::https://github.com/$R/releases/download/$TAG/$2.apk"
