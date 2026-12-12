# Despliegue (Spring Boot 4 + Angular 21)

Lista de comprobación para publicar la rama `master` en producción. Hazla primero en un entorno de pruebas con
un **volcado reciente** de producción y repite en producción, en este orden: 1, 1b, 2, 2a, 2c, 3, 4 y 5.
El backend nuevo **no se instala ni se arranca hasta el final del paso 3**: sin las migraciones fallan el login y
cualquier petición con sesión.

**Estado en el servidor:** las casillas de esta guía están sin marcar porque nada se ha comprobado allí. Marca
cada una cuando la hagas.

## 1. Antes de tocar nada

- [ ] Copia de seguridad de producción: `mariadb-dump --single-transaction <bd> > antes_migracion.sql`.
- [ ] Guarda también la carpeta `images/`, el `.jar` en marcha, la unidad de systemd (`systemctl cat formulabollo`)
      y la **carpeta publicada del frontend**, por si hay que volver atrás (paso 6).
- [ ] Confirma que el esquema de producción es el anterior al código (el que describe `FormulaBolloApp/db/migration/README.md`).

## 1b. Construir

En tu equipo, desde una copia limpia de `master` (JDK 21 y Node 22.22.3 o posterior de la 22, 24.15 o posterior de la 24, o 26+):

- [ ] Backend: `cd FormulaBolloApp && sh ./mvnw -B clean verify` (en Windows, `.\mvnw.cmd`). El jar queda en
      `FormulaBolloApp/target/bollo-1.0.0.jar`.
- [ ] Frontend: `cd FormulaBollo && npm ci && npm run build`. Lo que se publica es el **contenido** de
      `FormulaBollo/dist/formula-bollo/browser/`, no `dist/` entero.
- [ ] El servidor web del frontend tiene que devolver `index.html` para las rutas que no son ficheros; si no, los
      enlaces de los correos (`/fantasy/confirmEmail/<token>`, `/fantasy/recoverPassword/<token>`) dan 404. En nginx:
      `try_files $uri $uri/ /index.html;`. **Sin comprobar qué servidor web usa producción.**
- [ ] 404 real (paso opcional en el servidor): con ese respaldo, una dirección que no existe responde 200. La web
      muestra «Página no encontrada» con `noindex`, pero devolver estado 404 solo puede hacerlo el servidor web, para
      las rutas que no coincidan con las de `app.routes.ts`. Las fichas inexistentes dependen de los datos y se quedan
      en 200 con `noindex`.
- [ ] Vista previa al compartir: `index.html` apunta a `https://formulabollo.es/og-image.png` (va en el build). La
      URL canónica y Open Graph usan `https://formulabollo.es`; si cambia el dominio, cambia `index.html` y
      `page-title.strategy.ts`.

La publicación se hace al final del paso 3.

- [ ] **Antes de publicar este frontend**, genera las variantes WebP en la carpeta `images/` que sirve la API:
      desde la raíz del repositorio, `node FormulaBollo/scripts/image-variants.mjs "/ruta/servidor/images"`.
      Requiere Node 22 y Google Chrome local; `CHROME_PATH` permite indicar su ejecutable. No instala dependencias.
      Puedes ejecutarlo sobre una copia y subir los originales y sus variantes al servidor. Repite el comando
      después de añadir o cambiar imágenes: conserva originales y omite variantes actualizadas.
      Sin este paso habrá 404 de variantes; el fallback muestra el original, pero cuesta una petición extra.

## 2. Configuración del servidor

El backend no trae secretos en el repositorio; deben llegar por ficheros de perfil o variables de entorno.

- [ ] `jwt.secret`: cadena larga y aleatoria, **distinta** de la anterior (así se invalidan las sesiones y los
      enlaces de recuperación emitidos antes de las correcciones de seguridad).
- [ ] Credenciales de la base y del SMTP (`spring.mail.*`). Si la contraseña SMTP se ha compartido o pegado en
      algún sitio, cámbiala en el proveedor.
- [ ] `frontend.url`: dirección pública del frontend (por defecto `https://formulabollo.es/`). Es la base del
      enlace del correo de recuperación; en desarrollo pon `http://localhost:4200/`.
- [ ] `app.allowed-origins`: orígenes aceptados por CORS y por el WebSocket, separados por comas. Por defecto solo
      `https://formulabollo.es`. En desarrollo añade `app.allowed-origins=http://localhost:4200` a
      `application-dev.properties`; en producción solo hace falta si el frontend se sirve desde otro dominio.
- [ ] `SWAGGER_ENABLED`: déjalo sin definir (Swagger cerrado). Solo `true` en un entorno de pruebas.
- [ ] `FANTASY_ELECTION_ENABLED`: déjalo sin definir (guardado de equipos Fantasy cerrado). Para abrirlo, ponlo a
      `true` y reinicia el backend; no hace falta publicar el frontend de nuevo. **No lo abras antes de aplicar V002**
      (clave única de `fantasy_election`): sin ella un doble envío simultáneo puede duplicar la elección.
- [ ] Certificado (`.p12`) fuera del repositorio. Si el que estuvo versionado llegó a usarse, rótalo.
- [ ] Carpeta `images/` donde apunte `spring.web.resources.static-locations`: la base guarda rutas relativas.
- [ ] Las fuentes (Barlow Condensed y Geist) ya salen de nuestro propio servidor: no hay peticiones a Google Fonts.
      Nada que configurar, pero conviene comprobar que `/media/*.woff2` responde 200 tras publicar. El frontend
      tiene dos dependencias nuevas (`@fontsource/barlow-condensed` y `@fontsource-variable/geist`).
- [ ] **La foto de la portada no está en git** (`/images/` está en `.gitignore`). Copia a mano
      `images/intro/introImage-v4.avif` al servidor, en la misma carpeta `images/intro/`, antes de publicar el
      frontend. El nombre lleva versión (`-v4`) para saltarse la caché del navegador: si cambias la foto, súbela con
      otro nombre y actualiza `home.component.html`, su test y el script de precarga de `index.html`.
      Sin el archivo la portada no se rompe (se queda con fondo liso), pero el navegador pide la imagen y recibe un 404.

## 2a. Perfil `pro`, ficheros fuera del jar y certificado

El jar ya **no** incluye `application-*.properties` ni ficheros de claves (`*.p12`, `*.pem`, `*.jks`...). Si publicas
el jar nuevo sin mover antes el perfil, la aplicación no arranca. Todo esto se hace en el servidor y en este orden.

