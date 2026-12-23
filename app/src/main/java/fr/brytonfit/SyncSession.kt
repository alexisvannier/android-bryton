package fr.brytonfit

/**
 * Asks the Rider One for its ride list, then for each ride not saved yet.
 * It only reads: it never deletes a ride nor marks it as received.
 *
 * Not thread-safe: call every method from the same thread.
 */
class SyncSession(private val io: Io) {
    interface Io {
        fun send(command: ByteArray)

        /** Calls [onTimeout] after a delay, replacing the previous timer. */
        fun startTimer()
        fun stopTimer()
        fun isSaved(id: Int): Boolean

        /** [id] is null for a ride requested by another app. Returns false if the ride could not be written. */
        fun save(id: Int?, ride: ByteArray): Boolean

        /** Ride [current] of [total] is being downloaded. Both are 0 when no ride is. */
        fun progress(current: Int, total: Int)
        fun log(message: String)
    }

    private class Request(val command: Int, val seq: Int, val ride: Int?) {
        var accepted = false
    }

    private val decoder = FitTransferDecoder()
    private val pending = ArrayDeque<Int>()
    private val retried = mutableSetOf<Int>()
    private var request: Request? = null
    private var seq = 0
    private var total = 0
    private var failuresInARow = 0

    val busy get() = request != null

    fun start() {
        if (busy) return
        pending.clear()
        retried.clear()
        failuresInARow = 0
        io.log("Lecture de la liste des sorties…")
        ask(Protocol.GET_LIST, null)
    }

    /** Call when the link drops. */
    fun stop() {
        if (busy) io.log("Téléchargement interrompu, il reprendra à la prochaine connexion")
        end()
        decoder.abort()
    }

    fun onTimeout() {
        if (busy) failed("pas de réponse du compteur")
    }

    fun onCommand(packet: ByteArray) {
        val status = Protocol.parseStatus(packet) ?: return
        val r = request
        if (r == null) return
        if (status.command != r.command || status.seq != r.seq || r.accepted) {
            io.log("Bryton Active utilise le compteur en même temps. Force son arrêt, puis appuie sur « Vérifier maintenant »")
            end()
            return
        }
        if (!status.ok) return failed("refus du compteur, code ${status.code}")
        r.accepted = true
        io.startTimer()
        io.send(Protocol.start(r.command, r.seq))
    }

    fun onData(packet: ByteArray) {
        val r = request
        if (r != null) io.startTimer()
        val result = decoder.onPacket(packet)
        if (r?.accepted == true && r.command == Protocol.GET_FILE && result == null && decoder.groupEnds(packet)) {
            io.send(Protocol.next(r.command, r.seq))
        }
        when (result) {
            null -> Unit
            is Transfer.Failed -> if (r?.accepted == true) failed(result.reason) else io.log("ÉCHEC : ${result.reason}")
            is Transfer.Complete -> completed(result, r?.takeIf { it.accepted && it.command == result.command })
        }
    }

    private fun completed(t: Transfer.Complete, r: Request?) {
        if (r == null) {
            if (t.command == Protocol.GET_FILE && t.data.isNotEmpty()) io.save(null, t.data)
            return
        }
        if (r.ride == null) {
            val ids = Protocol.rideIds(t.data)
            pending.addAll(ids.filterNot(io::isSaved))
            total = pending.size
            io.log("${ids.size} sorties sur le compteur, $total à télécharger")
        } else {
            if (t.data.isEmpty()) return failed("fichier vide")
            if (!io.save(r.ride, t.data)) return end() // storage problem: the next rides would fail too
            failuresInARow = 0
        }
        next()
    }

    private fun failed(reason: String) {
        val ride = request?.ride
        io.log("ÉCHEC${if (ride == null) "" else " (sortie $ride)"} : $reason")
        decoder.abort()
        if (ride == null || ++failuresInARow >= MAX_FAILURES) {
            io.log("Arrêt du téléchargement. Appuie sur « Vérifier maintenant » pour réessayer")
            return end()
        }
        if (retried.add(ride)) pending.addLast(ride)
        next()
    }

    private fun next() {
        val ride = pending.removeFirstOrNull()
        if (ride == null) {
            end()
            io.log("Terminé")
            return
        }
        io.progress(total - pending.size, total)
        ask(Protocol.GET_FILE, ride)
    }

    private fun ask(command: Int, ride: Int?) {
        seq = (seq + 1) % 8
        request = Request(command, seq, ride)
        io.startTimer()
        io.send(if (ride == null) Protocol.requestList(seq) else Protocol.requestFile(seq, ride))
    }

    private fun end() {
        request = null
        pending.clear()
        io.stopTimer()
        io.progress(0, 0)
    }

    private companion object {
        const val MAX_FAILURES = 3
    }
}
