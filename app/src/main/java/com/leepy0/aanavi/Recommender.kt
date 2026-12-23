package com.leepy0.aanavi

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

data class Place(val name: String, val lat: Double, val lng: Double) {
    /** 같은 좌표면 이름이 달라도 같은 곳으로 본다. */
    val key: String get() = String.format(Locale.US, "%.5f,%.5f", lat, lng)
}

/** 이 앱으로 안내를 시작한 기록 */
data class Visit(val at: Instant, val placeKey: String)

data class Suggestion(val place: Place, val reason: String)

/**
 * 저장한 목적지를 지금 갈 만한 순서로 정렬한다.
 * 비슷한 시간대, 같은 평일/주말, 최근 기록일수록 점수가 높다. 기록이 없는 곳은 저장한 순서대로 뒤에 온다.
 */
object Recommender {
    private const val HALF_LIFE_DAYS = 30.0
    private const val HOUR_SPREAD = 1.5
    private const val OTHER_DAY_TYPE_WEIGHT = 0.3
    private const val SAME_TIME_HOURS = 2.0
    private const val HERE_METERS = 500.0

    /** 이 시간 안에 다시 연결되면 휴게소 등에 들른 것으로 보고 가던 곳을 먼저 띄운다. */
    private val RESUME = Duration.ofMinutes(30)

    /** 마지막으로 간 곳은 지금 있는 곳일 가능성이 커서 이 시간 동안은 맨 뒤로 보낸다. */
    private val PROBABLY_THERE = Duration.ofHours(24)

    fun rank(
        places: List<Place>,
        visits: List<Visit>,
        now: ZonedDateTime,
        here: Pair<Double, Double>? = null,
    ): List<Suggestion> {
        val last = visits.maxByOrNull { it.at }
        val sinceLast = last?.let { Duration.between(it.at, now.toInstant()) }
        val resumeKey = last?.placeKey?.takeIf { sinceLast!! <= RESUME }
        val thereKey = last?.placeKey?.takeIf { here == null && sinceLast!! > RESUME && sinceLast <= PROBABLY_THERE }

        return places
            .filter { here == null || meters(here, it.lat to it.lng) > HERE_METERS }
            .map { p -> p to visits.filter { it.placeKey == p.key } }
            .sortedWith(
                compareByDescending<Pair<Place, List<Visit>>> { it.first.key == resumeKey }
                    .thenBy { it.first.key == thereKey }
                    .thenByDescending { (_, v) -> v.sumOf { weight(it, now) } }
            )
            .map { (p, v) -> Suggestion(p, if (p.key == resumeKey) "가던 목적지" else reason(v, now)) }
    }

    private fun weight(v: Visit, now: ZonedDateTime): Double {
        val at = v.at.atZone(now.zone)
        val ageDays = Duration.between(v.at, now.toInstant()).toMinutes().coerceAtLeast(0) / 1440.0
        val h = hoursApart(at, now)
        return 0.5.pow(ageDays / HALF_LIFE_DAYS) *
            exp(-h * h / (2 * HOUR_SPREAD * HOUR_SPREAD)) *
            (if (isWeekend(at) == isWeekend(now)) 1.0 else OTHER_DAY_TYPE_WEIGHT)
    }

    private fun reason(visits: List<Visit>, now: ZonedDateTime): String {
        val same = visits.count {
            val at = it.at.atZone(now.zone)
            isWeekend(at) == isWeekend(now) && hoursApart(at, now) <= SAME_TIME_HOURS
        }
        val day = if (isWeekend(now)) "주말" else "평일"
        return when {
            same > 0 -> "$day 이 시간대에 ${same}번 안내"
            visits.isNotEmpty() -> "지금까지 ${visits.size}번 안내"
            else -> "저장한 목적지"
        }
    }

    /** 자정을 넘는 차이도 짧은 쪽으로 센다. 23시와 1시는 2시간 차이. */
    private fun hoursApart(a: ZonedDateTime, b: ZonedDateTime): Double {
        val d = abs(a.toLocalTime().toSecondOfDay() - b.toLocalTime().toSecondOfDay()) / 3600.0
        return min(d, 24 - d)
    }

    // shortcut: 공휴일은 평일로 센다.
    private fun isWeekend(t: ZonedDateTime) = t.dayOfWeek.value >= 6

    private fun meters(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val perDegree = 111_320.0
        return hypot((a.first - b.first) * perDegree, (a.second - b.second) * perDegree * cos(Math.toRadians(a.first)))
    }
}

/** 한 줄에 하나씩 탭으로 나눠 저장한다. 읽을 수 없는 줄은 건너뛴다. */
object PlaceCodec {
    fun encodePlaces(list: List<Place>) = list.joinToString("\n") { "${it.lat}\t${it.lng}\t${clean(it.name)}" }

    fun decodePlaces(text: String): List<Place> = text.lines().mapNotNull { line ->
        val f = line.split("\t", limit = 3)
        val lat = f.getOrNull(0)?.toDoubleOrNull()
        val lng = f.getOrNull(1)?.toDoubleOrNull()
        val name = f.getOrNull(2)
        if (lat == null || lng == null || name == null) null else Place(name, lat, lng)
    }

    fun encodeVisits(list: List<Visit>) = list.joinToString("\n") { "${it.at.toEpochMilli()}\t${it.placeKey}" }

    fun decodeVisits(text: String): List<Visit> = text.lines().mapNotNull { line ->
        val f = line.split("\t", limit = 2)
        val at = f[0].toLongOrNull()
        val key = f.getOrNull(1)
        if (at == null || key == null) null else Visit(Instant.ofEpochMilli(at), key)
    }

    /** "37.4979, 127.0276"처럼 좌표를 직접 넣은 경우 */
    fun parseLatLng(text: String): Pair<Double, Double>? {
        val f = text.split(",").map { it.trim().toDoubleOrNull() ?: return null }
        if (f.size != 2 || abs(f[0]) > 90 || abs(f[1]) > 180) return null
        return f[0] to f[1]
    }

    private fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim()
}

/** 같은 곳을 짧은 시간에 여러 번 누르면 한 번 간 것으로 센다. */
fun List<Visit>.plusVisit(v: Visit, max: Int = 300): List<Visit> {
    val last = lastOrNull()
    if (last != null && last.placeKey == v.placeKey && Duration.between(last.at, v.at) < Duration.ofMinutes(30)) return this
    return (this + v).takeLast(max)
}

fun nowHere(): ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
