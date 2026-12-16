# Panel de casa

Launcher para una tablet Android 7 (ASUS ZenPad 10) con un panel en columnas: el tiempo, los próximos trenes de Cercanías de una estación, los autobuses de las paradas que elijas (EMT e interurbanos) y temporizadores de cocina. Se ven dos columnas a la vez y se avanza deslizando el dedo. Panel lateral para abrir apps. Sin servidor propio: la app descarga directamente de Renfe, Open-Meteo y el Consorcio de Transportes de Madrid. Con Android 10 o posterior se añadirá una columna de Google Home (fase 5, pendiente).

- Estado y medidas: [`docs/ESTADO.md`](docs/ESTADO.md)
- Entorno, feeds y certificados: [`docs/entorno.md`](docs/entorno.md)
- Pasos en la tablet: [`docs/tablet.md`](docs/tablet.md)

## Estructura

| Carpeta | Qué es |
| --- | --- |
| `net/` | Cliente HTTP mínimo (Kotlin puro) |
| `renfe/` | GTFS y GTFS Realtime de Renfe Cercanías, sentidos, próximos trenes, buscador (Kotlin puro) |
| `meteo/` | Previsión de Open-Meteo (Kotlin puro) |
| `emt/` | Autobuses EMT e interurbanos: llegadas, paradas cercanas y detalle (Kotlin puro) |
| `panel/` | Panel web: `index.html`, `style.css`, `app.js`, `icons.js`; `dev.html` y `mock-data.js` solo para pruebas |
| `app/` | App Android: launcher, panel lateral, temporizadores, ajustes, mapa de paradas (`src/main/assets/map`), diagnóstico |
| `tools/` | `screenshots.sh` (capturas del panel con Chrome 119) |
| `docs/` | Documentación |

## Compilar y probar

Todo se ejecuta en el contenedor `3b42393586e1`, en `/root/panelcasa`:

```sh
./gradlew test                       # todas las pruebas
./gradlew :app:assembleDebug         # APK de depuración
./gradlew :app:lintDebug             # análisis estático
./gradlew :renfe:benchmark -Pzip=/ruta/fomento_transit.zip -Pstation=70108   # tiempo y memoria del procesado
./gradlew :renfe:smoke -Pstation=70108                                       # prueba real contra Renfe (necesita red)
./gradlew :emt:smoke                                                         # prueba real de las llegadas de la EMT (CRTM, sin cuenta)
sh tools/screenshots.sh              # capturas del panel en tools/out/
```

El panel web también se puede abrir en cualquier navegador: `panel/dev.html?mode=A&alerts=1` (parámetros en `panel/mock-data.js`; `col=2&timers=1` para ver autobuses y temporizadores).

## Instalar en la tablet

Desde Windows, con `adb` y la tablet conectada:

```powershell
docker exec 3b42393586e1 sh -c "cd /root/panelcasa && ./gradlew :app:assembleDebug"
docker cp 3b42393586e1:/root/panelcasa/app/build/outputs/apk/debug/app-debug.apk $env:TEMP\panelcasa-debug.apk
adb install -r $env:TEMP\panelcasa-debug.apk
```

Sin adb y resto de pasos (pantalla de inicio, ASUS, métricas): [`docs/tablet.md`](docs/tablet.md).

## Uso habitual

- **Cambiar de columnas:** desliza el dedo a izquierda o derecha en el panel. Se ven dos a la vez y los puntos de abajo indican dónde estás; se queda donde lo dejes. Cuáles salen y en qué orden: rueda dentada → Columnas del panel.
- **Autobuses (EMT e interurbanos):** sin cuenta. Rueda dentada → Autobuses → Paradas: escribe el número de la marquesina o del poste y pulsa «EMT Madrid» o «Interurbano», o usa «Buscar en el mapa» (azul: EMT; rojo: interurbanos), que empieza en tu casa y propone la parada más cercana al punto tocado. «Nombre» le pone uno tuyo («Al trabajo»). Los urbanos de otros municipios (Getafe, Fuenlabrada…) no tienen tiempos: el Consorcio no los da.
- **Temporizadores:** en su columna, toca un tiempo para empezar (hasta 6 a la vez); «+1 min» y «✕» en cada uno. Al terminar, el panel vuelve al frente aunque haya otra app o la tablet esté bloqueada, enciende la pantalla y suena hasta que lo tocas (2 minutos como mucho).
- **Cambiar de estación:** rueda dentada (abajo en el panel lateral) → Estación de Cercanías. Usa el horario ya descargado, sin red.
- **Fijar apps en el panel lateral:** rueda dentada → Apps del panel lateral; marcar y ordenar con ▲ ▼. «Todas» abre la lista completa.
- **Presentación de los trenes:** automática (por sentidos en estaciones de paso, lista única en nudos y cabeceras), o forzada en ajustes.
- **Número de trenes:** rueda dentada → «Trenes en cada sentido» y «Trenes en la lista única» (1 a 30). Si no caben, la columna se desplaza con el dedo («▾ N más») y vuelve arriba sola a los 30 s.
- **Bloquear la tablet:** candado del panel lateral. La primera vez pide activar el permiso de bloqueo (administrador del dispositivo, solo «bloquear pantalla»); para desinstalar, quitarlo antes en ajustes.
- **Brillo del panel:** rueda dentada → Pantalla. El horario de encendido y apagado se programa en la propia tablet, no en la app.
- **Volver al launcher original:** rueda dentada → Cambiar la pantalla de inicio.
- **Diagnóstico:** rueda dentada → Diagnóstico → Exportar informe.

## Mantenimiento

- **Validación TLS en Android 7.0:** `net/.../BundledRootsTrustManager.kt` repite la validación contra las raíces empaquetadas si la del sistema falla (Android 7.0 no corta las cadenas firmadas en cruzado). Comprobación en vivo: `./gradlew :net:liveTls -Paosp=/root/panelcasa-data/aosp-ca -Proots=app/src/main/res/raw`.
- **Raíces de certificados:** si Renfe u Open-Meteo cambian de autoridad y la tablet deja de conectar (el diagnóstico muestra «ERROR DE CERTIFICADO»), añadir la nueva raíz en `app/src/main/res/raw/` y en `app/src/main/res/xml/network_security_config.xml`, y publicar un APK nuevo. Comprobación previa en la JVM con el almacén de Android 7.0: ver `docs/entorno.md`.
- **Identificación de la app:** constante `PanelApp.USER_AGENT`.
- **Redes de Cercanías nuevas:** mapa de prefijos en `renfe/.../Model.kt` (`Networks`).
- **Google Home (fase 5):** pendiente; se conectará en `app/.../HomeColumn.kt`, que ya está detrás de la puerta de versión (`VersionGate`, API 29).

## Datos

Renfe Cercanías (horario y tiempo real, CC BY 4.0), Open-Meteo.com (CC BY 4.0, uso no comercial sin clave), autobuses «Powered by CRTM» (Consorcio Regional de Transportes de Madrid, licencia de datos abiertos del CRTM), lista de paradas de EMT Madrid (datos abiertos, ODC-BY) y, en el mapa de paradas, teselas de OpenStreetMap (© colaboradores de OpenStreetMap). La atribución aparece en cada columna y en el mapa.
