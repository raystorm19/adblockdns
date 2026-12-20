# AdBlock DNS

App Android que crea una VPN local (solo DNS) y reenvia las consultas a AdGuard DNS
(94.140.14.14 / 94.140.15.15) para bloquear anuncios y rastreadores.

## Compilar con GitHub Actions
1. Crea un repositorio en GitHub y sube TODO el contenido de esta carpeta (incluida `.github`).
2. Ve a la pestana **Actions** -> "Build APK" (se ejecuta solo al hacer push; tambien puedes usar "Run workflow").
3. Cuando termine, abre la ejecucion y descarga el artefacto **AdBlockDNS-apk** (contiene app-debug.apk).
4. Instala el APK en el telefono y abre la app -> **Activar** -> acepta el permiso de VPN.

## Arranque automatico
Si dejas la proteccion en **Activar**, se vuelve a iniciar sola al encender el telefono.
Si la apagas con el boton **Desactivar**, no arranca. Ademas, en Ajustes -> Red e internet -> VPN
-> (engranaje de la app) puedes activar **VPN siempre activada** como refuerzo.