**Servidor actual, leído el 2026-12-01 (solo lectura, con un usuario sin permisos de escritura):**

- El servicio es `formulabollo.service` (no `bollo`). Corre como `root` con
  `ExecStart=/usr/bin/java -jar /opt/formulabollo/bollo-1.0.0.jar`, sin argumentos, sin `Environment=` y sin
  `WorkingDirectory`. `/etc/environment` solo define `PATH`.
- El jar en marcha es de octubre de 2025 y contiene `application-dev.properties` y `application-pro.properties`, pero
  **no** `application.properties`. Con esa orden de arranque no se explica cómo se activa `pro`: no se ha podido
  averiguar. El jar nuevo no depende de eso, porque la orden de abajo activa el perfil de forma explícita.
- `server.ssl.key-store` apunta a un `keystore.p12` que genera el cron de root cada día (ver más abajo). No hace
  falta cambiar de mecanismo de certificado.
- El cron de root reinicia el servicio dos veces al día (03:05, tras regenerar el `.p12`, y 05:00).

### Perfil fuera del jar

- [ ] Guarda el jar en marcha: `cp -p /opt/formulabollo/bollo-1.0.0.jar /opt/formulabollo/bollo-1.0.0.jar.anterior`.
      Anota también la unidad de systemd actual (`systemctl cat formulabollo`).
- [ ] Saca el perfil del jar **que está en marcha** (no copies el de tu equipo, puede estar desfasado):

      ```bash
      mkdir -p /opt/formulabollo/config
      (umask 077; unzip -p /opt/formulabollo/bollo-1.0.0.jar.anterior BOOT-INF/classes/application-pro.properties \
        > /opt/formulabollo/config/application-pro.properties)
      test -s /opt/formulabollo/config/application-pro.properties && echo copiado
      ```

      Si `unzip` no encuentra la entrada, el perfil ya vive fuera: localízalo antes de seguir. El fichero debe
      pertenecer al usuario que ejecuta la aplicación y no ser legible por otros (`chmod 600`).
- [ ] Activa el perfil y la carpeta en la orden de arranque. `application.properties` no activa ningún perfil. La
      ruta es absoluta y termina en `/`; `./config/` dependería del directorio de trabajo. En
      `/etc/systemd/system/formulabollo.service` cambia solo la línea `ExecStart` y recarga systemd
      (`systemctl daemon-reload`):

      ```ini
      ExecStart=/usr/bin/java -jar /opt/formulabollo/bollo-1.0.0.jar --spring.profiles.active=pro --spring.config.additional-location=file:/opt/formulabollo/config/
      ```

Aquí **no se sustituye el jar ni se reinicia**: eso es el último punto del paso 3. Si el cron reinicia antes,
arranca todavía el jar antiguo, con `pro` y el perfil externo.

Si hay que deshacerlo, sigue el paso 6.

### Certificado PEM con recarga (opcional, no hace falta ahora)

Con el cron actual (renovación a las 03:00, `.p12` y reinicio a las 03:05) el certificado ya se actualiza solo.
Esta variante solo evitaría reiniciar y el paso manual del `.p12`; **no la apliques sin necesidad**. Se probó en
local con un certificado de prueba, no en el servidor. Si la usas, el servicio corre como `root`, así que leer
`privkey.pem` no es un problema.

- [ ] Copia el perfil: `cp -p application-pro.properties application-pro.properties.anterior`.
- [ ] Comprueba que el usuario de la aplicación puede leer la clave:
      `sudo -u <usuario> head -c0 /etc/letsencrypt/live/<dominio>/privkey.pem && echo legible`. `<dominio>` es la
      carpeta de `live/` que ya usa `server.ssl.key-store` (puede llevar un sufijo como `-0001`).
- [ ] En el perfil, quita `server.ssl.key-store` y `server.ssl.key-store-password` (y cualquier otra
      `server.ssl.key-*`), deja `server.port` y añade:

      ```properties
      server.ssl.bundle=web
      spring.ssl.bundle.pem.web.keystore.certificate=file:/etc/letsencrypt/live/<dominio>/fullchain.pem
      spring.ssl.bundle.pem.web.keystore.private-key=file:/etc/letsencrypt/live/<dominio>/privkey.pem
      spring.ssl.bundle.pem.web.reload-on-update=true
      ```

- [ ] Reinicia y comprueba el certificado servido:
      `echo | openssl s_client -connect localhost:8443 -servername <host> 2>/dev/null | openssl x509 -noout -serial -dates`.
- [ ] **Sin comprobar en el servidor:** la recarga con los enlaces simbólicos `live/` → `archive/` de Let's Encrypt.
      Tras la siguiente renovación repite la orden anterior; el número de serie debe cambiar sin reiniciar. Si no
      cambia, añade un *deploy hook* de certbot que reinicie el servicio
      (`/etc/letsencrypt/renewal-hooks/deploy/`).

**Vuelta atrás:** restaura `application-pro.properties.anterior` (con el `.p12` en su sitio) y reinicia.

## 2b. Cambios de contrato que obligan a desplegar backend y frontend a la vez

- **Confirmación de correo (requiere V005).** El registro envía un enlace a `<frontend.url>fantasy/confirmEmail/<token>`.
  `POST /account/confirmEmail` recibe `{"token": "..."}`; `POST /account/resendConfirmation` lo reenvía y
  `GET /account/me` devuelve `{username, emailConfirmed}`. Sin confirmar no se puede guardar el equipo Fantasy. Las
  cuentas que existían al aplicar V005 quedan confirmadas.
- **Eliminar la cuenta (requiere V005).** `DELETE /account/me` recibe `{"currentPassword": "..."}` con la sesión y
  anonimiza la cuenta (ver `RETENCION.md`). Las cuentas de administrador no se pueden eliminar así.
- **Reenvío de confirmación.** `POST /account/resendConfirmation` responde `200` «Se enviará el correo de
  confirmación», `200` «Tu correo ya está confirmado» o `503` si la cola de correo está llena (no gasta reenvío). El
  frontend muestra el texto del servidor: despliega backend y frontend a la vez.
- El frontend pide la temporada actual a `GET /seasons/actual` al arrancar. Si la petición falla o la temporada
  configurada no existe en `season`, usa el valor de reserva de `src/environments/environment*.ts`.

- `POST /account/changePassword` ahora recibe `{"password": "..."}` en el **cuerpo** y exige el token del enlace
  del correo (o de sesión) en `Authorization: Bearer`. El usuario afectado es siempre el del token; ya no hay
  parámetros `username`/`password` en la URL.
