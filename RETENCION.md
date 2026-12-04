# Retención de datos personales

Describe lo que hace la aplicación hoy. **El texto legal y los plazos que no dependen del código los redacta el titular**. Los plazos de las copias de seguridad y los procedimientos por correo describen lo que el titular se compromete a hacer: deben cumplirse de verdad.

| Dato | Dónde | Cuánto se conserva |
|---|---|---|
| Usuario, correo, contraseña (hash bcrypt) | tabla `account` | Mientras exista la cuenta. |
| Elecciones de Fantasy | tabla `fantasy_election` | Mientras exista la cuenta y, tras eliminarla, de forma anónima (ver abajo). |
| IP y usuario enmascarado en login rechazado; IP en recuperación bloqueada | logs del servidor | 30 días, tope 500 MB (`logback-spring.xml`). Con el perfil `pro` solo se escriben en esos ficheros, no en la salida estándar. |
| Token de sesión `auth` (usuario e id) | navegador (`localStorage`) | 15 días; se borra al cerrar sesión o al detectarse inválido. |
| Token de dispositivo `device` (usuario e id) | navegador (`localStorage`) | 90 días. **Sobrevive al cierre de sesión a propósito** (dispositivo recordado); solo se borra al eliminar la cuenta desde ese navegador. |
| `apiCache` (copia de respuestas de la API, con los usuarios e id de la clasificación Fantasy) | navegador (`localStorage`) | Hasta que cambie la versión de caché. |
| `actualSeason` (temporada actual, sin datos personales) | navegador (`localStorage`) | Hasta que el servidor devuelva otra o se borre el almacenamiento. |
| Copias de seguridad de la base | servidor | 30 días. Si se restaura una copia, se repiten los borrados de cuentas hechos desde la fecha de esa copia. |

## Eliminar la cuenta

`DELETE /account/me` (con la contraseña actual; las cuentas de administrador no pueden):

- Se **anonimiza** la fila de `account`: usuario `~<id>`, correo `~<id>@deleted_account.invalid` (las borradas antes conservan `@deleted.invalid`), contraseña aleatoria, sin confirmar, con `deleted_at`. Usuario y correo originales quedan libres. Las sesiones anteriores dejan de valer.
- Las elecciones y los puntos **se conservan** pero **no aparecen** en la clasificación.
- No hay borrado automático de cuentas inactivas ni de cuentas sin confirmar: se borran a petición por correo al titular.
- No hay exportación de datos desde la aplicación: el titular los envía por correo si alguien los pide, en un mes como máximo.

## Repetir borrados tras restaurar

1. **Antes de restaurar**, con la base actual todavía disponible:
   `mariadb -N <bd> -e "SELECT id FROM account WHERE deleted_at IS NOT NULL" > cuentas_borradas.txt`
   y apunta la versión de caché:
   `mariadb -N <bd> -e "SELECT version FROM cache WHERE name = 'general_cache'"`.
   Si la base se ha perdido, los ids salen de las líneas `Cuenta eliminada: id=N` de los logs (solo se escriben cuando
   el borrado se ha confirmado), y como versión anterior usa un número claramente mayor que el de la copia.
2. Restaura la copia y aplica las migraciones que le falten, con la aplicación parada.
3. Vuelve a anonimizar esos ids (sustituye la lista) antes de arrancar:

   ```sql
   UPDATE account SET username = CONCAT('~', id), email = CONCAT('~', id, '@deleted_account.invalid'),
          password = '!', admin = 0, email_confirmed = 0, token_version = token_version + 1, deleted_at = NOW()
   WHERE id IN (<ids>);
   ```

4. Antes de arrancar, sube la versión de caché **por encima de la apuntada en el paso 1** (sustituye `<anterior>`), como
   en `DEPLOY.md` §6. La copia restaurada trae un número viejo, y subirlo en uno puede dar uno que los navegadores ya
   tienen:

   ```sql
   INSERT INTO cache (name, version) VALUES ('general_cache', <anterior> + 1)
   ON DUPLICATE KEY UPDATE version = GREATEST(version, <anterior>) + 1;
   ```

## Aviso en el registro

El formulario muestra una frase informativa y, si `LEGAL_NOTICE_TEXT` (`FormulaBollo/src/app/components/fantasy/privacy-notice.ts`) no está vacío, el texto legal del titular. Hoy lleva el responsable, la finalidad (jugar a Fantasy), el plazo (mientras exista la cuenta) y cómo borrarla (botón «Eliminar mi cuenta»).
