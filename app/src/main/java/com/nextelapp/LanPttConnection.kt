package com.nextelapp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sala PTT multipunto por LAN.
 * El anfitrión acepta varios clientes y retransmite paquetes de audio PCM
 * a los demás participantes. No requiere acceso a Internet.
 */
class LanPttConnection(private val onStatus: (String) -> Unit) {
    companion object {
        private const val PORT = 8988
        private const val MAX_PARTICIPANTS = 16
    }

    private class Peer(val socket: Socket) {
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        val writeLock = Any()
        val audioQueue = BoundedAudioFrameQueue(capacity = 25)
        @Volatile var writerThread: Thread? = null
    }

    @Volatile private var socket: Socket? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var clientInput: DataInputStream? = null
    @Volatile private var clientOutput: DataOutputStream? = null
    private val clientWriteLock = Any()
    @Volatile private var clientAudioQueue = BoundedAudioFrameQueue(capacity = 25)
    @Volatile private var clientAudioWriter: Thread? = null
    private val peers = CopyOnWriteArrayList<Peer>()
    private val connected = AtomicBoolean(false)
    @Volatile private var hosting = false
    private val sending = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    private var sendThread: Thread? = null
    private val sessionEpoch = SessionEpoch()
    private val playbackOutput = SerializedAudioOutput(
        createOutput = { createReceiveTrack() },
        writeOutput = { track, bytes, offset, length ->
            track.write(bytes, offset, length, AudioTrack.WRITE_BLOCKING)
        },
        releaseOutput = { track -> releaseReceiveTrack(track) }
    )

    // La lectura TCP solo encola frames; AudioTrack escribe en su propio hilo.
    private val playbackDispatcher = PcmPlaybackDispatcher(
        writeFrame = { frame -> playbackOutput.write(frame) }
    )

    /**
     * Cada sala o intento de conexión recibe un identificador nuevo.
     * Los hilos de una sesión anterior no pueden cambiar el estado de la actual.
     */
    @Synchronized fun host() {
        val token = resetSessionLocked()
        hosting = true
        Thread { runHost(token) }.also {
            it.name = "NextelLanHost"
            it.start()
        }
    }

    private fun runHost(token: Long) {
        var listeningServer: ServerSocket? = null
        try {
            val candidateServer = ServerSocket()
            listeningServer = candidateServer
            synchronized(this) {
                if (!sessionEpoch.isCurrent(token) || !hosting) {
                    candidateServer.close()
                    return
                }
                server = candidateServer
            }

            candidateServer.reuseAddress = true
            candidateServer.bind(InetSocketAddress(PORT))
            if (!isCurrentHost(token)) return

            onStatus("Sala creada · IP local · esperando participantes")
            while (isCurrentHost(token) && !candidateServer.isClosed) {
                val accepted = candidateServer.accept()
                try {
                    accepted.tcpNoDelay = true
                    var roomFull = false
                    val peer = synchronized(this) {
                        when {
                            !isCurrentHost(token) -> null
                            peers.size >= MAX_PARTICIPANTS - 1 -> {
                                roomFull = true
                                null
                            }
                            else -> Peer(accepted).also { peers.add(it) }
                        }
                    }

                    if (peer == null) {
                        try { accepted.close() } catch (_: Exception) { }
                        if (roomFull && isCurrentHost(token)) {
                            onStatus("Sala completa · máximo $MAX_PARTICIPANTS participantes, incluido el anfitrión")
                        }
                        if (!isCurrentHost(token)) break
                        continue
                    }

                    updateHostStatus(token)
                    startPeerWriter(peer, token)
                    Thread { handlePeer(peer, token) }.also {
                        it.name = "NextelPeer-${accepted.inetAddress.hostAddress}"
                        it.start()
                    }
                } catch (e: Exception) {
                    try { accepted.close() } catch (_: Exception) { }
                    if (isCurrentHost(token)) {
                        Log.e("NextelLAN", "No se pudo aceptar participante", e)
                    }
                }
            }
        } catch (e: Exception) {
            if (isCurrentHost(token)) {
                synchronized(this) {
                    if (isCurrentHost(token)) {
                        hosting = false
                        if (server === listeningServer) server = null
                    }
                }
                if (sessionEpoch.isCurrent(token)) {
                    onStatus("No se pudo crear la sala: ${e.localizedMessage ?: "error de red"}")
                }
            }
        } finally {
            synchronized(this) {
                if (sessionEpoch.isCurrent(token) && server === listeningServer) {
                    server = null
                    hosting = false
                }
            }
            try { listeningServer?.close() } catch (_: Exception) { }
        }
    }