- Los tokens llevan un propósito (`session` o `recovery`) y una huella de la contraseña: el enlace de recuperación
  solo sirve para `POST /account/changePassword`, caduca a los 30 minutos y es de un solo uso; cambiar la
  contraseña cierra todas las sesiones anteriores.
- El enlace del correo se canjea al abrirlo: el frontend llama a `POST /account/exchangeRecovery` con el token, quita
  el token de la URL y guarda solo en memoria el token nuevo (15 minutos). El canje sube `token_version`: el enlace
  original queda inservible y se cierran las sesiones abiertas de esa cuenta. Backend y frontend se despliegan
  juntos; un frontend viejo contra el backend nuevo falla al cambiar la contraseña.
- Las respuestas ya no incluyen `password`, `email` ni `admin` de las cuentas.
- Los endpoints de guardado (`/results`, `/sprints`, `/races`, `/penalties`, puntos y precios de Fantasy) suben
  la versión de la caché de los clientes al terminar con éxito, y avisan por WebSocket a los navegadores
  conectados. `POST /cache/update` sigue existiendo pero exige rol ADMIN.
- Login, registro y recuperación de contraseña tienen límite de intentos (en memoria, se reinicia con cada
  arranque): 10 fallos de login por cuenta+IP y 30 por IP cada 15 min; 10 registros por IP (cuentan los que pasan la
  validación, terminen en `200` o `409`); 3 recuperaciones por correo+IP, 10 por correo en total (frena el bombardeo
  de un buzón desde muchas IPs) y 20 por IP. Superado el límite responden `429` con `Retry-After`.
- Contra un ataque repartido entre muchas IPs, a partir de 50 fallos sobre una cuenta (`login-account-total`) los
  intentos se espacian: 1 s, el doble con cada nuevo fallo, hasta 60 s. Mientras dura el ataque, cada turno lo gana
  quien llega primero, así que desde un sitio no reconocido es difícil entrar. No sufren ese retraso una IP con un
  login correcto en esa cuenta (30 días como máximo, y se olvida en cada reinicio) ni un dispositivo recordado. Los
  fallos se cuentan sobre la cuenta que resuelve la base (cualquier variante que `utf8mb4_general_ci` iguale); si no
  existe, sobre el nombre recibido sin distinguir mayúsculas, acentos ni `ß`. Lo mismo para el correo en la
  recuperación.
- **Versión de los resultados (requiere V008, backend y frontend a la vez).** `GET /results/raceByPilots` y
  `GET /sprints/race` devuelven la cabecera `X-Results-Version`. `PUT /races/close` y `PUT /sprints/save` la exigen:
  si falta o ya no coincide con lo guardado responden `409` sin escribir nada. Un frontend antiguo no podrá cerrar
  carreras ni guardar sprints. El formulario de administración avisa y ofrece recargar sin borrar lo escrito.
- **Precios Fantasy manuales (requiere V008).** Un precio cambiado a mano en «Precios» queda marcado: cerrar o volver
  a cerrar la carrera, o regenerar los precios, lo conserva, y la respuesta dice cuántos. Los precios guardados antes
  de V008 cuentan como automáticos.
- **Correos y reenvíos (requiere V007).** `POST /account/recoverPassword` responde `400` a un correo que el registro
  no admitiría (p. ej. con acentos). Cada cuenta sin confirmar admite como máximo 5 reenvíos de confirmación en toda
  su vida; el sexto responde `429`. No hay purga automática de cuentas sin confirmar.
- Dispositivo recordado: un login o cambio de contraseña correcto devuelve la cabecera `X-Device-Token` (JWT firmado,
  90 días), que el navegador guarda y envía después. Sobrevive a reinicios y a cambios de IP; cambiar la contraseña
  invalida los anteriores y cerrar sesión no. Cada token puede saltarse el retraso `login-account` veces (10) por
  ventana, y un login correcto repone el cupo; los límites por cuenta+IP y por IP siguen valiendo. Un dispositivo
  nunca usado no se beneficia. Backend y frontend pueden desplegarse en cualquier orden.
- Los límites se ajustan con
  `account.rate-limit.{window,login-account,login-ip,login-account-total,register-ip,recovery-email,recovery-email-total,recovery-ip}`.
  Usan la IP de `request.getRemoteAddr()`: si hay un proxy inverso delante de Spring, todos los usuarios
  compartirían IP (y cupo de registro); en ese caso hay que configurar `server.forward-headers-strategy` antes de
  desplegar.
- `POST /account/register` devuelve `400` si faltan datos o son inválidos (contraseña vacía o de más de 72 bytes,
  correo mal formado) y `409` si el usuario o el correo no están disponibles (antes `500`), siempre con el mismo
  texto, sin decir cuál de los dos. El usuario nuevo debe tener entre 3 y 25 caracteres: letras, números, espacios
  interiores, puntos, guiones o guiones bajos. Las cuentas existentes y el login no cambian.
- `POST /account/recoverPassword` recibe `{"email": "..."}` en el **cuerpo**; el parámetro `?email=` responde `400`.
  El correo se envía en segundo plano (2 hilos, cola de 32): la respuesta no espera al SMTP y es la misma si el envío
  falla, así que revisa el log. Con la cola llena la solicitud se descarta y se registra; al parar la aplicación se
  esperan 5 s a los envíos pendientes.
- `POST /account/changePassword` con un token de sesión exige además `currentPassword`; si falta o es incorrecta
  responde `400` (y los fallos cuentan para el límite de login). Con el token del correo no cambia.
- CORS ya no envía `Access-Control-Allow-Credentials` (el frontend no usa cookies). Las peticiones `HEAD` exigen el
  mismo rol que las `GET`.
- Resultados y sprints: un lote vacío, con varias carreras o con pilotos repetidos se rechaza con `400` sin borrar nada.
- Frontend: la configuración de Angular `prod` ahora se llama `production` y es la predeterminada de `npm run build`.
  Si algún script de despliegue usa `--configuration prod`, hay que cambiarlo.
- `GET /fantasy/fantasyElection` ahora exige sesión (`Authorization: Bearer`), recibe solo `raceId` y devuelve
  siempre la elección del usuario del token; `userId` se ignora. Un frontend antiguo sin token recibe 401/403.
- `GET /fantasy/getFantasyPointsRace` devuelve lista vacía mientras la carrera no esté terminada, para no
  publicar las alineaciones de los rivales antes de correr. El ranking de carreras terminadas no cambia.
