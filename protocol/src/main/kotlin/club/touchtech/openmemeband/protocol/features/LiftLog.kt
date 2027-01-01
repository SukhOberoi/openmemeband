package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.mifitness.Json

/**
 * LiftLog's current workout, as its `WORKOUT_STATE` broadcast carries it (state JSON version 1).
 * The workout's contents are only passed on to the band app, never interpreted here beyond
 * splitting them into band-app messages.
 */
public sealed interface LiftLogState {
    /** No workout is open. */
    public data object Idle : LiftLogState

    /**
     * A workout is open. [header] holds the state's `name`, `next` and `rest`; [exercises] each
     * exercise object as LiftLog sent it, in session order.
     */
    public data class Active(val id: String, val header: Map<String, Any?>, val exercises: List<Map<String, Any?>>) : LiftLogState

    public companion object {
        public const val VERSION: Int = 1

        /** Null when [json] isn't a readable version 1 state. */
        public fun parse(json: String): LiftLogState? {
            val o = Json.obj(json) ?: return null
            if ((o["v"] as? Number)?.toInt() != VERSION) return null
            if (o["active"] != true) return Idle
            val id = o["id"] as? String ?: return null
            val ex = (o["ex"] as? List<*>).orEmpty().map {
                @Suppress("UNCHECKED_CAST")
                it as? Map<String, Any?> ?: return null
            }
            val header = linkedMapOf("name" to o["name"], "next" to o["next"], "rest" to o["rest"])
            return Active(id, header, ex)
        }
    }
}

/**
 * One phone -> band message for the LiftLog band app. [key] names what it describes (`w`, `x3`,
 * `none`), so a newer message of the same key replaces an older one. [count] is a header's
 * exercise count and [index] an exercise message's index.
 */
public data class LiftLogMessage(val key: String, val json: String, val count: Int? = null, val index: Int? = null)

/** Splits LiftLog's state into band-app messages (bandapp/README.md): a `w` header, then one `x` per exercise. */
public object LiftLogBand {
    public const val WHY_IDLE: String = "idle"
    public const val WHY_PERMISSION: String = "perm"
    public const val WHY_NO_APP: String = "app"

    /** The workout just finished. */
    public const val END: String = """{"t":"end"}"""

    /** The band app's commands that go to LiftLog unchanged. */
    public val COMMANDS: Set<String> = setOf("tap", "reps", "weight")

    /** `w` then every `x`. */
    public fun messages(state: LiftLogState.Active): List<LiftLogMessage> =
        listOf(header(state)) + state.exercises.indices.map { exercise(state, it) }

    public fun header(state: LiftLogState.Active): LiftLogMessage {
        val m = linkedMapOf<String, Any?>("t" to "w", "id" to state.id)
        m.putAll(state.header)
        m["c"] = state.exercises.size
        return LiftLogMessage("w", write(m), count = state.exercises.size)
    }

    public fun exercise(state: LiftLogState.Active, i: Int): LiftLogMessage {
        val m = linkedMapOf<String, Any?>("t" to "x", "i" to i)
        state.exercises[i].forEach { (k, v) -> if (k != "t" && k != "i") m[k] = v }
        return LiftLogMessage("x$i", write(m), index = i)
    }

    public fun none(why: String): LiftLogMessage = LiftLogMessage("none", write(linkedMapOf("t" to "none", "why" to why)))