    @Synchronized fun connect(ip: String) {
        if (hosting) {
            onStatus("Esta sala está creada en este teléfono. Otro teléfono debe ingresar esta IP.")
            return
        }

        val targetIp = ip.trim()
        if (targetIp.isBlank()) {
            onStatus("Ingresá una IP válida para conectarte.")
            return
        }

        val token = resetSessionLocked()
        onStatus("Conectando a $targetIp…")
        Thread {
            val candidate = Socket()
            try {
                val registered = synchronized(this) {
                    if (!sessionEpoch.isCurrent(token) || hosting) {
                        false
                    } else {
                        // Registrar el socket antes de connect() permite que close()
                        // interrumpa también un intento que todavía está negociando.
                        socket = candidate
                        true
                    }
                }
                if (!registered) return@Thread

                candidate.tcpNoDelay = true
                candidate.connect(InetSocketAddress(targetIp, PORT), 8000)
                val input = DataInputStream(BufferedInputStream(candidate.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(candidate.getOutputStream()))

                val activated = synchronized(this) {
                    if (!sessionEpoch.isCurrent(token) || hosting || socket !== candidate) {
                        false
                    } else {
                        clientInput = input
                        clientOutput = output
                        connected.set(true)
                        true
                    }
                }
                if (!activated) return@Thread

                startClientAudioWriter(token)
                onStatus("Conectado a la sala · audio PTT listo")
                receiveClientPackets(input, token)
            } catch (e: Exception) {
                if (sessionEpoch.isCurrent(token)) {
                    connected.set(false)
                    onStatus("No se pudo conectar: ${e.localizedMessage ?: "revisá la IP y la Wi-Fi"}")
                }
            } finally {
                finishClientSession(candidate, token)
            }
        }.also { it.name = "NextelLanConnect"; it.start() }
    }

    private fun finishClientSession(sessionSocket: Socket, token: Long) {
        try { sessionSocket.close() } catch (_: Exception) { }

        val cleanup = synchronized(this) {
            if (!sessionEpoch.isCurrent(token) || socket !== sessionSocket) {
                false to null
            } else {
                connected.set(false)
                clientAudioQueue.close()
                val writer = clientAudioWriter
                writer?.interrupt()
                clientAudioWriter = null
                socket = null
                clientInput = null
                clientOutput = null
                true to writer
            }
        }

        if (cleanup.first) {
            // The socket is already closed, so a blocked TCP write should unwind.
            // Join outside the connection monitor to avoid blocking room operations.
            try { cleanup.second?.join(400) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            stopTalking()
        }
    }

    private fun handlePeer(peer: Peer, token: Long) {
        try {
            while (isCurrentHost(token) && !peer.socket.isClosed) {
                val packet = PttPacketProtocol.read(peer.input)
                when (packet.type) {
                    PttPacketProtocol.TYPE_AUDIO -> {
                        playAudio(packet.payload)
                        broadcast(PttPacketProtocol.TYPE_AUDIO, packet.payload, peer, token)
                    }
                    PttPacketProtocol.TYPE_TEXT -> {
                        val message = packet.payload.toString(Charsets.UTF_8)
                        broadcast(PttPacketProtocol.TYPE_TEXT, packet.payload, peer, token)
                        if (isCurrentHost(token)) onStatus("Mensaje LAN de participante: $message")
                    }
                    else -> Log.w("NextelLAN", "Tipo de paquete desconocido: ${packet.type}")
                }
            }
        } catch (_: Exception) {
            // El cierre de socket es la señal normal de salida de un participante.
        } finally {
            val removed = peers.remove(peer)
            // Close the socket first so a writer blocked in TCP output can unwind.
            peer.audioQueue.close()
            try { peer.socket.close() } catch (_: Exception) { }
            val writer = peer.writerThread
            writer?.interrupt()
            if (writer != null && writer !== Thread.currentThread()) {
                try {
                    writer.join(400)
                    if (writer.isAlive) {
                        Log.w("NextelLAN", "El escritor de audio del participante no terminó dentro del plazo")
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            if (removed && isCurrentHost(token)) {
                if (peers.isEmpty()) stopTalking()
                updateHostStatus(token)
            }
        }
    }

    /** La captura solo encola; este hilo independiente realiza las escrituras TCP del cliente. */
    private fun startClientAudioWriter(token: Long) {
        val queue = clientAudioQueue
        Thread {
            try {
                while (sessionEpoch.isCurrent(token) && connected.get() && !queue.isClosed()) {
                    val frame = queue.take() ?: break
                    if (sessionEpoch.isCurrent(token) && connected.get()) {
                        sendClientPacket(PttPacketProtocol.TYPE_AUDIO, frame, token)
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                if (sessionEpoch.isCurrent(token) && connected.get()) {
                    Log.e("NextelLAN", "Error escribiendo audio del cliente", e)
                    onStatus("Se interrumpió el envío de audio")
                    try { socket?.close() } catch (_: Exception) { }
                }
            }
        }.also {
            it.name = "NextelClientAudioWriter"
            clientAudioWriter = it
            it.start()
        }
    }

    private fun receiveClientPackets(input: DataInputStream, token: Long) {
        try {
            while (sessionEpoch.isCurrent(token) && connected.get()) {
                val packet = PttPacketProtocol.read(input)
                when (packet.type) {
                    PttPacketProtocol.TYPE_AUDIO -> playAudio(packet.payload)
                    PttPacketProtocol.TYPE_TEXT -> {
                        if (sessionEpoch.isCurrent(token)) {
                            onStatus("Mensaje LAN: ${packet.payload.toString(Charsets.UTF_8)}")
                        }
                    }
                    else -> Log.w("NextelLAN", "Tipo de paquete desconocido: ${packet.type}")
                }
            }
        } catch (e: Exception) {
            if (sessionEpoch.isCurrent(token) && connected.get()) {
                onStatus("Conexión interrumpida")
            }
        }
    }

    /** Un escritor independiente evita que un cliente TCP lento frene el relay de otros. */
    private fun startPeerWriter(peer: Peer, token: Long) {
        Thread {
            try {
                while (isCurrentHost(token) && !peer.socket.isClosed && !peer.audioQueue.isClosed()) {
                    val frame = peer.audioQueue.take() ?: break
                    synchronized(peer.writeLock) {
                        if (isCurrentHost(token) && !peer.socket.isClosed) {
                            PttPacketProtocol.write(peer.output, PttPacketProtocol.TYPE_AUDIO, frame)
                        }
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                if (isCurrentHost(token)) {
                    Log.w("NextelLAN", "Se cerró la salida de audio de un participante", e)
                }
                try { peer.socket.close() } catch (_: Exception) { }
            }
        }.also {
            it.name = "NextelPeerAudioWriter"
            peer.writerThread = it
            it.start()
        }
    }

    private fun broadcast(
        type: Int,
        payload: ByteArray,
        except: Peer? = null,
        expectedSession: Long? = null
    ) {
        if (expectedSession != null && !sessionEpoch.isCurrent(expectedSession)) return
        peers.forEach { peer ->
            if (peer !== except && (expectedSession == null || sessionEpoch.isCurrent(expectedSession))) {
                if (type == PttPacketProtocol.TYPE_AUDIO) {
                    if (!peer.audioQueue.offer(payload)) {
                        try { peer.socket.close() } catch (_: Exception) { }
                    }
                    return@forEach
                }
                try {
                    synchronized(peer.writeLock) {
                        if (expectedSession != null && !sessionEpoch.isCurrent(expectedSession)) return@synchronized
                        PttPacketProtocol.write(peer.output, type, payload)
                    }
                } catch (_: Exception) {
                    try { peer.socket.close() } catch (_: Exception) { }
                }
            }
        }
    }

    private fun sendClientPacket(type: Int, payload: ByteArray, expectedSession: Long? = null) {
        synchronized(clientWriteLock) {
            if (expectedSession != null && !sessionEpoch.isCurrent(expectedSession)) return
            val out = clientOutput ?: return
            PttPacketProtocol.write(out, type, payload)
        }
    }

    fun sendMessage(message: String) {
        val bytes = message.trim().toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return
        if (hosting) broadcast(PttPacketProtocol.TYPE_TEXT, bytes)
        else if (connected.get()) {
            try { sendClientPacket(PttPacketProtocol.TYPE_TEXT, bytes) }
            catch (_: Exception) { onStatus("No se pudo enviar el mensaje") }
        }
    }

    private fun createReceiveTrack(): AudioTrack {
        val min = AudioTrack.getMinBufferSize(
            PttAudioFormat.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (min <= 0) {
            throw IllegalStateException("El dispositivo no admite reproducción PCM mono a 16 kHz")
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(PttAudioFormat.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("No se pudo inicializar la salida de audio")
        }

        try {
            track.play()
        } catch (e: Exception) {
            track.release()
            throw e
        }
        return track
    }

    private fun releaseReceiveTrack(track: AudioTrack) {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
        } catch (_: Exception) { }
        try { track.release() } catch (_: Exception) { }
    }

    private fun playAudio(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        try {
            if (!playbackDispatcher.offer(bytes)) {
                Log.w("NextelLAN", "No se pudo encolar un frame de reproducción")
            }
        } catch (e: Exception) {
            Log.e("NextelLAN", "Error encolando audio LAN", e)
        }
    }

    @Synchronized fun startTalking(): Boolean {
        if (!isConnected() || !sending.compareAndSet(false, true)) return false
        val sessionToken = sessionEpoch.current()
        // Capturar la cola de esta sesión: un hilo antiguo nunca debe encolar
        // audio en la cola recién creada por una reconexión.
        val transmitQueue = clientAudioQueue
        var createdRecorder: AudioRecord? = null
        return try {
            val min = AudioRecord.getMinBufferSize(
                PttAudioFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) throw IllegalStateException("El dispositivo no admite captura PCM mono a 16 kHz")

            val audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, PttAudioFormat.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min * 2, 8192)
            )
            createdRecorder = audio
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                audio.release()
                sending.set(false)
                return false
            }

            recorder = audio
            audio.startRecording()
            sendThread = Thread {
                val bytes = ByteArray(PttAudioFormat.FRAME_BYTES)
                val assembler = PcmFrameAssembler(PttAudioFormat.FRAME_BYTES)
                try {
                    while (sending.get() && sessionEpoch.isCurrent(sessionToken) && isConnected()) {
                        val count = audio.read(bytes, 0, bytes.size)
                        when {
                            count > 0 -> {
                                if (!sending.get() || !sessionEpoch.isCurrent(sessionToken)) break
                                assembler.append(bytes, count) { packet ->
                                    if (sending.get() && sessionEpoch.isCurrent(sessionToken)) {
                                        if (hosting) {
                                            broadcast(PttPacketProtocol.TYPE_AUDIO, packet, expectedSession = sessionToken)
                                        } else {
                                            if (!transmitQueue.offer(packet)) {
                                                Log.w("NextelLAN", "Se descartó un frame: cola de transmisión cerrada")
                                            }
                                        }
                                    }
                                }
                            }
                            count == 0 -> Unit
                            else -> throw IllegalStateException("AudioRecord.read devolvió $count")
                        }
                    }
                } catch (e: Exception) {
                    // AudioRecord.stop() may unblock read() with an error code.
                    // A user-requested PTT release is normal and must not be
                    // reported as a microphone or network failure.
                    if (sending.get() && sessionEpoch.isCurrent(sessionToken)) {
                        sending.set(false)
                        Log.e("NextelLAN", "Error enviando audio", e)
                        onStatus("Se perdió la conexión de audio")
                    }
                }
            }.also { it.name = "NextelAudioSend"; it.start() }
            true
        } catch (e: SecurityException) {
            sending.set(false)
            releaseFailedRecorder(createdRecorder)
            onStatus("Falta permiso de micrófono")
            false
        } catch (e: Exception) {
            sending.set(false)
            releaseFailedRecorder(createdRecorder)
            onStatus("Error de micrófono: ${e.localizedMessage}")
            false
        }
    }

    private fun releaseFailedRecorder(audio: AudioRecord?) {
        if (audio == null) return
        try { audio.stop() } catch (_: Exception) { }
        try { audio.release() } catch (_: Exception) { }
        if (recorder === audio) recorder = null
    }

    @Synchronized fun stopTalking() {
        sending.set(false)
        val activeRecorder = recorder
        try { activeRecorder?.stop() } catch (_: Exception) { }
        val activeThread = sendThread
        if (activeThread != null && activeThread !== Thread.currentThread()) {
            try { activeThread.join(400) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        sendThread = null
        try { activeRecorder?.release() } catch (_: Exception) { }
        if (recorder === activeRecorder) recorder = null
    }

    @Synchronized private fun updateHostStatus(token: Long) {
        if (isCurrentHost(token)) {
            onStatus("Sala activa · ${peers.size + 1}/$MAX_PARTICIPANTS participantes (incluido el anfitrión)")
        }
    }

    private fun isCurrentHost(token: Long): Boolean =
        sessionEpoch.isCurrent(token) && hosting

    fun participantCount(): Int = if (hosting) peers.size + 1 else if (connected.get()) 1 else 0

    fun isConnected(): Boolean = if (hosting) peers.isNotEmpty() else connected.get()

    private fun resetSessionLocked(): Long {
        val token = sessionEpoch.advance()
        connected.set(false)
        hosting = false
        stopTalking()
        try { socket?.close() } catch (_: Exception) { }
        try { server?.close() } catch (_: Exception) { }
        // Close every peer socket before waiting: this unblocks writers stuck in TCP output.
        // The writer does not acquire the connection monitor, so the bounded join is safe here.
        peers.forEach { peer ->
            try { peer.socket.close() } catch (_: Exception) { }
            peer.audioQueue.close()
            val writer = peer.writerThread
            writer?.interrupt()
            if (writer != null && writer !== Thread.currentThread()) {
                try {
                    writer.join(400)
                    if (writer.isAlive) {
                        Log.w("NextelLAN", "El escritor de audio siguió activo tras cerrar la sala")
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        peers.clear()
        clientAudioQueue.close()
        clientAudioWriter?.interrupt()
        clientAudioWriter = null
        clientAudioQueue = BoundedAudioFrameQueue(capacity = 25)
        socket = null
        server = null
        clientInput = null
        clientOutput = null
        playbackDispatcher.clear()
        playbackOutput.reset()
        return token
    }

    @Synchronized fun close() {
        resetSessionLocked()
        playbackDispatcher.close()
    }
}
