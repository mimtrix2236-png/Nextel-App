# Nextel App

Aplicación Android Push-to-Talk (PTT), inspirada en el uso de radios: mantener presionado para transmitir y soltar para dejar de hablar.

## Primera etapa: conexión LAN

- Android nativo con Kotlin y Jetpack Compose.
- Interfaz oscura con acentos azul eléctrico y rojo.
- Crear una sala anfitriona y conectar hasta 15 teléfonos adicionales mediante IP local (16 participantes en total, contando al anfitrión).
- Transporte de voz PCM mono a 16 kHz mediante TCP en la red Wi-Fi local.
- Botón PTT de mantener presionado.
- Servicio en primer plano para mantener el ciclo de vida de la conexión.
- Durante la transmisión, el servicio activa el tipo de primer plano `microphone` junto con `mediaPlayback` en Android 11+; al soltar PTT vuelve a `mediaPlayback`. Requiere el permiso de micrófono concedido.
- Navegación visual inicial para Inicio, Grupos, Canales y Perfil.

## Estado de desarrollo

La conexión LAN y el flujo básico de captura/envío y reproducción de audio están implementados en el código. La compilación automática ejecuta pruebas unitarias y ensambla la variante debug; eso no sustituye una prueba de audio entre dos teléfonos reales.

En el anfitrión, cada participante remoto tiene una cola de salida PCM acotada a 25 frames (aprox. 500 ms) y un escritor TCP propio. Si un cliente no puede recibir al ritmo de captura, se descarta el frame más antiguo de su cola para priorizar voz reciente y evitar que ese cliente bloquee el envío a los demás. Esta política reduce el retraso acumulado, pero puede producir cortes audibles bajo congestión; la cola no sustituye una prueba en Wi-Fi real.

La salida de audio recibida usa una única instancia de AudioTrack. La creación, las escrituras y el cierre se serializan para impedir escrituras concurrentes o liberar el reproductor mientras otro hilo lo está usando. Si Android informa una escritura parcial, se completa el resto del frame; si devuelve un error, esa salida se libera y puede recrearse con el siguiente paquete. Esto ordena las escrituras, pero todavía no mezcla voces simultáneas: una mezcla multipista requiere frames con marcas temporales y un mezclador dedicado. La lectura TCP no escribe directamente en AudioTrack: deposita cada frame en una cola de reproducción limitada a 25 frames y un hilo dedicado realiza la escritura bloqueante. Si la reproducción se atrasa, se descartan frames antiguos para limitar el retardo; al reiniciar o cerrar la sesión se vacía la cola y se invalida el audio pendiente. Esta separación evita que una escritura lenta detenga la lectura de nuevos paquetes, aunque no sustituye la medición de latencia ni una prueba en dispositivos reales.


Cada sala o intento de conexión recibe un identificador de sesión. Al crear otra sala, reconectar o desconectarse, se invalida la sesión anterior. Los hilos de recepción conservan el socket y el flujo de entrada que les pertenecen, y solo pueden limpiar el estado si todavía son la sesión activa. Así, un intento TCP antiguo no puede cerrar ni poner como desconectada una conexión nueva.

La captura PTT también se libera cuando una conexión cliente se interrumpe o el último participante remoto abandona la sala anfitriona. La interfaz usa un bloque de finalización garantizada para detener el micrófono si Android o Compose cancela el gesto de pulsación.

La versión LAN permite hasta 16 participantes en total dentro de la misma red local y no necesita Internet. La comunicación entre redes distintas o desde otras provincias todavía no está implementada: requiere un servicio de señalización y retransmisión de audio accesible por Internet (por ejemplo, WebRTC con STUN/TURN) y su infraestructura de despliegue. No se debe presentar el modo Internet como disponible hasta desplegar y probar ese servicio. Los grupos y canales múltiples siguen pendientes.

## Identidad visual

El logo/ícono oficial aprobado por el propietario debe conservarse exactamente como fue generado: fondo negro y azul eléctrico, radios laterales, micrófono central, texto “Nextel App” y franja roja “Push-to-Talk”. No redibujarlo ni modificar colores, formas o texto sin autorización explícita.

## Requisitos

- Android Studio reciente
- JDK 17
- Android SDK 35

## Requisitos de red LAN y prueba entre dispositivos

- El teléfono anfitrión y los clientes deben estar conectados a la misma red local y poder comunicarse entre sí por IPv4.
- El anfitrión escucha conexiones **TCP en el puerto 8988**. El router debe permitir tráfico entre clientes de la LAN; las redes de invitados con aislamiento de dispositivos (AP/client isolation) suelen impedir la conexión.
- Ingresá en el cliente la dirección IPv4 local que muestra el anfitrión. Si el teléfono no obtiene una IP Wi-Fi, primero conectalo a la red.
- No se necesita Internet ni abrir/reenviar el puerto 8988 hacia Internet. No se recomienda exponer este prototipo LAN a redes públicas.
- El audio se captura como PCM mono a 16 kHz, 16 bits, en bloques de 20 ms (640 bytes) antes de enviarse por TCP. El tamaño de bloque reduce el tiempo de acumulación en cada lectura frente a bloques de 2048 bytes; no garantiza por sí solo una latencia extremo a extremo de 20 ms. La latencia real depende del búfer de AudioTrack, los dispositivos y la red Wi-Fi.
- Las lecturas parciales de `AudioRecord` se acumulan hasta completar frames de 640 bytes; así los límites de paquetes conservan 20 ms de PCM incluso si Android devuelve fragmentos más pequeños. Al finalizar una pulsación se descarta únicamente el fragmento incompleto, de menos de 20 ms.
- VPN, redes de invitados, aislamiento entre clientes o reglas del router pueden impedir que los teléfonos se vean aunque ambos muestren conexión Wi-Fi.

### Lista de comprobación manual (pendiente de ejecutar)

1. Conectar dos teléfonos a la misma Wi-Fi y anotar modelo, versión de Android y dirección IP local.
2. En el teléfono A, tocar **Crear sala** y confirmar que aparece la IP local y el estado de sala creada.
3. En el teléfono B, ingresar la IP de A y tocar **Conectar a una sala**.
4. Conceder el permiso de micrófono cuando Android lo solicite.
5. Mantener pulsado PTT en A y comprobar que B recibe el audio; soltar y repetir en sentido B → A.
6. Repetir con la pantalla bloqueada y después de volver a primer plano para revisar el servicio y la liberación del micrófono.
7. Desconectar B, volver a unirlo y comprobar que no quedan sesiones o transmisiones antiguas activas.
8. Registrar latencia percibida, cortes, distancia al router y si la red usa aislamiento de clientes.

Esta lista describe pruebas que deben realizarse con teléfonos físicos; una compilación exitosa y pruebas unitarias no demuestran por sí solas que el audio funcione entre dispositivos.
