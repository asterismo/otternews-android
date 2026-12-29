#!/bin/bash
# Uso: abrir.sh APK APK_DE_PRUEBAS
# Instala la app en el emulador, la abre, comprueba que siga andando y corre las pruebas.
set -eu
PKG=io.github.asterismo.otternews.debug

# Instala el APK $1, de paquete $2, y comprueba que abra.
abrir() {
    adb install -r "$1"
    adb logcat -c
    adb shell am start -W -n "$2/io.github.asterismo.otternews.MainActivity"
    sleep 8
    if ! adb shell pidof "$2"; then
        msg=$(adb logcat -d -b crash | head -n 25)
        msg=${msg//'%'/'%25'}
        msg=${msg//$'\r'/}
        echo "::error title=La app se cierra al abrir ($2)::${msg//$'\n'/'%0A'}"
        exit 1
    fi
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null
    if ! adb shell cat /sdcard/ui.xml | grep -q OtterNews; then
        echo "::error title=La pantalla de inicio no aparece ($2)::No se encontró el título en la pantalla."
        exit 1
    fi
}

if [ -f firmado/app-release.apk ]; then
    abrir firmado/app-release.apk io.github.asterismo.otternews
    adb uninstall io.github.asterismo.otternews
    echo "::notice title=APK firmado::Se instala y abre en el emulador."
fi
abrir "$1" "$PKG"

adb install -r "$2"
# Sin esto, el pedido de permiso para avisar tapa la app en plena prueba.
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS
adb shell am instrument -w -e servidor 10.0.2.2:11119 "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee pruebas.log
if ! grep -q '^OK (' pruebas.log; then
    msg=$(head -c 3000 pruebas.log)
    msg=${msg//'%'/'%25'}
    echo "::error title=Pruebas en el emulador::${msg//$'\n'/'%0A'}"
    exit 1
fi
