# AetherMesh

Aplicación nativa Android (**Kotlin + Jetpack Compose + Material 3**) de mensajería y red mesh **100% fuera de línea** (sin servidores ni internet), diseñada para operar sobre radio local con cifrado autenticado y bajo consumo adaptativo.

> **Estado del proyecto:** Compilado y validado con pruebas unitarias JVM (`:app:testDebugUnitTest`). El alcance real y el consumo energético dependen del chipset Bluetooth/Wi-Fi y las políticas de ahorro de cada teléfono Android.

## Características principales

### Motor de radio híbrido
- **BLE Coded PHY (`BLE Coded LR`) + fallback automático:** Usa *Extended Advertising* (`PHY_LE_CODED`) con fallback a `PHY_LE_1M` y *Legacy Advertising*, más escaneo dual filtrado por Manufacturer ID `0xFFFF`. En advertising sin conexión, la selección interna entre **S8** y **S2** la realiza el firmware del controlador Bluetooth.
- **Wi-Fi Direct (`WifiP2pManager`, TCP `:8988`):** Enlace rápido bajo demanda para nodos con buena señal (`RSSI > -78 dBm` y `PDR > 85%`) y canal directo HD (`0xA9`) para imágenes de hasta **`640×480` (~64 KB)** sin pasar por el límite de 32 fragmentos de BLE.
- **Wi-Fi Aware (NAN):** Descubrimiento e intercambio L2 opcional en dispositivos con soporte hardware (`FEATURE_WIFI_AWARE`).
- **Portal Web Local (`NanoHTTPD :8080`):** Permite que invitados conectados al Hotspot (iOS/PC) participen en el **canal Público (`0x0000`)** y reciban alertas **SOS**, con rate-limit por IP y sin exponer canales privados ni DMs.

### Enrutamiento inteligente sin inundación
- **Cabecera binaria Big-Endian de 26 bytes** con `ChannelHash` (2B) para reenvío ciego y checksum de integridad.
- **Fragmentación de capa única (`150 B` carga + `26 B` cabecera = `176 B ≤ 180 B`)** y **Selective ACK/NACK** con máscara de 32 bits (retransmite únicamente fragmentos faltantes).
- **Deduplicación LRU (500 hashes FNV-1a)**, supresión de reenvíos por retardo inverso al RSSI + jitter (`5–45 ms`), caché de rutas (5 min) y **Token Bucket** con bypass inmediato **Prioridad 0** para `SOS`.
- **Repetidor / puente ciego en 3 modos:** `Automático` (se pausa si batería ≤ 20%), `Siempre activo` y `Solo SOS`.
- **Pacing adaptativo por densidad:** Espacia los fragmentos automáticamente cuando aumentan los vecinos cercanos (`+60 ms` con ≥ 4 nodos, `+120 ms` con ≥ 8 nodos).

### Bitrate adaptativo para voz e imágenes
| Modo de enlace | Voz (AMR-NB 8 kHz + fallback ADPCM) | Imagen (WEBP B/N o Color) |
|---|---|---|
| **Coded S8** (largo alcance / señal débil ≤ -80 dBm) | `~650 B/s` (`4.75 kbps`, `8,000 Hz`, máx. `4.5 s`) | Máx. `2.2 KB` (`160×120`) |
| **Coded S2 / BLE 1M** | `~900 B/s` (`6.70 kbps`, `8,000 Hz`, máx. `4.5 s`) | Máx. `3.6–3.8 KB` (`200×150`) |
| **Wi-Fi Direct HD** | `~1,600 B/s` (`12.2 kbps`, `8,000 Hz`, máx. `5.0 s`) | Máx. `64 KB` (`640×480`) |

- Selector integrado de **B/N o Color**, resolución (`160×120`, `200×150`, `240×180`) y presupuesto de peso máximo.

### Seguridad y privacidad
- **Sin servidores ni respaldo en la nube:** `android:allowBackup="false"` evita que el propio sistema Android copie claves o historial hacia Google Drive o backups USB.
- **Canales grupales:** Clave **AES-128-GCM** y `ChannelHash` derivados con SHA-256 desde la contraseña del canal (compartible por código **QR offline** mediante galería o foto de cámara).
- **Chats privados 1 a 1:** Intercambio de claves **ECDH P-256** con rotación de ID efímero cada 10 minutos (ventana de gracia de 2 minutos para paquetes en tránsito).
- **Autenticación de cabecera (GCM AAD):** Los campos inmutables (`type | channelHash | msgId | srcId | dstId`) se autentican con `cipher.updateAAD(...)` para impedir manipulación por nodos intermedios.
- **Almacenamiento local cifrado:** Las claves de canal y el historial reciente se cifran con **Android Keystore (`AES-256-GCM`)**.

### Herramientas de campo
- **Brújula táctica offline:** Al tocar cualquier pin **GPS** o alerta **SOS**, muestra rumbo, distancia y flecha en vivo usando los sensores del teléfono (con botón opcional `geo:` para mapas instalados).
- **Radar de nodos:** Visualización por RSSI con Composite Score (RSSI, PDR, saltos, batería).
- **Optimización de energía:** Cambio automático de BLE entre `LOW_LATENCY` y `BALANCED` cuando se apaga la pantalla o la batería baja del 30% (reactivando alto rendimiento al enviar `SOS`), más accesos directos para batería sin restricciones, ubicación en segundo plano y auto-inicio en ROMs restrictivas (Xiaomi, Samsung, Oppo/OnePlus, Huawei, Vivo, ASUS).
- **Multi-idioma:** Selector desplegable con idioma del sistema Android por defecto + Español, English, Português, Français, Deutsch e Italiano (compatible con Android 8–15+).

## Requisitos y compilación

- **Android mínimo:** API 26 (Android 8.0)
- **JDK:** 21
- **Gradle:** `./gradlew :app:testDebugUnitTest assembleDebug`
- **APK generado:** `app/build/outputs/apk/debug/app-debug.apk`

## Permisos principales
Los permisos de Bluetooth (`BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`), ubicación (`ACCESS_FINE_LOCATION`), micrófono (`RECORD_AUDIO`), cámara (`CAMERA`) y dispositivos Wi-Fi cercanos (`NEARBY_WIFI_DEVICES`) se solicitan **una sola vez** al primer inicio (Android 10+ requiere aceptar ubicación en segundo plano en un paso separado desde la pestaña **Red**).

## Limitaciones conocidas
- El canal **Público** usa una clave conocida por defecto y el **Portal Web Local** funciona sobre HTTP dentro del Hotspot local.
- Los beacons ECDH actuales aún no usan firmas de identidad persistentes (TOFU / verificación QR de huella).
- La potencia de transmisión `TX_POWER_HIGH` y el `WakeLock` parcial aumentan el consumo de batería frente a apps convencionales en reposo.

## Licencia

Este proyecto se distribuye bajo la licencia **GNU General Public License v3.0 (GPL-3.0)**. Consulta el archivo [LICENSE](LICENSE) para ver el texto completo.

```text
Copyright (C) 2026 AetherMesh contributors

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.
```
