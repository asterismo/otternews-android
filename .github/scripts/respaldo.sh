#!/bin/bash
# Uso: respaldo.sh CARPETA
# Compila CARPETA/respaldo, que lee y escribe los respaldos con el código de OtterNews de escritorio (ver respaldo.c).
# Hacen falta un compilador de C, libgtk2.0-dev, libxml2-dev, tar y gpg. La carpeta es la de nntpd.sh.
set -eu
aca=$(cd "$(dirname "$0")" && pwd)
cd "$1"
S=otternews/src
cc -O1 -w -std=gnu99 -DDATADIR='"/usr/share"' -DLOCALEDIR='"/usr/share/locale"' -I$S $(pkg-config --cflags gtk+-2.0 gio-2.0 libxml-2.0) \
    -o respaldo "$aca/respaldo.c" $S/{mime,threader,newsrc,server,prefs,backup,feed,feeds,http,store,offline,migrate}.c \
    $(pkg-config --libs gtk+-2.0 gio-2.0 libxml-2.0) -lm
