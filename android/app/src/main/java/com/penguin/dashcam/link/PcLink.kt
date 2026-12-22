package com.penguin.dashcam.link

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Answers the PC. Calls come from the link's own thread. */
interface PcListener {
    /** Returns the first message of a connection, which introduces this phone. */
    fun introduce(): Message

    /** Handles a message, and returns the reply when the PC asked for one. */
    fun onMessage(message: Message): Message?

    /** Tells that the connection was made or lost. */
    fun onLink(isConnected: Boolean)
}

/**
 * Keeps one connection from this phone to the paired PC, and to nothing else.
 *
 * The phone always calls the PC, so it has no open port. It tries again when a network appears, and now and then in between.
 */
class PcLink(private val context: Context, private val listener: PcListener) {
    private val tag = "PcLink"
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private val wake = Semaphore(0)
    private val waiting = ConcurrentHashMap<Int, ArrayBlockingQueue<Message>>()
    private val lastId = AtomicInteger()
    private var worker: Thread? = null
    @Volatile private var isRunning = false
    @Volatile private var channel: SecureChannel? = null
    @Volatile private var socket: Socket? = null

    val isConnected get() = channel != null

    /** True on mobile data and other networks where large copies should wait. */
    val isMetered get() = network.isActiveNetworkMetered

    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(available: Network) = wake.release()
    }

    // region control
    /** Starts connecting, if a PC is paired. */
    fun start() {
        if (isRunning || Pairing.load(context) == null) return
        isRunning = true
        network.registerDefaultNetworkCallback(watcher)
        worker = thread(name = "pc-link") { run() }
    }

    /** Ends the connection and stops trying. */
    fun stop() {
        if (!isRunning) return
        isRunning = false
        network.unregisterNetworkCallback(watcher)
        close()
        wake.release()
        worker = null
    }

    private fun close() {
        try {
            socket?.close()
        } catch (e: IOException) {
            Log.e(tag, "close: " + e.message)
        }
    }
    // endregion control

    // region messages
    /** Sends a message. Returns false when there is no connection. */
    fun send(message: Message): Boolean {
        val current = channel ?: return false
        return try {
            current.send(message)
            true
        } catch (e: IOException) {
            Log.e(tag, "send: " + e.message)
            close()
            false
        }
    }

    /** Asks the PC something and waits for the reply; null when there is none. Not for the main thread. */
    fun ask(head: JSONObject): Message? {
        val id = lastId.incrementAndGet()
        val slot = ArrayBlockingQueue<Message>(1)
        waiting[id] = slot
        try {
            if (!send(Message(head.put("id", id)))) return null
            return slot.poll(ANSWER_MS, TimeUnit.MILLISECONDS)
        } finally {
            waiting.remove(id)
        }
    }
    // endregion messages

    // region connection
    private fun run() {
        var pauseMs = SHORTEST_PAUSE_MS
        while (isRunning) {
            val pairing = Pairing.load(context) ?: break
            val opened = if (network.activeNetwork == null) null else connect(pairing)
            if (opened != null) {
                pauseMs = SHORTEST_PAUSE_MS
                talk(opened, pairing)
            } else {
                pauseMs = minOf(pauseMs * 2, LONGEST_PAUSE_MS)
            }
            wake.drainPermits()
            if (isRunning && wake.tryAcquire(pauseMs, TimeUnit.MILLISECONDS)) pauseMs = SHORTEST_PAUSE_MS
        }
    }

    private fun connect(pairing: Pairing): Socket? {
        for (host in pairing.hosts) {
            open(host, pairing.port)?.let { return it }
        }
        val found = PcFinder.find(pairing) ?: return null
        return if (Pairing.usable(listOf(found)).isEmpty()) null else open(found, pairing.port)
    }

    private fun open(host: String, port: Int): Socket? {
        val created = Socket()
        return try {
            created.connect(InetSocketAddress(host, port), CONNECT_MS)
            created.soTimeout = SILENCE_MS
            created.tcpNoDelay = true
            created
        } catch (_: IOException) {
            created.close()
            null
        }
    }

    private fun talk(opened: Socket, pairing: Pairing) {
        socket = opened
        var isKnown = false
        try {
            val created = SecureChannel(opened.getInputStream(), opened.getOutputStream(), pairing.secret)
            created.send(listener.introduce())
            handle(created, created.receive())
            channel = created
            isKnown = true
            listener.onLink(true)
            while (isRunning) handle(created, created.receive())
        } catch (e: IOException) {
            Log.i(tag, "talk ended: " + e.message)
        } finally {
            channel = null
            close()
            if (isKnown) listener.onLink(false)
        }
    }

    private fun handle(current: SecureChannel, message: Message) {
        val answered = message.head.optInt("re")
        if (answered != 0) {
            waiting[answered]?.offer(message)
            return
        }
        val id = message.head.optInt("id")
        val reply = listener.onMessage(message)
        if (id != 0) current.send(Message((reply?.head ?: JSONObject()).put("re", id), reply?.body ?: ByteArray(0)))
    }
    // endregion connection

    private companion object {
        const val CONNECT_MS = 2500
        const val SILENCE_MS = 45_000
        const val ANSWER_MS = 30_000L
        const val SHORTEST_PAUSE_MS = 5000L
        const val LONGEST_PAUSE_MS = 5 * 60_000L
    }
}