- `POST /fantasy/saveFantasyElection` valida en el servidor: carrera existente, plazo (hasta 12 h antes de la
  carrera, con `dateStart` tratada como UTC, que es como la guarda el administrador), 3 pilotos y 2 escuderías
  distintos, con precio para esa carrera, y presupuesto de 80.000.000. Si falla responde 400, 403 o 404 con el motivo.
  Revisa que las carreras insertadas a mano tengan `date_start` en UTC: si estuvieran en hora local, el plazo se
  desplazaría 1 o 2 horas.
- El guardado de equipos Fantasy está cerrado por defecto: `POST /fantasy/saveFantasyElection` responde `403` salvo
  que `FANTASY_ELECTION_ENABLED=true`. El frontend lee el estado de `GET /fantasy/electionStatus` (público); si la
  petición falla, el botón queda desactivado.
- Los puntos Fantasy de escudería se redondean con enteros (el medio punto sube). Solo afecta a cálculos nuevos.
- Las bonificaciones de pilotos baratos de Fantasy ahora usan la escala real de precios (menos de 10 M y de 10 M a
  20 M). Solo afectan a los puntos que se calculen a partir de ahora: el histórico guardado no se recalcula.
- Los errores de validación (`400`, `403`, `404` con motivo) llegan ahora al cliente como texto plano, para que el
  frontend los muestre. Antes Spring ocultaba el motivo y el usuario veía «Ha ocurrido un error».
- WebSocket `/ws/cache-version`: solo acepta los orígenes de `app.allowed-origins`, con un máximo de 500 conexiones
  simultáneas.
  Además hay un máximo de 20 conexiones por IP (`websocket.max-sessions-per-ip`; las IPv6 se cuentan por dirección
  exacta). La IP es la de `session.getRemoteAddress()`: detrás de un proxy inverso todos compartirían el cupo. El
  servidor envía un ping cada 30 s y cierra las conexiones sin respuesta durante 90 s.
- `spring.jpa.open-in-view` pasa a `false`: la sesión de Hibernate ya no dura toda la petición. Todos los GET de los
  controladores llevan `@Transactional(readOnly = true)`; un endpoint nuevo que lea relaciones LAZY sin esa
  anotación falla con `LazyInitializationException`. Comprobado contra MariaDB real con 180 URLs GET: todas 200 y
  con la misma respuesta que antes.
- Se retiran `GET /drivers/allInfoDriver`, `GET /teams/allInfoTeam` y `GET /races/allFinished`.
  Los cálculos de estadísticas y las consultas compartidas siguen disponibles para sus otros consumidores.
- **Cifras publicadas (backend y frontend a la vez).** Las escuderías envían la lista `drivers` (todos los pilotos con
  filas) en lugar de `driver1` y `driver2`. Sin carreras terminadas, `bestPosition` y `averagePosition` llegan como
  `null` y la web pinta un guion. Una sprint no cuenta en ninguna cifra hasta cerrar su carrera. Las filas «Vacante»
  no cuentan como participación en el porcentaje de abandonos ni en la fiabilidad por escudería. El piloto repartido
  en varios registros usa en todas las vistas el de la última temporada y menor id.
- **Cifras que cambian para el público.** En la vista «todas las temporadas» (`season=0`) de pilotos y equipos, la mejor
  posición pasa a ser la mínima de las positivas (antes salía la peor), la media se pondera por carreras terminadas
  (antes era la de una sola temporada) y las últimas 5 carreras se unen por fecha. En Fantasy, la variación de precio y
  los puntos de una carrera pasada se calculan con las carreras anteriores de su temporada; antes mostraban siempre los
  datos de la última. Comprobado contra MariaDB real con SQL como referencia.
- **Rutas eliminadas** (las sustituye `PUT /races/close`): `POST /fantasy/saveDriverTeamPoints`,
  `POST /fantasy/saveDriverTeamPrices` y `PUT /results/save`. Se conservan `PUT /races/save`, `PUT /sprints/save`,
  `PUT /penalties/save` y `POST /cache/update` (este último, manual, por decisión D9). El frontend no las usaba.
- El paso de precios del cierre (antes `POST /fantasy/saveDriverTeamPrices`) busca la carrera siguiente por fecha dentro de la temporada, no como `raceId + 1`.
- Con Fantasy cerrado (`FANTASY_ELECTION_ENABLED` sin activar), `PUT /races/close` ya no falla si falta algún precio:
  guarda resultados y carrera, no calcula puntos ni precios Fantasy de esa carrera y lo avisa en la respuesta. Para
  calcularlos, fija los precios en `/admin/prices` y reabre y vuelve a cerrar la carrera. Con Fantasy abierto sigue
  el `422` y la reversión completa.
  Ojo con el orden: los precios de una carrera se generan al cerrar la anterior y los puntos Fantasy de la carrera N+1
  usan esos precios. Si una carrera se cierra sin Fantasy, hay que recalcular en orden: fija los precios, reabre y
  cierra esa carrera y después las posteriores. Reabrir una carrera con otra posterior ya cerrada regenera los precios
  de la posterior, pero no recalcula sus puntos: reabre y cierra también las posteriores. Hoy ninguna de las dos cosas
  avisa en pantalla.
  Tras la última carrera responde 200 «Era la última carrera de la temporada…» (antes 404); 404 solo si la carrera no
  existe. Los precios de la carrera 31 que ya estaban guardados no coinciden con los que se regeneran desde la 30 (ni
  siquiera con el código anterior): vienen de datos editados después de calcularlos. No se ha tocado ningún dato.
- Endpoint nuevo `GET /drivers/teamHistory?driverName=<nombre>`: lista, ordenada por temporada y luego por `id`, de
  pares `{season, team}` con el equipo del piloto en cada registro. La ficha del piloto lo usa en la pestaña «Total»
  para mostrar el recorrido de equipos. Si el frontend nuevo se publica antes que el backend, la ficha sigue
  funcionando pero muestra un solo equipo; por eso conviene desplegar los dos a la vez.
- **Equipo principal de un piloto.** Un piloto puede tener dos registros en la misma temporada (cambio de equipo a
  mitad de temporada: hoy solo Robe en la temporada 3, Kick Sauber y Ferrari). Su equipo principal es el del
  **primer registro** (`id` menor) de esa temporada, y en «Total» el principal de la última temporada. Lo usan
  `GET /results/totalPerDriver` (lista de pilotos y portada) y `GET /drivers/infoDriverByName` (campo `driver`). Antes
  se quedaba con el que devolviera el `HashMap`, sin ningún criterio. Las estadísticas siguen sumando todos los
  registros. No hay cambios de esquema ni de datos.