    /** The JSON text of maps, lists, strings, numbers, booleans and nulls, as [Json] reads them. */
    public fun write(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(b: StringBuilder, v: Any?) {
        when (v) {
            null -> b.append("null")
            is String -> quote(b, v)
            is Boolean -> b.append(v)
            is Double, is Float -> {
                val d = (v as Number).toDouble()
                when {
                    d.isNaN() || d.isInfinite() -> b.append("null")
                    d == Math.rint(d) && kotlin.math.abs(d) < MAX_EXACT -> b.append(d.toLong())
                    else -> b.append(d)
                }
            }
            is Number -> b.append(v.toLong())
            is Map<*, *> -> {
                b.append('{')
                v.entries.forEachIndexed { i, (k, value) ->
                    if (i > 0) b.append(',')
                    quote(b, k.toString())
                    b.append(':')
                    write(b, value)
                }
                b.append('}')
            }
            is List<*> -> {
                b.append('[')
                v.forEachIndexed { i, value ->
                    if (i > 0) b.append(',')
                    write(b, value)
                }
                b.append(']')
            }
            else -> quote(b, v.toString())
        }
    }

    private fun quote(b: StringBuilder, s: String) {
        b.append('"')
        s.forEach { c ->
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c == '\n' -> b.append("\\n")
                c < ' ' -> b.append("\\u%04x".format(c.code))
                else -> b.append(c)
            }
        }
        b.append('"')
    }

    /** 2^53: doubles below it that are whole numbers are exact longs (epoch milliseconds are). */
    private const val MAX_EXACT = 9_007_199_254_740_992.0
}

/** When a LiftLog state should open the band app by itself. */
public object LiftLogAutoOpen {
    /** States this soon after we asked LiftLog to `sync` are its answer, not a workout starting. */
    public const val SYNC_ANSWER_MS: Long = 5_000L

    /**
     * True when [next] is a workout that just started: [before] (null when unknown, as after a
     * restart) wasn't that workout, it isn't the one last opened ([lastOpenedId], kept across
     * restarts), and it isn't the answer to a `sync` sent at [lastSyncAt] (a band app's hello or a
     * permission grant), where nothing started.
     */
    public fun shouldOpen(before: LiftLogState?, next: LiftLogState, lastOpenedId: String?, lastSyncAt: Long?, now: Long): Boolean {
        if (next !is LiftLogState.Active) return false
        if ((before as? LiftLogState.Active)?.id == next.id) return false
        if (next.id == lastOpenedId) return false
        return lastSyncAt == null || now - lastSyncAt !in 0 until SYNC_ANSWER_MS
    }
}

/**
 * Tells a band app's new launch from the hellos it repeats until it's welcomed. Each launch sends
 * its own random `l` (bandapp/shared/link.js): a new `l` is always a new launch, the same `l` again
 * within [REPEAT_MS] is a repeat. Older apps send no `l`; then any hello within [REPEAT_MS] of the
 * last counted one is a repeat. Not thread-safe; the caller holds a lock.
 */
public class HelloDebounce {
    private var lastLaunch: String? = null
    private var lastAt: Long? = null

    /** True when this hello starts a launch the phone should answer with its whole state. */
    public fun isNewLaunch(launch: String?, now: Long): Boolean {
        val last = lastAt
        val repeat = last != null && now - last in 0 until REPEAT_MS && (launch == null || launch == lastLaunch)
        if (repeat) return false
        lastLaunch = launch
        lastAt = now
        return true
    }

    /** The band disconnected: the next hello is a new launch whatever it says. */
    public fun reset() {
        lastLaunch = null
        lastAt = null
    }

    public companion object {
        public const val REPEAT_MS: Long = 1_500L
    }
}

/**
 * What the phone has sent the LiftLog band app since its last `hello`, so only messages whose
 * content changed go again. Not thread-safe; the caller holds a lock.
 */
public class LiftLogBandDiff {
    private val sent = HashMap<String, String>()

    /** The band app said hello: it has nothing. */
    public fun reset() {
        sent.clear()
    }

    /** Those of [messages] the band app doesn't have yet, in order. */
    public fun changed(messages: List<LiftLogMessage>): List<LiftLogMessage> = messages.filter { sent[it.key] != it.json }

    /**
     * [message] reached the band app. A `none` replaces the whole workout; a header ends `none`
     * and drops exercises past its count, which the band app drops too.
     */
    public fun sent(message: LiftLogMessage) {
        when {
            message.key == "none" -> sent.clear()
            message.count != null -> {
                sent.remove("none")
                sent.keys.removeAll { it.startsWith("x") && (it.removePrefix("x").toIntOrNull() ?: -1) >= message.count }
            }
        }
        sent[message.key] = message.json
    }
}
