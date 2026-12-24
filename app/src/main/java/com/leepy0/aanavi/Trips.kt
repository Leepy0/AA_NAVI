package com.leepy0.aanavi

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** 주행 기록 파일의 한 줄. 일어난 일을 그대로 쌓아 두고, 주행과 추천은 읽을 때 계산한다. */
sealed interface Event {
    val at: Long
}

/** Android Auto 연결 */
data class Connect(override val at: Long, val loc: LatLng? = null) : Event

/** 연결 해제. [exact]가 false면 앱이 꺼져 있다가 나중에 알게 된 것이라 실제로 끝난 시각을 모른다. */
data class Disconnect(override val at: Long, val loc: LatLng? = null, val exact: Boolean = true) : Event

/** 연결이나 해제 직후 뒤늦게 잡힌 위치 */
data class Fix(override val at: Long, val loc: LatLng) : Event

/** 팝업에 띄운 추천 (순위대로) */
data class Shown(override val at: Long, val keys: List<String>) : Event

/** 고른 목적지. [rank]는 팝업에서의 순위, 목록이나 휴대폰에서 골랐으면 0 */
data class Pick(override val at: Long, val key: String, val rank: Int = 0) : Event

object EventCodec {
    fun encode(e: Event): String = when (e) {
        is Connect -> "C\t${e.at}${loc(e.loc)}"
        is Disconnect -> "${if (e.exact) "D" else "X"}\t${e.at}${loc(e.loc)}"
        is Fix -> "L\t${e.at}${loc(e.loc)}"
        is Shown -> "S\t${e.at}\t${e.keys.joinToString("\t")}"
        is Pick -> "P\t${e.at}\t${e.rank}\t${e.key}"
    }

    fun encode(list: List<Event>) = list.joinToString("\n") { encode(it) }

    /** 읽을 수 없는 줄은 건너뛴다. */
    fun decode(text: String): List<Event> = text.lines().mapNotNull { line ->
        val f = line.split("\t")
        val at = f.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        val loc = f.getOrNull(2)?.toDoubleOrNull()?.let { lat -> f.getOrNull(3)?.toDoubleOrNull()?.let { LatLng(lat, it) } }
        when (f[0]) {
            "C" -> Connect(at, loc)
            "D" -> Disconnect(at, loc)
            "X" -> Disconnect(at, loc, exact = false)
            "L" -> loc?.let { Fix(at, it) }
            "S" -> Shown(at, f.drop(2).filter { it.isNotEmpty() })
            "P" -> f.getOrNull(3)?.let { Pick(at, it, f[2].toIntOrNull() ?: 0) }
            else -> null
        }
    }

    /** 장소의 위치를 고치면 그 장소를 가리키던 추천과 선택 기록도 새 위치로 옮긴다. */
    fun moveKey(events: List<Event>, from: String, to: String): List<Event> = events.map { e ->
        when {
            e is Pick && e.key == from -> e.copy(key = to)
            e is Shown && from in e.keys -> e.copy(keys = e.keys.map { if (it == from) to else it })
            else -> e
        }
    }

    /** 0.1.4까지의 안내 기록. 한 줄이 "시각, 장소"다. */
    fun legacyVisits(text: String): List<Event> = text.lines().mapNotNull { line ->
        val f = line.split("\t", limit = 2)
        val at = f[0].toLongOrNull()
        val key = f.getOrNull(1)
        if (at == null || key == null) null else Pick(at, key)
    }

    private fun loc(l: LatLng?) = if (l == null) "" else "\t${l.lat}\t${l.lng}"
}

/**
 * 연결부터 해제까지의 주행 한 번.
 * @param end 끝난 시각. 아직 달리는 중이거나 끝난 때를 모르면 null
 * @param origin 출발 때 잡힌 위치
 * @param endLoc 도착 때 잡힌 위치
 * @param last 이 주행에서 마지막으로 기록된 일의 시각
 * @param connected false면 차에 연결되지 않은 채 휴대폰에서 목적지만 고른 것
 */
data class Trip(
    val start: Long,
    val end: Long? = null,
    val origin: LatLng? = null,
    val endLoc: LatLng? = null,
    val shown: List<String> = emptyList(),
    val picked: String? = null,
    val pickedRank: Int? = null,
    val pickedAt: Long? = null,
    val last: Long = start,
    val connected: Boolean = true,
    val open: Boolean = false,
) {
    /** 주차장에서 잠깐 연결했다 끊은 것은 주행으로 치지 않는다. */
    val drove: Boolean
        get() = (end == null || end - start >= Trips.MIN_DRIVE_MS) &&
            (origin == null || endLoc == null || meters(origin, endLoc) >= Trips.MIN_DRIVE_METERS)

    fun isOpenAt(now: Long) = open && now - last <= if (connected) Trips.LOST_MS else Trips.STALE_MS
}

