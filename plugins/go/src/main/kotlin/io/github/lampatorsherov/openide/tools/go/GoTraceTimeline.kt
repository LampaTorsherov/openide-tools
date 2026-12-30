package io.github.lampatorsherov.openide.tools.go

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.format.DateTimeParseException

// Keep adjacent ticks distinct when a long recording is zoomed to microseconds.
internal fun goTraceRulerText(ns: Long, tickNanos: Long): String {
    val (unit, scale) = when {
        ns >= 1_000_000_000 -> "s" to 9
        ns >= 1_000_000 -> "ms" to 6
        ns >= 1000 -> "µs" to 3
        else -> return "$ns ns"
    }
    val precision = when {
        tickNanos >= 1_000_000 -> 3
        tickNanos >= 1000 -> 6
        else -> 9
    }
    return BigDecimal.valueOf(ns, scale).setScale(minOf(scale, precision), RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString() + " $unit"
}

internal enum class GoTraceTrack { STW, GC, Range, Task, Region, Processor, Goroutine }

internal class GoTraceSpan(
    val event: GoTraceEvent,
    val start: Long,
    val state: String,
    val title: String,
    val goroutine: Long?,
    val knownStart: Boolean
) {
    // Compare potentially deep stacks on the indexing worker. Preserve both originals.
    val distinctEventStack = event.stack.takeUnless { it == event.transitionStack }.orEmpty()
    var end: Long? = null
        private set
    val duration: Long? get() = if (knownStart) end?.minus(start) else null
    fun finish(at: Long) {
        require(at >= start && end == null)
        end = at
    }
}

internal class GoTraceRow(val label: String, val spans: List<GoTraceSpan>) {
    // Each row contains disjoint spans in SDK order, including zero-width markers.
    fun firstVisible(time: Long): Int {
        var low = 0
        var high = spans.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if ((spans[mid].end ?: Long.MAX_VALUE) < time) low = mid + 1 else high = mid
        }
        return low
    }
}

/** Selection is in SDK event order, independent of pixel rounding and zoom. */
internal class GoTraceCursor(private val rows: List<GoTraceRow>) {
    var row = -1
        private set
    var index = -1
        private set
    private var time = 0L
    private var anchor: GoTraceSpan? = null
    val span get() = rows.getOrNull(row)?.spans?.getOrNull(index)

    fun pick(lane: Int, event: Int) {
        row = lane
        index = event
        time = rows[lane].spans[event].start
        anchor = null
    }

    fun clearRange() { anchor = null }

    fun horizontal(step: Int, extend: Boolean): LongRange? {
        if (rows.isEmpty()) return null
        val origin = if (extend) anchor ?: span else null
        val lane = maxOf(0, row)
        pick(lane, (index + step).coerceIn(0, rows[lane].spans.lastIndex))
        if (!extend) return null
        val current = requireNotNull(span)
        val first = origin ?: current
        anchor = first
        val left = minOf(first.start, current.start)
        // An unfinished event contributes its start, never an invented duration.
        val right = maxOf(first.end ?: first.start, current.end ?: current.start)
        return (left..right).takeIf { right > left }
    }

    fun vertical(step: Int) {
        if (rows.isEmpty()) return
        if (row < 0) return pick(0, 0)
        anchor = null
        val lane = row + step
        if (lane !in rows.indices) return
        // Preserve the original time over successive lane changes, even across gaps.
        row = lane
        val spans = rows[lane].spans
        val i = rows[lane].firstVisible(time)
        index = when {
            i == spans.size -> spans.lastIndex
            spans[i].end == time && spans.getOrNull(i + 1)?.start == time -> i + 1
            i == 0 || spans[i].start <= time -> i
            time - requireNotNull(spans[i - 1].end) <= spans[i].start - time -> i - 1
            else -> i
        }
    }
}

internal class GoTraceTimeline(val length: Long, val rows: List<GoTraceRow>, val recordedMillis: Long) {
    fun filter(goroutine: Long?, state: String?, check: () -> Unit = {}): List<GoTraceRow> {
        if (goroutine == null && state == null) return rows
        var count = 0
        return rows.mapNotNull { row ->
            val spans = row.spans.filter {
                if (++count % 512 == 1) check()
                (goroutine == null || it.goroutine == goroutine) && (state == null || it.state == state)
            }
            if (spans.isEmpty()) null else GoTraceRow(row.label, spans)
        }
    }