- Frontend: la web usa ahora el locale `es-ES` (decimales con coma, p. ej. posición media `2,41`) y cada página
  tiene su propio título del navegador (`<página> · FormulaBollo`; la ficha de un piloto, de una escudería y de una
  carrera llevan además su nombre). No afecta al backend.
- CI: `.github/workflows/ci.yml` ejecuta los tests del backend (con H2, sin Docker) y del frontend, y compila el
  frontend, en cada PR. Los tests de repositorio usan H2 y no sustituyen a la prueba con MariaDB real del paso 4.
- **Puntos ya calculados y campos retirados (backend y frontend a la vez).** Cada resultado de carrera llega con
  `points` (posición más vuelta rápida) y la web solo lo pinta: un frontend nuevo con un backend antiguo enseñaría 0
  puntos. `CACHE_SCHEMA` sube a 3 y cada navegador descarta las respuestas que tenía guardadas. Se retiran
  `winStreak` y `currentPodiumStreak` de `GET /statistics/overview` y `averagePoints` de los precios Fantasy
  (`fantasyInfo`); la web no los pintaba.
- **Listas y respuestas que cambian.** El overview y las fichas usan el mismo cálculo; las cifras publicadas no
  cambian. `GET /fantasy/driverPrice`, `driverPoints`, `teamPrice` y `teamPoints` salen en orden de calendario y solo
  con carreras de la temporada del piloto o escudería. Borrar o cerrar una carrera de otra temporada responde `409`
  «Solo se pueden modificar carreras de la temporada actual». Publica versión (`POST /cache/update`, §3) después de
  desplegar.

## 2c. Endurecimiento de producción (auditoría)

Esto es infraestructura: no se arregla con código y lo tienes que hacer tú en el servidor.

- [ ] **Base de datos fuera de Internet.** El perfil de producción se conecta como `root` a una IP pública. Cierra
      el puerto 3306 al exterior (cortafuegos o red privada) y deja entrar solo a la máquina de la aplicación.
      Comprueba desde fuera con `nc -vz <ip-de-la-bd> 3306`: debe fallar.
- [ ] **Usuario de BD con permisos mínimos.** La aplicación no ejecuta DDL (no hay `ddl-auto`), solo datos. Las
      migraciones SQL se siguen aplicando a mano con un usuario administrador.

      ```sql
      CREATE USER 'fb_app'@'<ip-de-la-app>' IDENTIFIED BY '<clave larga y aleatoria>';
      GRANT SELECT, INSERT, UPDATE, DELETE ON f1bollo.* TO 'fb_app'@'<ip-de-la-app>';
      ```

      Cambia también la contraseña de `root`: ha estado accesible desde fuera.
