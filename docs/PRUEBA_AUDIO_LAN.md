# Prueba de audio PTT entre dos teléfonos (LAN)

Este documento es una guía de validación manual. **La lista todavía no está ejecutada**: las pruebas unitarias y una compilación de CI no demuestran por sí solas que dos teléfonos intercambien audio correctamente.

## Topología y requisitos

- Un teléfono actúa como anfitrión; el otro se conecta como cliente.
- Ambos deben estar en la misma Wi-Fi/LAN IPv4 y poder comunicarse entre sí.
- El anfitrión escucha TCP en el puerto **8988**.
- Desactivar temporalmente VPN durante el diagnóstico.
- Evitar redes Wi-Fi de invitados o puntos de acceso con *AP/client isolation*.
- No hace falta Internet ni redirigir el puerto 8988 en el router. No exponer este prototipo a Internet.
- Conceder permiso de micrófono a Nextel App en ambos teléfonos.
- La app usa PCM mono, 16 kHz, 16 bits: cada frame de 640 bytes representa 20 ms de audio.
- Registrar modelo del teléfono, versión Android, IP local, tipo de Wi-Fi y distancia aproximada al router.

## Procedimiento de aceptación

| Prueba | Procedimiento | Resultado que debe observarse |
|---|---|---|
| Crear sala | En A, crear una sala | Estado de anfitrión activo, sin error de bind |
| Unirse | En B, conectar a la IPv4 de A | A y B indican conexión |
| Audio A → B | Mantener PTT en A y hablar; soltar | B oye voz inteligible; el audio se detiene al soltar |
| Audio B → A | Repetir desde B | A oye voz inteligible |
| Repetición | Hacer 10 pulsaciones por sentido | Sin bloqueo ni necesidad de reiniciar la app |
| Micrófono denegado | Denegar permiso y pulsar PTT | Mensaje claro; la app no se cierra |
| Salida y reconexión | Cerrar la sesión B y volver a unir | La sala sigue operativa y no se reproduce audio viejo |
| Segundo plano | Probar con pantalla apagada, si Android lo permite | Servicio y permisos mantienen el comportamiento previsto |
| Congestión | Alejar B o introducir señal Wi-Fi débil | Registrar cortes/retardo; no asumir calidad garantizada |

## Registro de resultados

Completar una fila por dispositivo y por ejecución:

| Campo | Teléfono A (anfitrión) | Teléfono B (cliente) |
|---|---|---|
| Modelo / Android | Pendiente | Pendiente |
| IPv4 local | Pendiente | Pendiente |
| Red / banda Wi-Fi | Pendiente | Pendiente |
| Permiso de micrófono | Pendiente | Pendiente |
| A → B / B → A | Pendiente | Pendiente |
| Cortes / retardo percibido | Pendiente | Pendiente |
| Reconexión | Pendiente | Pendiente |

Anotar por separado si el router tiene aislamiento de clientes. Si la conexión falla, confirmar primero que ambos teléfonos están en la misma subred y que el router permite tráfico TCP entre clientes.

## Límites conocidos del prototipo

- TCP en LAN; no equivale a conectividad entre redes distintas.
- La cola limitada prioriza audio reciente descartando frames antiguos bajo congestión; esto puede producir cortes audibles.
- La reproducción usa una salida serializada. No hay todavía mezcla de voces simultáneas con sincronización por participante.
- En la implementación actual, el anfitrión entrega los frames recibidos de los participantes a un único despachador de reproducción y a una única salida PCM. Los frames se reproducen secuencialmente; **no se suman muestras de dos emisores en un mezclador**. Por lo tanto, que la sala admita varios participantes no significa que admita conversación superpuesta con mezcla de voces inteligible. La mezcla multipista debe implementarse y probarse por separado.
- El formato de paquete actual contiene tipo, longitud y payload; **no incluye identificador de participante, número de secuencia ni marca temporal**. El socket identifica el origen mientras la conexión está activa, pero esos metadatos no viajan con cada frame. Por eso aún no se pueden medir pérdidas, reordenamiento lógico ni latencia por emisor de forma fiable, ni sincronizar una futura mezcla multipista.
- Antes de introducir esos campos debe versionarse el protocolo o acordarse una negociación compatible; no cambiar el encuadre unilateralmente porque rompería la interoperabilidad entre versiones.
- La ejecución de CI valida compilación y pruebas automatizadas, no micrófonos, altavoces, acústica, latencia ni interoperabilidad entre modelos Android.
- No usar una red pública ni publicar el puerto 8988: este prototipo no documenta autenticación ni cifrado de extremo a extremo.

## Siguiente paso técnico

Diseñar una versión de protocolo compatible que añada identidad estable de participante y secuencia por emisor. Añadir pruebas de ida y vuelta y de rechazo de versiones incompatibles antes de modificar el flujo de audio en producción.