    companion object {
        private val transition = Regex("""(GoID|ProcID)=(\d+) ([A-Za-z]+)->([A-Za-z]+) Reason=""")
        private val goStates = setOf("Undetermined", "NotExist", "Running", "Runnable", "Waiting", "Syscall")
        private val procStates = setOf("Undetermined", "NotExist", "Running", "Idle")
        private data class Lane(val type: GoTraceTrack, val id: String, val depth: Int = 0) {
            fun label() = when (type) {
                GoTraceTrack.Processor -> "P$id"
                GoTraceTrack.Goroutine -> "G$id"
                GoTraceTrack.Region -> "Region G$id" + if (depth > 0) " · " + (depth + 1) else ""
                else -> "$type $id".trimEnd()
            }
        }

        fun build(events: List<GoTraceEvent>, check: () -> Unit = {}): GoTraceTimeline {
            check()
            val first = events.first()
            val length = events.last().time - first.time
            require(length >= 0)
            val recorded = traceRecordedMillis(first)
            val rows = linkedMapOf<Lane, MutableList<GoTraceSpan>>()
            val regions = hashMapOf<Long, ArrayDeque<Pair<String, GoTraceSpan>>>()
            val ranges = hashMapOf<Pair<String, String>, GoTraceSpan>()
            var count = 0
            fun checkpoint() { if (count++ % 512 == 0) check() }
            for (event in events) {
                checkpoint()
                val at = event.time - first.time
                val actor = event.goroutine.takeIf { it >= 0 }
                fun add(lane: Lane, state: String, title: String, g: Long?, known: Boolean): GoTraceSpan {
                    val items = rows.getOrPut(lane) { ArrayList() }
                    require(items.isEmpty() || (items.last().end ?: Long.MAX_VALUE) <= at)
                    return GoTraceSpan(event, at, state, title, g, known).also { items.add(it) }
                }
                when (event.kind) {
                    "StateTransition" -> {
                        val (resource, id, old, next) = requireNotNull(transition.matchAt(event.details, 0)).destructured
                        val go = resource == "GoID"
                        val states = if (go) goStates else procStates
                        require(old in states && next in states && next != "Undetermined")
                        val lane = Lane(if (go) GoTraceTrack.Goroutine else GoTraceTrack.Processor, id)
                        // G= is the initiator. On wakeup the target GoID is often different.
                        val target = if (go) id.toLong() else null
                        val previous = rows[lane]?.lastOrNull()
                        if (previous != null && previous.end == null) {
                            require(previous.state == old)
                            previous.finish(at)
                        }
                        if (next != "NotExist") {
                            val reason = event.strings.single()
                            add(lane, next, if (reason.isEmpty()) next else "$next · $reason", target, old != "Undetermined")
                        }
                    }
                    "TaskBegin", "TaskEnd" -> {
                        val lane = Lane(GoTraceTrack.Task, event.details.substringAfter("ID=").substringBefore(' '))
                        val opening = event.kind == "TaskBegin"
                        val span = rows[lane]?.lastOrNull()?.takeIf { it.end == null }
                        if (opening || span == null) {
                            val item = add(lane, "Task", event.strings.single().ifEmpty { "Task" }, actor, opening)
                            if (!opening) item.finish(at)
                        } else span.finish(at)
                    }
                    "RegionBegin", "RegionEnd" -> {
                        val g = requireNotNull(actor)
                        val stack = regions.getOrPut(g) { ArrayDeque() }
                        val key = event.details.substringAfter("Task=").substringBefore(' ')
                        val name = event.strings.single()
                        val opening = event.kind == "RegionBegin"
                        if (opening || stack.isEmpty()) {
                            val item = add(Lane(GoTraceTrack.Region, g.toString(), stack.size),
                                "Region", name.ifEmpty { "Region" }, g, opening)
                            if (opening) stack.addLast(key to item) else item.finish(at)
                        } else {
                            val (task, span) = stack.removeLast()
                            require(key == task && name == span.event.strings.single())
                            span.finish(at)
                        }
                    }
                    "RangeBegin", "RangeActive", "RangeEnd" -> {
                        val name = event.strings.single()
                        val scope = event.details.substringAfterLast(" Scope=").substringBefore(' ')
                        val key = name to scope
                        if (event.kind == "RangeActive" && key in ranges) continue
                        if (event.kind == "RangeEnd") {
                            val span = ranges.remove(key)
                            if (span != null) {
                                span.finish(at)
                                continue
                            }
                        }
                        val type = when {
                            name.startsWith("stop-the-world") -> GoTraceTrack.STW
                            name.startsWith("GC ") -> GoTraceTrack.GC
                            else -> GoTraceTrack.Range
                        }
                        val id = when {
                            type == GoTraceTrack.STW || scope == "None" -> ""
                            scope.startsWith("Proc(") -> "P" + scope.substringAfter('(').removeSuffix(")")
                            scope.startsWith("Goroutine(") -> "G" + scope.substringAfter('(').removeSuffix(")")
                            else -> scope
                        }
                        val lane = Lane(type, id)
                        val item = add(lane, type.name, name, if (id.startsWith("G")) id.drop(1).toLongOrNull() else null,
                            event.kind == "RangeBegin")
                        if (event.kind == "RangeEnd") item.finish(at) else ranges[key] = item
                    }
                }
            }
            val order = compareBy<Lane>({ it.type }, { it.id.length }, { it.id }, { it.depth })
            val sorted = rows.keys.sortedWith { a, b -> checkpoint(); order.compare(a, b) }.map {
                checkpoint()
                GoTraceRow(it.label(), rows.getValue(it))
            }
            check()
            return GoTraceTimeline(length, sorted, recorded)
        }
    }
}

internal fun traceRecordedMillis(first: GoTraceEvent): Long {
    val wall = first.details.substringAfter(" Wall=", "")
    return try { Instant.parse(wall).toEpochMilli() }
        catch (_: DateTimeParseException) { 0L }
        catch (_: ArithmeticException) { 0L }
}
