# Retención de datos personales

Describe lo que hace la aplicación hoy. **El texto legal y los plazos que no dependen del código los redacta el titular** (huecos marcados con `PENDIENTE`).

| Dato | Dónde | Cuánto se conserva |
|---|---|---|
| Usuario, correo, contraseña (hash bcrypt) | tabla `account` | Mientras exista la cuenta. |
| Elecciones de Fantasy | tabla `fantasy_election` | Mientras exista la cuenta y, tras eliminarla, de forma anónima (ver abajo). |
| IP y usuario enmascarado en fallos de login/registro | logs del servidor | 30 días, tope 500 MB (`logback-spring.xml`). |
| Copias de seguridad de la base | servidor | PENDIENTE: plazo y cómo se purgan las cuentas ya eliminadas. |

## Eliminar la cuenta

`DELETE /account/me` (con la contraseña actual; las cuentas de administrador no pueden):

- Se **anonimiza** la fila de `account`: usuario `~<id>`, correo `~<id>@deleted.invalid`, contraseña aleatoria, sin confirmar, con `deleted_at`. Usuario y correo originales quedan libres. Las sesiones anteriores dejan de valer.
- Las elecciones y los puntos **se conservan** pero **no aparecen** en la clasificación.
- No hay borrado automático de cuentas inactivas ni de cuentas sin confirmar. PENDIENTE: decidir si hace falta.
- No hay exportación de datos. PENDIENTE: decidir si hace falta.

## Aviso en el registro

El formulario muestra una frase informativa y, si `LEGAL_NOTICE_TEXT` (`FormulaBollo/src/app/components/fantasy/privacy-notice.ts`) no está vacío, el texto legal del titular. Hoy está vacío.
