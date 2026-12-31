# ViewIT — app Android

App de Android hecha con [Capacitor](https://capacitorjs.com). Abre la web de ViewIT
(`https://viewit.ic-vf.org`, repo `viewit_web`) dentro de una app y le añade lo que el navegador no puede:

- **GPS en segundo plano** mientras el transmisor está EN SERVICIO, con una notificación fija
  ("ViewIT: estás EN SERVICIO"). Puede usar otras apps o bloquear el teléfono y sigue apareciendo en el mapa.
- **Notificaciones del teléfono** con sonido para cada pedido y para los avisos del admin.
- **Cámara y micrófono** para transmitir, igual que en la web.

Como la app carga la web desde el servidor, **cada cambio que se sube a la web llega a la app sin
reinstalar**. Solo hace falta un APK nuevo si cambia algo de esta carpeta (permisos, íconos, plugins).

## Descargar el APK

Cada vez que se sube un cambio a `main`, GitHub Actions compila el APK y lo publica en Releases.
Enlace fijo a la última versión (se puede abrir desde el teléfono):

https://github.com/geovanispantoja/viewit_app/releases/latest/download/ViewIT.apk

Al instalarlo, Android pide permitir "instalar apps de origen desconocido" para el navegador.

## Firma del APK (hacer una vez)

Para que cada APK nuevo se instale **encima** del anterior, todos tienen que firmarse con la misma llave.
Créala en tu laptop (necesita Java; viene con Android Studio):

```sh
keytool -genkeypair -v -keystore viewit.keystore -alias viewit -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 viewit.keystore > viewit.keystore.b64
```

Luego, en GitHub › viewit_app › Settings › Secrets and variables › Actions › **New repository secret**, crea:

| Nombre | Valor |
|---|---|
| `VIEWIT_KEYSTORE_B64` | el contenido de `viewit.keystore.b64` |
| `VIEWIT_KEYSTORE_PASSWORD` | la contraseña del almacén que pusiste en `keytool` |
| `VIEWIT_KEY_ALIAS` | `viewit` |
| `VIEWIT_KEY_PASSWORD` | la contraseña de la llave (si no pusiste otra, la misma) |

**Guarda `viewit.keystore` y sus contraseñas en un lugar seguro**: sin esa llave no se puede actualizar
la app en Google Play. Nunca la subas al repo (el `.gitignore` ya la excluye).

Sin estos Secrets el APK se firma con una llave de prueba que cambia en cada compilación: para
instalar una versión nueva habría que desinstalar la anterior.

## Compilar en tu laptop (opcional)

Necesita Node 24 y Android Studio (JDK 21 y SDK de Android):

```sh
npm install
npx cap sync android
npx cap open android   # abre el proyecto en Android Studio
```

## Cosas a saber

- Identificador de la app: `org.icvf.viewit`.
- Si no hay conexión al abrir, se ve una pantalla propia con el botón "Volver a intentar" (`www/error.html`).
- Las peticiones a la API van por el HTTP nativo (`CapacitorHttp`), porque Android frena las de la
  WebView después de 5 minutos en segundo plano.
