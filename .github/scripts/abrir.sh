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
    # Un emulador recién arrancado puede tener un cartel del sistema encima un rato.
    for _ in $(seq 12); do
        adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
        ui=$(adb shell cat /sdcard/ui.xml 2>/dev/null || true)
        case $ui in
            *OtterNews*) return 0 ;;
            # El inicio de Android a veces no responde recién arrancado, y su cartel tapa la app: se lo cierra.
            *"Pixel Launcher isn"*) adb shell am force-stop com.google.android.apps.nexuslauncher ;;
        esac
        sleep 5
    done
    visto=$(grep -oE '(text|package)="[^"]+"' <<< "$ui" | sort -u | head -n 30 | paste -sd' ' || true)
    echo "::error title=La pantalla de inicio no aparece ($2)::Se ve: ${visto//'%'/'%25'}"
    exit 1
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