- [ ] **Secretos por variables de entorno**, no en el fichero de perfil. Spring las lee sin tocar código:
      `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `JWT_SECRET`,
      `SPRING_MAIL_PASSWORD`.
- [ ] **Logs en INFO.** Quita `logging.level.org.springframework.web=DEBUG` del perfil de producción: registra el
      detalle de cada petición y los ficheros crecen sin necesidad.
- [ ] **Temporada actual.** Se decide solo en el servidor: la variable de entorno `SEASON_ACTUAL` del backend (por
      defecto 3). Al empezar una temporada, crea su fila en `season`, cambia la variable y reinicia el backend; no
      hace falta publicar el frontend.
- [ ] **Cabeceras de seguridad en el servidor web del frontend.** La sesión es un JWT en `localStorage` y no hay
      CSP. Empieza en modo informe y revisa la consola del navegador antes de hacerla obligatoria:

      ```
      Content-Security-Policy-Report-Only: default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; font-src 'self'; img-src 'self' data: https://formulabollo.es:8443; connect-src 'self' https://formulabollo.es:8443 wss://formulabollo.es:8443; object-src 'none'; base-uri 'self'; frame-ancestors 'none'
      ```

      `script-src` lleva `'unsafe-inline'` porque `index.html` y la compilación de Angular tienen scripts en línea;
      cuando el informe salga limpio, cámbialo por los hashes `sha256-…` de esos scripts, calculados sobre el
      `index.html` **compilado** (`dist/formula-bollo/browser/index.html`) y otra vez si cambia algún script en línea.
      La compilación no incrusta CSS crítico (`inlineCritical: false`) porque lo cargaba con un `onload=`, que un hash
      no autoriza y dejaría la web sin hoja de estilos. `frame-ancestors` no se aplica en modo `Report-Only`: solo
      protege cuando la cabecera pasa a ser `Content-Security-Policy`. El token de sesión dura
      15 días (`JwtConfig.JWT_TOKEN_VALIDITY`). Cerrar sesión (`POST /account/logout`) anula en el servidor todas las
      sesiones de la cuenta, en todos los dispositivos (requiere V006). Si la llamada falla (sin red), el navegador
      borra su sesión pero el token sigue valiendo hasta caducar. Los tokens de 30 días emitidos antes de las
      correcciones siguen valiendo hasta caducar, cerrar sesión o cambiar la contraseña (o cambia `jwt.secret`).

## 3. Base de datos

Todo este paso se hace con la aplicación parada y con un usuario administrador de la base (`fb_app` no puede
alterar tablas).

- [ ] **Desactiva antes los reinicios del cron** (`crontab -e` de root: comenta los reinicios de las 03:05 y las
      05:00). `systemctl stop` no basta: un `restart` programado volvería a arrancar el jar **antiguo** en mitad de la
      migración, y con las claves de V003 ya no puede volver a guardar puntos ni precios.
- [ ] Para la aplicación: `systemctl stop formulabollo`.
- [ ] **Comprueba el esquema antes de nada:** `SHOW TABLES LIKE 'schema_migration'` (y su contenido),
      `SHOW COLUMNS FROM season LIKE 'year'`, `SHOW CREATE TABLE account` y `fantasy_election`.
- [ ] **V001 no se ejecuta en producción**: ya está archivada en `FormulaBolloApp/db/migration/archive/` (decisión
      D9). La base de producción ya tiene su esquema (`season.year`, columnas de `race`...; comprobado en solo lectura
      el 2026-12-01). Todavía no tiene la tabla `schema_migration`: la crea V002. Detalle en
      `FormulaBolloApp/db/migration/README.md`.
- [ ] **Temporada actual**: confirma que la de `SEASON_ACTUAL` (por defecto 3) existe en `season`.
- [ ] **V002: claves únicas (auditoría del backend).** Sin ellas un doble envío podía duplicar resultados (hay
      duplicados reales en la copia local) y sumar puntos de más. Con la aplicación parada y copia hecha
      (`mariadb-dump --single-transaction <bd> > antes_V002.sql`):
      1. `mariadb <bd> < FormulaBolloApp/db/migration/V002__find_duplicates.sql` (solo lectura): lista los duplicados
         de `result`, `sprint`, `fantasy_election` y `account.email`.
      2. Si hay en `result`: `V002__dedupe_results.sql` borra los idénticos (mismo guardado insertado dos veces, caso
         de Las Vegas). Los que difieren (en la copia, Escapa en la carrera 11: 1º y 4º) los decide una persona; el
         script los deja y los muestra.
      3. `mariadb <bd> < FormulaBolloApp/db/migration/V002__unique_keys.sql`. Falla si queda algún duplicado.
      Vuelta atrás: `V002__rollback.sql`. Hasta aplicarla, la aplicación nueva funciona igual, pero un doble envío
      simultáneo sigue pudiendo duplicar filas.
- [ ] **V003: claves únicas de puntos y precios Fantasy y de nombres de carrera.** Después de V002, con la aplicación
      parada y copia hecha (`mariadb-dump --single-transaction <bd> > antes_V003.sql`):
      1. `mariadb <bd> < FormulaBolloApp/db/migration/V003__find_duplicates.sql` (solo lectura; en el volcado del
         18/11/2026 no sale ninguno).
      2. `mariadb <bd> < FormulaBolloApp/db/migration/V003__unique_keys.sql`.
      **Arranca después solo el backend nuevo:** con estas claves, el anterior falla al volver a guardar puntos o
      precios. Si vuelves al backend anterior, ejecuta antes `V003__rollback.sql`.
- [ ] **V004: filas de no participantes de la temporada 3.** Borra de `result` y `sprint` las filas de dos registros
      del mismo piloto en los fines de semana en que ese registro no tiene posición, pole ni vuelta rápida y el otro
      sí. Los ids van fijados en el script (`@driver_a = 45`, `@driver_b = 62`) y salen de la copia local:
      1. Compruébalos en producción: `SELECT d.id, d.name, s.number FROM driver d JOIN season s ON s.id = d.season_id
         WHERE d.id IN (45, 62);`. Deben salir dos filas, con el mismo nombre exacto y la temporada número 3. Si no,
         cambia **solo** las dos líneas `SET` del script por los ids correctos.
      2. `mariadb-dump --single-transaction <bd> > antes_V004.sql`
      3. `mariadb <bd> < FormulaBolloApp/db/migration/V004__remove_non_participants.sql`, sin `--force`. Muestra las
         filas y las borra en la misma ejecución, así que revísalas primero en el entorno de pruebas.
      4. `SELECT COUNT(*) FROM v004_result_backup; SELECT COUNT(*) FROM v004_sprint_backup;` cuentan las filas
         retiradas.
      Vuelta atrás: `V004__rollback.sql`, con la aplicación parada. Detalle en el README de migración.
- [ ] **V005: confirmación de correo y eliminación de cuentas (obligatoria antes de arrancar este backend).** Sin las
      columnas `account.email_confirmed` y `account.deleted_at` fallan el login, el registro y cualquier lectura de
      cuentas:
      1. `mariadb-dump --single-transaction <bd> > antes_V005.sql`
      2. `mariadb <bd> < FormulaBolloApp/db/migration/V005__email_confirmation_and_account_deletion.sql`, sin `--force`.
      3. `SHOW COLUMNS FROM account LIKE 'email_confirmed';` y `SHOW COLUMNS FROM account LIKE 'deleted_at';` deben
         devolver una fila cada una.
      4. La primera vez, `SELECT COUNT(*) FROM account WHERE email_confirmed = 0;` debe dar 0: las cuentas
         existentes quedan confirmadas.
      5. `SELECT id FROM account WHERE deleted_at IS NULL AND email LIKE '~%@deleted.invalid';` debe salir vacío: ese
         formato lo usaba el borrado de cuentas y el registro lo admitía. Si sale alguna fila, revísala a mano.
      6. `SELECT id FROM account WHERE deleted_at IS NULL AND email <> CONVERT(email USING ascii);` lista cuentas
         con correo no ASCII: ya no podrán recuperar la contraseña desde la web; corrige su correo o avísales.
- [ ] **V006: versión de token por cuenta (obligatoria antes de arrancar este backend).** Sin la columna
      `account.token_version` fallan el login y cualquier petición con sesión. Va después de V005 y no necesita
      permisos nuevos para `fb_app`:
      1. `mariadb-dump --single-transaction <bd> > antes_V006.sql`
      2. `mariadb <bd> < FormulaBolloApp/db/migration/V006__account_token_version.sql`
      3. `SHOW COLUMNS FROM account LIKE 'token_version';` debe devolver una fila.
- [ ] **V007: contador de reenvíos de confirmación (obligatoria antes de arrancar este backend).** Sin la columna
      `account.confirmation_resends` fallan el login y cualquier lectura de cuentas:
      1. `mariadb-dump --single-transaction <bd> > antes_V007.sql`
      2. `mariadb <bd> < FormulaBolloApp/db/migration/V007__confirmation_resends.sql`, sin `--force`.
      3. `SHOW COLUMNS FROM account LIKE 'confirmation_resends';` debe devolver una fila.
- [ ] **V008: precios Fantasy manuales (obligatoria antes de arrancar este backend).** Sin las columnas `manual`
      falla cualquier lectura de precios Fantasy:
      1. `mariadb-dump --single-transaction <bd> > antes_V008.sql`
      2. `mariadb <bd> < FormulaBolloApp/db/migration/V008__manual_fantasy_prices.sql`, sin `--force`.
      3. `SHOW COLUMNS FROM fantasy_price_driver LIKE 'manual';` y
         `SHOW COLUMNS FROM fantasy_price_team LIKE 'manual';` deben devolver una fila cada una.
      4. Los precios ya guardados quedan como automáticos. Si alguno se había fijado a mano y debe protegerse, vuelve
         a guardarlo cambiado desde «Precios» después del despliegue.
- [ ] **V009: precios de escuderías colgados de una carrera de la temporada 1.** Mueve de la carrera 3 a la 51
      (primera de la temporada 3) las filas de `fantasy_price_team` cuya escudería es de la temporada 3 (decisión del
      2026-12-03). Va después de V008, con la aplicación parada (al arrancar, la caché de precios nace vacía). Los ids
      van fijados en el script (`@wrong_race = 3`, `@right_race = 51`) y salen de la copia local:
      1. Compruébalos en producción: `SELECT p.race_id, s.number AS temporada_carrera, ts.number AS temporada_escuderia,
         COUNT(*) FROM fantasy_price_team p JOIN race r ON r.id = p.race_id JOIN season s ON s.id = r.season_id
         JOIN team t ON t.id = p.team_id JOIN season ts ON ts.id = t.season_id WHERE p.race_id IN (3, 51)
         GROUP BY p.race_id, s.number, ts.number;` En la copia salen 10 filas (carrera 3, temporadas 1 y 3) y ninguna de
         la 51. Si la 51 ya tiene precios de esas escuderías, el script aborta sin cambiar nada.
      2. `mariadb-dump --single-transaction <bd> > antes_V009.sql`
      3. `mariadb <bd> < FormulaBolloApp/db/migration/V009__move_misplaced_team_prices.sql`, sin `--force`.
      4. Repite la consulta del punto 1: las filas de la temporada 3 deben estar en la 51.
      Vuelta atrás: `V009__rollback.sql`, con la aplicación parada. No es necesaria para volver al backend anterior.
- [ ] **Contraseñas y login.** Registro y cambio de contraseña exigen 8 caracteres o más; el login sigue aceptando las
      cortas de cuentas existentes. Además de los límites por cuenta+IP y por IP hay un tope por cuenta desde cualquier
      IP (`account.rate-limit.login-account-total`, 50 fallos cada 15 min): bajo un ataque dirigido los intentos sobre
      la cuenta atacada (también la de administrador) se espacian de 1 s hasta 60 s, salvo desde un dispositivo
      recordado (ver 2b).
- [ ] **`jwt.secret` de 32 bytes o más.** La aplicación ya no arranca con un secreto más corto (antes arrancaba y
      cada login daba 500).
- [ ] **Logs.** Se conservan 30 días (antes 5) y los saltos de línea de los mensajes se sustituyen por un espacio.
- [ ] **Publica una versión de caché nueva** (lo último de este paso, con la aplicación todavía parada). Hazlo en cada
      despliegue y tras cualquier SQL a mano: los navegadores solo vacían su caché cuando cambia este número, y sin
      subirlo siguen pintando las cifras antiguas.
      `mariadb <bd> -e "INSERT INTO cache (name, version) VALUES ('general_cache', 1) ON DUPLICATE KEY UPDATE version = version + 1; SELECT name, version FROM cache;"`
      La aplicación lee el número al arrancar. No necesita token de administrador.
- [ ] **Espera de conexión a la base.** El valor por defecto baja de 30 s a 5 s (`DB_CONNECTION_TIMEOUT_MS`). Si el
      servidor ya define esa variable o `spring.datasource.hikari.connection-timeout`, manda el valor del servidor.

### Instalar y publicar (solo cuando todo lo anterior está hecho)

- [ ] El perfil externo no puede volver a activar los hilos virtuales (cuelgan el servidor):
      `grep -n 'spring.threads.virtual' /opt/formulabollo/config/application-pro.properties` no debe mostrar `true`.
- [ ] Copia el jar nuevo (paso 1b) sobre `/opt/formulabollo/bollo-1.0.0.jar`. La copia `.jar.anterior` ya está hecha
      (paso 2a).
- [ ] `systemctl daemon-reload` y `systemctl start formulabollo`.
- [ ] Comprueba: `unzip -l /opt/formulabollo/bollo-1.0.0.jar | grep -E 'application-(dev|pro)|\.p12'` no devuelve
      nada y el log de arranque (`/opt/formulabollo/logs/log-<fecha>.txt`; con `pro` ya no sale por la salida
      estándar ni por `journalctl`) dice `The following 1 profile is active: "pro"`. El cron que genera el `.p12` a las
      03:05 sigue valiendo sin cambios: `server.ssl.key-store` va en el perfil extraído.
- [ ] Publica el frontend (paso 1b). Las sesiones abiertas siguen valiendo.
- [ ] Vuelve a activar los reinicios del cron.

## 4. Pruebas de humo (en el entorno de pruebas y otra vez en producción)

Sustituye `$B` por la URL del backend.

| Prueba | Esperado |
|---|---|
| `GET /fantasy/adminPrices?raceId=<actual>` sin token / con usuario normal | 401 / 403; ambos verbos exigen ADMIN |
| `GET /fantasy/adminPrices?raceId=<actual>` con ADMIN | 200; todos los pilotos y equipos, `storedPrice` y `suggestedPrice` en unidades monetarias, o null |
| En `/admin/prices`, guardar precios entre 1.000.000 y 30.000.000 con ADMIN | PUT 200 con mensaje; conserva los no enviados, publica versión de caché y refresca estadísticas; el formulario no se recarga |
| PUT de precios vacío, duplicado, ajeno a la temporada o fuera de límites | 400 sin escribir; carrera desconocida 404 y temporada no actual 409 |
| `curl -s -o /dev/null -w "%{http_code}" $B/seasons/all` | 200 |
| `curl -s $B/seasons/actual` | la temporada de `SEASON_ACTUAL` (cuerpo vacío si no existe en `season`) |
| `curl -s -o /dev/null -w "%{http_code}" "$B/drivers/all?season=3"` | 200 |
| `curl -s "$B/drivers/teamHistory?driverName=Robe"` | lista de 4 entradas: T1 Ferrari, T2 Alpine, T3 Kick Sauber, T3 Ferrari |
| `curl -s -o /dev/null -w "%{http_code}" "$B/intro/introImage-v4.avif"` | 200 |
| `curl -s -o /dev/null -w "%{http_code}" -X DELETE "$B/results/delete?raceId=1"` | **401** (sin token) |
| `curl -s -o /dev/null -w "%{http_code}" -X PUT "$B/races/close" -H 'Content-Type: application/json' -d '{"race":null,"results":[]}'` | **401** sin token; con ADMIN y un lote válido, **200** y cierre completo (resultados, carrera, puntos y precios); un fallo conserva los datos y la versión de caché |
| `curl -s -o /dev/null -w "%{http_code}" -X POST "$B/cache/update"` | **401** |
| `curl -s -o /dev/null -w "%{http_code}" -X POST "$B/account/changePassword?username=x&password=y"` | **401** |
| `curl -s -o /dev/null -w "%{http_code}" "$B/account/id?id=1"` | **401** (las cuentas no son públicas) |
| Login con una clave equivocada | **401** |
| `curl -s -o /dev/null -w "%{http_code}" "$B/account/me"` | **401** (sin token) |
| `curl -s -o /dev/null -w "%{http_code}" -X DELETE "$B/account/me" -H 'Content-Type: application/json' -d '{"currentPassword":"x"}'` | **401** (sin token) |
| `curl -s -o /dev/null -w "%{http_code}" -X POST "$B/account/confirmEmail" -H 'Content-Type: application/json' -d '{"token":"x"}'` | **400** (enlace inválido) |
| `curl -s -o /dev/null -w "%{http_code}" "https://formulabollo.es/fantasy/confirmEmail/prueba"` (frontend) | **200** con `index.html` |

Desde la web: iniciar sesión como administrador, guardar unos resultados y una sanción, recuperar una contraseña
(el correo debe llegar y el enlace caducar a los 30 minutos).

Cuentas (V005 y V006), con una cuenta de prueba: regístrate, abre el enlace de confirmación del correo, inicia sesión,
comprueba que `curl -s -H "Authorization: Bearer <token>" $B/account/me` devuelve `"emailConfirmed":true`, cierra
sesión (la misma orden debe responder 401), vuelve a entrar y borra la cuenta con «Eliminar mi cuenta»; después su
login responde 401.

## 5. Revisión tras el incidente de seguridad

Antes de las correcciones de este commit cualquiera podía registrarse como administrador, sobrescribir una
cuenta indicando su `id`, cambiar contraseñas sin token y borrar resultados o sprints sin sesión. Revisa en
producción si se abusó:

```sql
-- Administradores: ¿los reconoces todos?
SELECT id, username, email, admin FROM account WHERE admin = 1;

