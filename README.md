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

Cada sala o intento de conexión recibe un identificador de sesión. Al crear otra sala, reconectar o desconectarse, se invalida la sesión anterior. Los hilos de recepción conservan el socket y el flujo de entrada que les pertenecen, y solo pueden limpiar el estado si todavía son la sesión activa. Así, un intento TCP antiguo no puede cerrar ni poner como desconectada una conexión nueva.

La captura PTT también se libera cuando una conexión cliente se interrumpe o el último participante remoto abandona la sala anfitriona. La interfaz usa un bloque de finalización garantizada para detener el micrófono si Android o Compose cancela el gesto de pulsación.

La versión LAN permite hasta 16 participantes en total dentro de la misma red local y no necesita Internet. La comunicación entre redes distintas o desde otras provincias todavía no está implementada: requiere un servicio de señalización y retransmisión de audio accesible por Internet (por ejemplo, WebRTC con STUN/TURN) y su infraestructura de despliegue. No se debe presentar el modo Internet como disponible hasta desplegar y probar ese servicio. Los grupos y canales múltiples siguen pendientes.

## Identidad visual

El logo/ícono oficial aprobado por el propietario debe conservarse exactamente como fue generado: fondo negro y azul eléctrico, radios laterales, micrófono central, texto “Nextel App” y franja roja “Push-to-Talk”. No redibujarlo ni modificar colores, formas o texto sin autorización explícita.

## Requisitos

- Android Studio reciente
- JDK 17
- Android SDK 35