/** 추천이 배우는 단위: 언제, 어디서 출발해, 어디로 갔는가 */
data class Leg(val at: Long, val dest: String, val origin: LatLng?, val minutes: Double?, val trip: Int) {
    fun time(zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(at).atZone(zone)
}

/**
 * 기록에서 뽑아낸 사실들.
 * @param carAt 마지막 주행 뒤 차가 있을 곳. 모르면 null
 * @param carAtKey 그곳이 저장한 장소면 그 키
 * @param arrived 마지막 주행에서 고른 곳에 도착했는지. 알 수 없으면 null
 */
class History(val legs: List<Leg>, val carAt: LatLng?, val carAtKey: String?, val arrived: Boolean?)

data class HitRate(val drives: Int, val top1: Int, val top3: Int)

object Trips {
    /** 끊긴 뒤 이 안에 다시 연결되면 같은 주행으로 잇는다. */
    const val MERGE_MS = 5 * 60_000L

    /** 휴대폰에서만 고른 기록은 이 시간이 지나면 다음 기록과 잇지 않는다. */
    const val STALE_MS = 30 * 60_000L

    /** 해제 기록 없이 이만큼 지나면 그 주행은 끝난 것으로 본다. */
    const val LOST_MS = 12 * 3_600_000L
    const val MIN_DRIVE_MS = 3 * 60_000L
    const val MIN_DRIVE_METERS = 500.0

    /** 연결 뒤 이 안에 잡힌 위치는 출발지, 해제 뒤 이 안에 잡힌 위치는 도착지로 쓴다. */
    private const val ORIGIN_FIX_MS = 90_000L
    private const val END_FIX_MS = 180_000L

    /** 도착 위치에서 이 거리 안의 저장한 장소를 도착지로 본다. */
    const val NEAR_METERS = 200.0

    /** 고른 곳은 위치 오차를 감안해 더 넓게 도착으로 인정한다. */
    private const val ARRIVED_METERS = 500.0

    /** 같은 목적지로 이 시간 안에 다시 출발하면 들렀다 이어 간 것으로 보고 한 번으로 센다. */
    private const val CONTINUE_MS = 30 * 60_000L
    private const val DISCOVER_COUNT = 3

    /** 두 출발 위치를 같은 곳으로 보는 거리 */
    const val SAME_ORIGIN_METERS = 400.0
    private const val SHORT_DRIVE = 0.7

    fun build(events: List<Event>): List<Trip> {
        val out = ArrayList<Trip>()
        var open = false
        fun update(f: (Trip) -> Trip) {
            out[out.lastIndex] = f(out.last())
        }
        for (e in events.sortedBy { it.at }) {
            // 너무 오래 소식이 없던 주행은 끝난 때를 모르는 채로 닫는다.
            if (open && e !is Fix && e !is Disconnect && !out.last().copy(open = true).isOpenAt(e.at)) open = false
            val last = out.lastOrNull()
            when (e) {
                is Connect -> when {
                    // 주행 중 앱이 다시 시작됐거나, 휴대폰에서 먼저 고른 뒤 연결한 경우
                    open -> update { it.copy(connected = true, last = e.at, origin = it.origin ?: e.loc) }
                    last?.end != null && e.at - last.end <= MERGE_MS -> {
                        update { it.copy(end = null, endLoc = null, last = e.at) }
                        open = true
                    }
                    else -> {
                        out += Trip(e.at, origin = e.loc)
                        open = true
                    }
                }
                is Disconnect -> if (open) {
                    if (e.exact) update { it.copy(end = e.at, endLoc = e.loc) }
                    open = false
                }
                is Fix -> when {
                    open -> if (last!!.origin == null && e.at - last.start <= ORIGIN_FIX_MS) update { it.copy(origin = e.loc) }
                    last?.end != null && last.endLoc == null && e.at - last.end in 0..END_FIX_MS -> update { it.copy(endLoc = e.loc) }
                }
                is Shown -> if (open && last!!.shown.isEmpty()) update { it.copy(shown = e.keys, last = e.at) }
                is Pick -> {
                    if (!open) {
                        out += Trip(e.at, connected = false)
                        open = true
                    }
                    // 다시 고르면 마지막에 고른 곳이 목적지다.
                    update { it.copy(picked = e.key, pickedRank = e.rank, pickedAt = e.at, last = e.at) }
                }
            }
        }
        if (open) update { it.copy(open = true) }
        return out
    }