-- Cuentas más recientes (posibles altas sospechosas)
SELECT id, username, email, admin FROM account ORDER BY id DESC LIMIT 20;

-- Carreras terminadas sin resultados (posible borrado)
SELECT r.id, r.name FROM race r LEFT JOIN result x ON x.race_id = r.id
WHERE r.finished = 1 GROUP BY r.id, r.name HAVING COUNT(x.id) = 0;
```

Compáralo con la copia de seguridad del paso 1. Si algo no cuadra, restablece las contraseñas afectadas.

Pendientes de la auditoría global:

- [ ] **Elección de Fantasy apagada a propósito.** El backend rechaza el guardado mientras
      `FANTASY_ELECTION_ENABLED` no sea `true` (ver 1 y 2b). Si se decide abandonarla, se elimina el endpoint con sus
      pruebas.
- [ ] **CI ejecuta las migraciones.** El job `migrations` prueba sobre MariaDB 10.6.22, con datos de prueba, V002 a
      V009 y sus vueltas atrás (`FormulaBolloApp/db/migration/test/run_*.sh`) y ejecuta `ProductionSchemaTest` sobre
      la estructura de producción. No sustituye probarlas sobre una copia de la base real antes de producción.

## 6. Vuelta atrás

Con la aplicación parada y los reinicios del cron desactivados (paso 3):

1. **Frontend:** vuelve a publicar la carpeta guardada en el paso 1. Backend y frontend se revierten a la vez (2b).
2. **Base, antes de arrancar el jar antiguo:** `V003__rollback.sql` es **obligatorio** si se aplicó V003.
3. **Jar y unidad:** copia `bollo-1.0.0.jar.anterior` sobre `bollo-1.0.0.jar`, restaura la línea `ExecStart`
   anterior, `systemctl daemon-reload` y arranca (ese jar lleva el perfil dentro).
4. Vuelve a activar los reinicios del cron.

Si la vuelta atrás cambia datos (scripts de abajo o una copia restaurada), sube la versión de caché como en el paso 3
antes de arrancar. Tras restaurar una copia el número puede coincidir con uno que los navegadores ya tienen: súbelo por
encima del que había antes de restaurar.

Resto de scripts:

- V006: el backend anterior funciona con la columna puesta; no hace falta revertirla. `V006__rollback.sql` la quita
  y los tokens cerrados que no hayan caducado vuelven a valer.
- V005: el backend anterior funciona con las columnas puestas; **no la reviertas**. `V005__rollback.sql` pierde las
  confirmaciones y las fechas de eliminación y no deshace la anonimización; al reaplicarla, las cuentas anonimizadas
  vuelven a quedar marcadas como eliminadas, con la fecha de la reaplicación. Las cuentas creadas con el backend antiguo mientras V005 está puesta quedan **sin
  confirmar** al volver a avanzar: tendrán que pedir el reenvío del correo para guardar equipo.
- V008: el backend anterior funciona con las columnas puestas; no hace falta revertirla, pero al cerrar una carrera
  regenera también los precios manuales y no conserva las marcas. `V008__rollback.sql` quita las marcas y conserva
  los precios.
- V007: el backend anterior funciona con la columna puesta; no la reviertas (`V007__rollback.sql` pierde los
  contadores).
- V004: `V004__rollback.sql` repone las filas retiradas.
- V009: `V009__rollback.sql` devuelve los precios movidos a la carrera 3.
- V002: `V002__rollback.sql` quita las claves; no repone las filas que borrara `V002__dedupe_results.sql`.
  `archive/V001__rollback.sql` solo si hubieras aplicado V001 (no es el caso de producción; ver el README de
  migración para sus límites).
- Como último recurso, restaura la copia previa. Se pierde lo escrito desde entonces, y **antes de restaurar** hay que
  apuntar las cuentas eliminadas para volver a borrarlas (ver «Repetir borrados tras restaurar» en `RETENCION.md`).

El certificado PEM del paso 2a tiene su propia vuelta atrás.

## 7. Limpieza (cuando todo esté validado)

- [ ] Borra el bundle de seguridad `FormulaBollo-pre-purge.bundle` (contiene el `.p12` antiguo).
- [ ] Pide a GitHub Support que purgue las referencias en caché de la PR nº 1 (`refs/pull/1/head`) y avisa a quien
      tenga el repositorio clonado de que vuelva a clonarlo.
- [ ] Cuando la migración esté validada se pueden eliminar a mano `circuit`, las columnas `*_legacy` y los
      `season_id` sobrantes (ver el README de migración).
