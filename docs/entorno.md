# Entorno

Datos recogidos en la fase 0 (19/11/2026). Lo marcado como «pendiente» necesita la tablet.

## Tablet

| Dato | Valor | Estado |
| --- | --- | --- |
| Modelo | ASUS P00C (ZenPad 10, Z300M), 2 GB de RAM | Aportado por Eneko |
| Android | 7.0.0 (API 24) | Aportado por Eneko |
| WebView | «Android System WebView», sin Chrome; última versión para Android 7.0 (previsiblemente 119) | Pendiente: la app la muestra en Ajustes → Diagnóstico |
| Resolución | 1280 × 800, previsiblemente | Pendiente: confirmar en la tablet |
| Alimentación | Siempre enchufada mientras está en uso | Aportado por Eneko |
| Paquete | `com.n3k0chan.panelcasa` | Acordado |

## Desarrollo

- Código y compilación en el contenedor Docker `3b42393586e1` (`ubuntu26`, Ubuntu 26.04, JDK 17), repositorio en `/root/panelcasa`.
- Android SDK: `/root/Android/Sdk` (plataformas 31–36, build-tools 34 y 35). Gradle 8.14 (wrapper), Android Gradle Plugin 8.11.1, Kotlin 2.2.20.
- Chrome 119 para capturas del panel: `/root/panelcasa-tools/chrome-linux64/` (Chrome for Testing 119.0.6045.105, fuera del repositorio).
- `adb` en Windows (Google Platform Tools instalado con winget).
- Sin emulador.

## Renfe Cercanías

- Horario (GTFS): `https://ssl.renfe.com/ftransit/Fichero_CER_FOMENTO/fomento_transit.zip`
  - 15,7 MB comprimido; `stop_times.txt` ocupa 273 MB descomprimido, con 1,8 millones de filas.
  - 1.168 paradas (925 con servicio), 131.208 viajes, 450 servicios, 15 redes de Cercanías.
  - Campos rellenos con espacios. Sin `direction_id`, `parent_station`, `calendar_dates` ni `trip_headsign`.
  - Un `service_id` por día concreto; cada versión cubre unos 30 días.
  - `stop_times.txt` viene agrupado por viaje (130.774 tramos = 130.774 viajes distintos), lo que permite una sola pasada.
  - El código de red es el prefijo de `route_id`: 10 Madrid, 20 Asturias, 30 Sevilla, 31 Cádiz, 32 Málaga, 40 Valencia, 41 Murcia/Alicante, 45 Cartagena, 46 Ferrol, 47 León, 51 Rodalies de Catalunya, 60 Bilbao, 61 San Sebastián, 62 Santander, 70 Zaragoza.
- Tiempo real (GTFS Realtime, CC BY 4.0):
  - Actualizaciones de viaje: `https://gtfsrt.renfe.com/trip_updates.pb` (~30 KB). También existe `trip_updates_LD.pb` (larga distancia, no se usa).
  - Avisos: `https://gtfsrt.renfe.com/alerts.pb` (~36 KB).
  - Hay versiones `.json` de ambos (~5 veces más grandes); solo se usan como referencia en las pruebas.
  - Los `trip_id` del tiempo real coinciden exactamente con los del horario (438 de 438 en la muestra).
  - El retraso viene a nivel de viaje (`TripUpdate.delay`, segundos), y también en la primera `StopTimeUpdate`.
  - Los avisos traen castellano y valenciano/catalán, ambos etiquetados como `es`; el castellano va primero. Algunos repiten identificador.

## Open-Meteo (desde el 15/12/2026)

- `https://api.open-meteo.com/v1/forecast?latitude=…&longitude=…` con `current`, `hourly` (12 horas), `daily` (4 días), `timezone=auto` y `timeformat=unixtime`. Ver `MeteoRepository.url`.
- Gratuita y sin clave para uso no comercial: menos de 10.000 peticiones al día, 5.000 a la hora y 600 al minuto. Licencia CC BY 4.0: hay que citar «Open-Meteo.com» junto a los datos (está en el pie del panel).
- ~1,3 KB por respuesta (Met.no: ~40 KB). La app pregunta cada 15 minutos con el panel a la vista: ~96 peticiones y ~125 KB al día como mucho.
- `best_match` combina los modelos más adecuados para cada punto (DWD ICON-EU, Météo-France AROME/ARPEGE, ECMWF…); los regionales se actualizan cada hora. El bloque `current` es de 15 minutos (en España, interpolado de los datos horarios).
- Códigos WMO (`weather_code`) traducidos a los `symbol_code` de Met.no en `WmoSymbols`, para no cambiar los iconos del panel.
- La lluvia de cada hora viene en la marca de la hora SIGUIENTE (suma de la hora anterior); el analizador la desplaza.
- Certificado de Let's Encrypt: `open-meteo.com` → YR1 → Root YR → ISRG Root X1 (empaquetada).

