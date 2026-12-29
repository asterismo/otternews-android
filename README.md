# OtterNews para Android

Lector de grupos de noticias (Usenet) libre y liviano, solo de texto, pensado para los
servidores del tildeverso. Es la versión Android de
[OtterNews de escritorio](https://github.com/asterismo/otternews) y hace juego con
[PelicanMail para Android](https://github.com/asterismo/pelicanmail-android).

## Descargar

**[Descargar el último APK](https://github.com/asterismo/otternews-android/releases/download/ultimo/OtterNews.apk)**
(Android 8.0 o posterior)

Es la compilación más reciente, firmada y probada en el emulador. Se reemplaza sola con cada cambio y se
instala encima de la anterior sin perder nada. La fecha y la suma SHA-256 están en
[su página](https://github.com/asterismo/otternews-android/releases/tag/ultimo).
El enlace empieza a funcionar cuando esté cargada la clave de firma.

## Qué hace

**Leer**

- Varios servidores, cada uno con su nombre, correo y firma. Ya vienen cargados tilde.club, tilde.green y Eternal September
- Lista de grupos con descripciones, búsqueda y suscripciones
- Temas como en un foro: asunto, autor, respuestas, última actividad y no leídos
- El tema como conversación o como árbol, con las citas largas plegadas y la firma atenuada
- Búsqueda dentro del tema, en el grupo y en todos los grupos, por asunto, autor o texto de los mensajes bajados
- Canales RSS y Atom junto a los grupos, con importación y exportación OPML
- Grupos enteros bajados para leer sin conexión, solo por Wi-Fi si no se cambia
- Revisión cada 15 minutos, con un aviso por grupo que se puede apagar
- Abre enlaces `news:`, `nntp:` y `nntps:` de otras aplicaciones

**Escribir**

- Responder y crear temas, en texto plano, con borradores que se guardan solos
- Responder al autor con la aplicación de correo, como PelicanMail
- Si se corta la conexión al publicar, no manda el mensaje dos veces

**Cuidar lo tuyo**

- NNTP siempre cifrado, con SSL/TLS o STARTTLS: si el puerto habla el otro, cambia solo, y nunca sigue sin cifrar
- Certificados verificados con su nombre, o aceptados a mano por su huella SHA-256
- Los canales RSS por `http://` se permiten, con un aviso
- Contraseñas cifradas con el Keystore de Android, y sin copia automática del sistema
- Registro de conexiones, sin contraseñas ni mensajes
- Copia de seguridad compatible con la de OtterNews de escritorio, en las dos direcciones: la configuración sola,
  o todo cifrado con una frase. Las marcas de leído usan el formato `.newsrc`

En inglés, español, portugués, francés, italiano y alemán. Desde Android 8.0.

Todavía no hay una versión publicada: la 0.1.0 sale después de probarla en un teléfono.
Lo que quedó afuera a propósito son los tres paneles, los atajos de teclado, los filtros por autor,
seguir temas, cancelar mensajes propios y la firma OpenPGP.

## Compilar

Hace falta el JDK 17 y el SDK de Android (plataforma 35).

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/
```

GitHub Actions compila cada cambio, deja el APK en la corrida y, si pasa las pruebas, publica el firmado. El de depuración se instala
al lado de la versión firmada, como otra app.

### Pruebas

El protocolo está en `news/`, en Kotlin sin nada de Android, así que se prueba sin el SDK.
Una parte usa el servidor de juguete de OtterNews de escritorio y su código de copias de
seguridad, que se compilan en C:

```sh
sudo apt install build-essential openssl gnupg libglib2.0-dev glib-networking libgtk2.0-dev libxml2-dev
.github/scripts/nntpd.sh /tmp/nntpd
.github/scripts/respaldo.sh /tmp/nntpd
NNTPD_PORT=11119 RESPALDO=/tmp/nntpd/respaldo ./gradlew -p news test
```

Sin esas variables corren solo las demás. En GitHub, además, la app se prueba en un emulador
contra ese servidor: agrega el servidor, busca un tema, lo lee, responde, agrega un canal,
hace y restaura una copia, y revisa los avisos. Se prueba dos veces: la versión de depuración y la
`reducida` (`-PprobarReducida`), que pasa por R8 igual que la publicada.

### Firma

El APK de publicación se firma si están estas variables de entorno (en GitHub salen de los
secretos `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD`):

| Variable | Qué es |
| --- | --- |
| `KEYSTORE_FILE` | archivo PKCS#12 con la clave, de alias `otternews` |
| `KEYSTORE_PASSWORD` | su contraseña |

## El código

| Carpeta | Qué hay |
| --- | --- |
| `news/` | protocolo, sin dependencias de Android (NNTP, MIME, hilos, RSS y copias de seguridad) |
| `app/` | la app: pantallas en Jetpack Compose, copia local en SQLite, tema y textos |
| `.github/` | compilación, pruebas y anotación de errores |

## Licencia

GNU GPL v3 o posterior. Ver [LICENSE](LICENSE). Copyright © 2026 Santiago Roland Alvarez (@asterismo).