    /** 끝난 주행들에서 "어디서 어디로 갔는지"를 뽑는다. 열린 주행은 빼고 넘길 것. */
    fun history(trips: List<Trip>, places: List<Place>): History {
        val byKey = places.associateBy { it.key }
        val legs = ArrayList<Leg>()
        // 목적지별로 (출발지, 걸린 분)을 모아 둔다.
        val usual = HashMap<String, MutableList<Pair<LatLng, Double>>>()
        var carAt: LatLng? = null
        var carAtKey: String? = null
        var arrived: Boolean? = null
        var lastLegEnd = 0L
        trips.forEachIndexed { i, t ->
            if (!t.drove) return@forEachIndexed
            val picked = byKey[t.picked]
            val end = t.endLoc
            val dest = when {
                end == null -> picked
                picked != null && meters(end, picked.at) <= ARRIVED_METERS -> picked
                else -> places.filter { meters(end, it.at) <= NEAR_METERS }.minByOrNull { meters(end, it.at) }
            }
            val took = t.end?.let { (it - t.start) / 60_000.0 }
            val origin = t.origin ?: carAt
            arrived = when {
                picked == null -> null
                end != null -> dest == picked
                took == null || origin == null -> null
                // 위치가 없으면, 같은 곳에서 출발했을 때보다 한참 짧게 달렸을 때 도착하지 못한 것으로 본다.
                else -> usual[picked.key]?.filter { meters(it.first, origin) <= SAME_ORIGIN_METERS }?.map { it.second }
                    ?.takeIf { it.size >= 2 }?.let { took >= SHORT_DRIVE * it.sorted()[it.size / 2] }
            }
            carAt = end ?: dest?.at.takeIf { arrived != false }
            carAtKey = if (carAt != null) dest?.key else null
            if (dest == null) return@forEachIndexed
            val continued = legs.lastOrNull()?.dest == dest.key && t.start - lastLegEnd <= CONTINUE_MS
            if (!continued) legs += Leg(t.start, dest.key, origin, took.takeIf { arrived != false }, i)
            if (took != null && origin != null && arrived != false) usual.getOrPut(dest.key) { ArrayList() } += origin to took
            lastLegEnd = t.end ?: t.last
        }
        return History(legs, carAt, carAtKey, arrived)
    }

    /** 지난 주행을 하나씩 되돌려, 그때까지의 기록만으로 추천했다면 맞혔을지 센다. */
    fun backtest(places: List<Place>, trips: List<Trip>, zone: ZoneId, max: Int = 200): HitRate {
        val past = trips.filter { !it.open }
        val suggestable = places.filter { !it.hidden }.map { it.key }.toSet()
        var top1 = 0
        var top3 = 0
        val legs = history(past, places).legs.filter { it.dest in suggestable }.takeLast(max)
        for (leg in legs) {
            val ranked = Recommender.rank(places, past.subList(0, leg.trip), leg.time(zone), past[leg.trip].origin).map { it.place.key }
            if (ranked.firstOrNull() == leg.dest) top1++
            if (leg.dest in ranked.take(3)) top3++
        }
        return HitRate(legs.size, top1, top3)
    }

    /** 실제로 띄운 팝업이 맞았는지 센다. */
    fun shownHits(places: List<Place>, trips: List<Trip>): HitRate {
        val past = trips.filter { !it.open }
        val legs = history(past, places).legs.filter { past[it.trip].shown.isNotEmpty() }
        return HitRate(
            legs.size,
            legs.count { past[it.trip].shown.first() == it.dest },
            legs.count { it.dest in past[it.trip].shown },
        )
    }

    /** 저장한 곳이 아닌데 여러 번 주차한 자리를 찾는다. 가까운 도착 위치끼리 묶어 그 가운데를 돌려준다. */
    fun discover(trips: List<Trip>, places: List<Place>): List<LatLng> {
        class Cluster(var lat: Double, var lng: Double, var n: Int)

        val clusters = ArrayList<Cluster>()
        trips.filter { !it.open && it.drove }.mapNotNull { it.endLoc }
            .filter { end -> places.none { meters(end, it.at) <= NEAR_METERS } }
            .forEach { end ->
                val c = clusters.find { meters(end, LatLng(it.lat, it.lng)) <= NEAR_METERS }
                if (c == null) clusters += Cluster(end.lat, end.lng, 1)
                else {
                    c.lat = (c.lat * c.n + end.lat) / (c.n + 1)
                    c.lng = (c.lng * c.n + end.lng) / (c.n + 1)
                    c.n++
                }
            }
        return clusters.filter { it.n >= DISCOVER_COUNT }.map { LatLng(it.lat, it.lng) }
    }
}

/** 장소와 주행 기록을 파일 하나로 내보내고 가져온다. */
object Backup {
    private const val HEADER = "# AA_NAVI 1"
    private const val PLACES = "[places]"
    private const val EVENTS = "[events]"

    fun encode(places: List<Place>, events: List<Event>) =
        "$HEADER\n$PLACES\n${PlaceCodec.encodePlaces(places)}\n$EVENTS\n${EventCodec.encode(events)}\n"

    /** 이 앱이 내보낸 파일이 아니면 null */
    fun decode(text: String): Pair<List<Place>, List<Event>>? {
        val lines = text.lines()
        val p = lines.indexOf(PLACES)
        val e = lines.indexOf(EVENTS)
        if (lines.firstOrNull()?.trim() != HEADER || p < 0 || e < p) return null
        return PlaceCodec.decodePlaces(lines.subList(p + 1, e).joinToString("\n")) to
            EventCodec.decode(lines.subList(e + 1, lines.size).joinToString("\n"))
    }
}