Motivo del cambio: fuera de los países nórdicos, Met.no solo actualiza la previsión cada 6 horas («for the rest of the world every 6 hours», documentación de Locationforecast 2.0) y Eneko la notaba menos exacta que la del móvil.

## Autobuses: EMT e interurbanos (desde el 16/12/2026)

- **Llegadas: servicio del Consorcio Regional de Transportes de Madrid (CRTM)**, el de «Próximas llegadas» de su web. Sin cuenta ni clave. No está documentado: si cambia, no lo detectan las pruebas (usan respuestas guardadas), sino `./gradlew :emt:smoke -Pstop=6_72` o `-Pstop=8_07901` (prueba real) y el diagnóstico de la app.
  - Códigos de parada: modo + número. EMT = 6 (`6_72`, el número de la marquesina). Interurbanos = 8, con 5 cifras (`8_07901`; `8_7901` no existe).
  - `GET https://www.crtm.es/widgets/api/GetStopsTimes.php?codStop={código}&type=1&orderBy=2&stopTimesByIti=3` → `stopTimes.times.Time[]` con `line.shortDescription`, `destination` y `time` (ISO con zona). En interurbanos `destination` es «ORIGEN (…)-DESTINO (…)»: la app se queda con lo que va tras el último «)-».
  - `GET https://www.crtm.es/widgets/api/GetStopsInformation.php?codStop={código}` → `stops.StopInformation` con `name`, `coordinates` y `lines.Line[]`. Parada inexistente: `{"stops":{}}`.
  - Es XML convertido a JSON: una lista con un solo elemento llega como objeto. Una parada inexistente en GetStopsTimes da HTTP 502 `service_unavailable`, igual que una caída.
  - **Urbanos de otros municipios** (Getafe 1, 2, 3B; Fuenlabrada 6…): comparten parada con los interurbanos (código 8) y salen en sus líneas, pero GetStopsTimes no da sus tiempos (probado con `type` 0–3 y con el prefijo 9, 16/12/2026).
  - No da la distancia del autobús ni si la hora es estimada o programada.
  - Certificado: GlobalSign GCC R46 OV TLS CA 2025 → GlobalSign Root R46, sin la firma cruzada con R3: Android 7.0 no tiene R46, así que va empaquetada (`res/raw/globalsign_root_r46.pem`, SHA-256 4F:A3:12:6D:…:40:C9, igual en globalsign.com y en la cadena servida).
