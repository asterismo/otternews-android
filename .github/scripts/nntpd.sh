#!/bin/bash
# Uso: nntpd.sh CARPETA
# Compila y levanta el servidor NNTP de juguete de OtterNews de escritorio, en 127.0.0.1:
# 11119 con STARTTLS y 11563 con TLS directo, con un certificado autofirmado para «nutria.test».
# Desde el emulador se ve en 10.0.2.2. Hacen falta un compilador de C, openssl, libglib2.0-dev y glib-networking.
set -eu
VERSION=e72beb2a640476ba3d7eaa00d72207f1c57bc707
mkdir -p "$1"
cd "$1"
[ -d otternews ] || git clone -q https://github.com/asterismo/otternews
git -C otternews checkout -q "$VERSION"
cc -O1 -w $(pkg-config --cflags gio-2.0) -o fake-nntpd otternews/tests/fake-nntpd.c otternews/src/mime.c \
    $(pkg-config --libs gio-2.0) -lm
[ -f cert.pem ] || (umask 077; openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=nutria.test" \
    -addext "subjectAltName=DNS:nutria.test" -keyout clave.pem -out publico.pem 2>/dev/null; cat publico.pem clave.pem > cert.pem)
nohup ./fake-nntpd -t cert.pem > nntpd.log 2>&1 &
for _ in $(seq 20); do
    if (exec 3<> /dev/tcp/127.0.0.1/11119) 2>/dev/null; then exit 0; fi
    sleep 0.5
done
echo "::error title=Servidor de prueba::No arrancó: $(tail -n 5 nntpd.log)"
exit 1
