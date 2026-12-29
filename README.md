# OtterNews para Android

Lector de grupos de noticias (Usenet) libre y liviano, solo de texto, pensado para los
servidores del tildeverso. Es la versión Android de
[OtterNews de escritorio](https://github.com/asterismo/otternews) y hace juego con
[PelicanMail para Android](https://github.com/asterismo/pelicanmail-android).

**Está en construcción.** Ya se puede leer y publicar, pero todavía falta para la 0.1.0.

## Qué hace hoy

- Varios servidores, cada uno con su nombre, correo y firma
- Servidores ya cargados: tilde.club, tilde.green y Eternal September
- Siempre cifrado, con SSL/TLS o STARTTLS: si el puerto habla el otro, cambia solo, y nunca sigue sin cifrar
- Certificados verificados con su nombre, o aceptados a mano por su huella SHA-256
- Registro de conexiones, sin contraseñas ni mensajes
- Lista de grupos con descripciones, búsqueda y suscripciones
- Temas como en un foro: asunto, autor, respuestas, última actividad y no leídos
- Búsqueda de temas por asunto, autor o texto de los mensajes ya abiertos
- El tema como conversación o como árbol, con las citas largas plegadas y la firma atenuada
- Responder y crear temas, en texto plano
- Contraseñas cifradas con el Keystore de Android, y sin copia automática del sistema

En inglés, español, portugués, francés, italiano y alemán. Desde Android 8.0.

## Qué falta para la 0.1.0

- Marcas de leído compatibles con las del escritorio (`.newsrc`)
- Buscar dentro del tema y en todos los grupos
- Borradores, y responder al autor por correo
- Canales RSS y Atom
- Respaldo compatible con el de escritorio, en las dos direcciones
- Grupos enteros sin conexión y aviso de mensajes nuevos

## Compilar

Hace falta el JDK 17 y el SDK de Android (plataforma 35).

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/
```

GitHub Actions compila cada cambio y deja el APK en la corrida. El de depuración se instala
al lado de la versión firmada, como otra app.

### Pruebas

El protocolo está en `news/`, en Kotlin sin nada de Android, así que se prueba sin el SDK.
Una parte usa el servidor de juguete de OtterNews de escritorio, que se compila en C:

```sh
sudo apt install build-essential openssl libglib2.0-dev glib-networking
.github/scripts/nntpd.sh /tmp/nntpd
NNTPD_PORT=11119 ./gradlew -p news test
```

Sin `NNTPD_PORT` corren solo las demás. En GitHub, además, la app se prueba en un emulador
contra ese servidor: agrega el servidor, busca un tema, lo lee y responde.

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
| `news/` | protocolo, sin dependencias de Android (NNTP, MIME, hilos y armado de mensajes) |
| `app/` | la app: pantallas en Jetpack Compose, copia local en SQLite, tema y textos |
| `.github/` | compilación, pruebas y anotación de errores |

## Licencia

GNU GPL v3 o posterior. Ver [LICENSE](LICENSE). Copyright © 2026 Santiago Roland Alvarez (@asterismo).