- **Paradas de interurbanos para el mapa:** capa de datos abiertos del CRTM en ArcGIS, «Elementos de la Red de Autobuses Interurbanos», consultada por zona al tocar el mapa: `https://services5.arcgis.com/UxADft6QPcvFyDU1/arcgis/rest/services/M8_Red/FeatureServer/0/query` (campos `IDESTACION` = código `8_…`, `DENOMINACION`, `LINEAS`). 8.716 paradas. Certificado DigiCert Global Root G2, que está en Android 7.0 (`c90bc37d.0`). La capa `M6_Red` (EMT) usa otra numeración que no coincide con la de las marquesinas, por eso las de la EMT salen de su GTFS.
- **Licencia del CRTM** (http://www.crtm.es/licencia-de-uso, 16/12/2026): permite uso comercial y no comercial. Hay que citar al CRTM como fuente, indicando si son datos en bruto o explotados, y en apps mostrar «Powered by CRTM» con enlace a http://www.crtm.es/. La app lo pone en la columna y en ajustes.
- **Descartado: API MobilityLabs de la EMT** (`openapi.emtmadrid.es`). Exige cuenta, también para las llegadas, el registro pide teléfono y solo cubre la EMT.
- **Lista de paradas para el mapa:** GTFS abierto de la EMT (21 MB, licencia ODC-BY): `https://datos.emtmadrid.es/dataset/9b23259a-4491-494b-9695-36a7709b2c12/resource/3cba2058-9833-422c-a704-bf992d31d2ee/download/gtfs_emt.zip`. De `stops.txt` se empaquetan número, nombre y coordenadas (`app/src/main/assets/emt/paradas.txt`, ~4.900 paradas, 236 KB; 15/12/2026). Regenerar: `./gradlew :emt:stops -Pzip=/ruta/gtfs_emt.zip`. Las paradas nuevas que falten se pueden añadir igualmente por número.

## Mapa de paradas (OpenStreetMap)

- Teselas `https://tile.openstreetmap.org/{z}/{x}/{y}.png`, solo en la pantalla de elegir parada. Las descarga la app (`TileCache`), no el WebView, para mandar el User-Agent de la app (lo exigen las normas de uso de OSM) y validar con las raíces empaquetadas. Caché de 30 días y como mucho 1.500 teselas (~25 MB) en la caché de la app. Atribución «© colaboradores de OpenStreetMap» en el mapa.
- Certificado: GlobalSign Atlas R46 → GlobalSign Root R46, firmada por GlobalSign Root R3, que está en el almacén de Android 7.0.

## MET Norway (hasta el 15/12/2026, ya no se usa)

- `https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=…&lon=…` (4 decimales como máximo).
- `User-Agent: pepe/1.0 pepe42rdh@hotmail.com`.
- ~40 KB por respuesta. Datos por horas durante unos 2,5 días y cada 6 horas después. `Expires` a unos 30 minutos.

## Certificados en Android 7.0

Comprobado en la JVM con el almacén de autoridades de AOSP `android-7.0.0_r1` (147 raíces):

| Dominio | Raíz de la cadena | Con Android 7.0 |
| --- | --- | --- |
| `ssl.renfe.com` | USERTrust RSA Certification Authority | Válido |
| `gtfsrt.renfe.com` | USERTrust RSA Certification Authority | Válido |
| `api.met.no` | HARICA TLS RSA Root CA 2021 (vía GEANT TLS RSA 1) | **Falla**: Android 7.0 solo trae HARICA 2011 |

Raíces empaquetadas en la app (`app/src/main/res/raw/`), como anclas adicionales a las del sistema:

| Raíz | SHA-256 | Motivo |
| --- | --- | --- |
| HARICA TLS RSA Root CA 2021 | `D9:5D:0E:8E:DA:79:52:5B:F9:BE:B1:1B:14:D2:10:0D:32:94:98:5F:0C:62:D9:FA:BD:9C:D9:99:EC:CB:7B:1D` | Necesaria para Met.no |
| HARICA TLS ECC Root CA 2021 | `3F:99:CC:47:4A:CF:CE:4D:FE:D5:87:94:66:5E:47:8D:15:47:73:9F:2E:78:0F:1B:B4:CA:9B:13:30:97:D4:01` | Variante ECC de la anterior |
| ISRG Root X1 | `96:BC:EC:06:26:49:76:F3:74:60:77:9A:CF:28:C5:A7:CF:E8:A3:C0:AA:E1:1A:8F:FC:EE:05:C0:BD:DF:08:C6` | Por si algún dominio pasa a Let's Encrypt |
| ISRG Root X2 | `69:72:9B:8E:15:A8:6E:FC:17:7A:57:AF:B7:17:1D:FC:64:AD:D2:8C:2F:CA:8C:F1:50:7E:34:45:3C:CB:14:70` | Ídem, ECC |

Con ellas, los tres dominios validan en la JVM contra el almacén de Android 7.0.

**En la tablet real (20/11/2026), Met.no falló igualmente** con `CertPathValidatorException: Trust anchor for certification path not found`. El servidor envía HARICA 2021 firmada en cruzado por «Hellenic RootCA 2015» (que Android 7.0 no tiene), y el validador de Android 7.0 sigue la cadena tal como llega en vez de cortarla en el ancla HARICA 2021 empaquetada. El validador de Java sí la corta, por eso no se vio en la primera comprobación.

**Causa real (20/11/2026, segunda prueba):** los ficheros de HARICA tal como los publica HARICA llevan líneas de texto (`Subject: …`) antes del bloque PEM. El lector de Android 7.0 (Conscrypt) falla con `ParsingException … ASN.1 WRONG_TAG` y la raíz no llega a cargarse, ni en `network_security_config` ni en la app; el lector de Java las ignora, por eso no se vio en el PC. Corregido: ficheros reducidos al bloque PEM (huellas sin cambios), lector tolerante `net/.../Pem.kt` y una prueba que impide volver a empaquetar raíces con texto extra.

Además, como refuerzo: `net/.../BundledRootsTrustManager.kt`. Primero valida el sistema (con `network_security_config`); solo si falla, se repite una validación PKIX completa (firmas, fechas, uso de clave de servidor) contra las cuatro raíces empaquetadas, cortando la cadena en cuanto aparece una de ellas. El nombre del servidor lo sigue comprobando `HttpsURLConnection`. Comprobado con conexiones reales (`./gradlew :net:liveTls`): solo con las 147 raíces de Android 7.0, Met.no da `SSLHandshakeException`; con el respaldo, HTTP 200; Renfe valida por la vía normal.
