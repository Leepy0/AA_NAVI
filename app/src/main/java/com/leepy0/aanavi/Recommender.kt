package com.leepy0.aanavi

import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

data class LatLng(val lat: Double, val lng: Double)

/**
 * @param auto 자주 주차한 곳을 앱이 찾아서 넣은 장소
 * @param hidden 추천에서 뺀 장소. 기록은 남긴다.
 * @param unnamed 이름을 앱이 붙였고 사용자가 아직 정하지 않은 장소
 * @param icon 사용자가 고른 아이콘. 없으면 이름으로 짐작한다.
 * @param address 목록에 보여 줄 짧은 주소. 아직 찾지 못했으면 null
 */
data class Place(
    val name: String,
    val lat: Double,
    val lng: Double,
    val auto: Boolean = false,
    val hidden: Boolean = false,
    val unnamed: Boolean = false,
    val icon: PlaceIcon? = null,
    val address: String? = null,
) {
    /** 같은 좌표면 이름이 달라도 같은 곳으로 본다. */
    val key: String get() = String.format(Locale.US, "%.5f,%.5f", lat, lng)
    val at: LatLng get() = LatLng(lat, lng)
}

/**
 * @param brief 차 화면의 아이콘 아래에 넣을 짧은 이유
 * @param share 추천 후보 전체 점수에서 이 장소가 차지하는 비율 (0~1). 기록이 없으면 0
 */
data class Suggestion(val place: Place, val reason: String, val brief: String = reason, val share: Double = 0.0)

/**
 * 저장한 장소를 지금 갈 만한 순서로 정렬한다.
 * 지난 주행 하나하나가 "같은 출발지, 비슷한 시간대, 같은 요일, 최근"일수록 그 목적지에 점수를 더한다.
 * 기록이 없는 곳은 저장한 순서대로 뒤에 온다. 여기 있는 수치는 측정 전의 출발값이다.
 */
object Recommender {
    private const val HALF_LIFE_DAYS = 30.0
    private const val HOUR_SPREAD = 1.5
    private const val SAME_TIME_HOURS = 2.0

    /** 지금 위치가 잡혔을 때 이 거리 안의 장소는 이미 와 있는 곳이라 추천에서 뺀다. */
    private const val HERE_METERS = 500.0

    private const val ORIGIN_METERS = Trips.SAME_ORIGIN_METERS
    private const val SAME_WEEKDAY = 1.0
    private const val SAME_DAY_TYPE = 0.6

    // 평일 출퇴근은 주말 일정보다 다섯 배 자주 쌓이므로, 평일과 쉬는 날이 섞이지 않게 크게 깎는다.
    private const val OTHER_DAY_TYPE = 0.05
    private const val OTHER_ORIGIN = 0.1
    private const val UNKNOWN_ORIGIN = 0.4

    /** 멈춘 지 이 시간 안에 다시 연결되면 휴게소 등에 들른 것으로 보고 가던 곳을 먼저 띄운다. */
    private const val RESUME_MS = 30 * 60_000L

    /**
     * @param trips [Trips.build] 결과. 방금 연결되어 열린 주행이 끝에 있어도 된다.
     * @param here 지금 잡힌 위치. 없으면 지난 주행의 도착지를 출발지로 본다.
     */
    fun rank(places: List<Place>, trips: List<Trip>, now: ZonedDateTime, here: LatLng? = null): List<Suggestion> {
        val nowMs = now.toInstant().toEpochMilli()
        val current = trips.lastOrNull()?.takeIf { it.isOpenAt(nowMs) }
        val past = if (current != null) trips.dropLast(1) else trips
        val h = Trips.history(past, places)

        val resumeKey = current?.picked ?: resumeAfterStop(past.lastOrNull(), h, nowMs)
        // 가던 길이거나 한참 달리다 다시 연결된 주행이면 차가 어디 있는지 모른다.
        val parked = resumeKey == null && (current == null || nowMs - current.start <= Trips.MIN_DRIVE_MS)
        val origin = here ?: h.carAt.takeIf { parked }
        val thereKey = h.carAtKey.takeIf { here == null && parked }

        val byDest = h.legs.groupBy { it.dest }
        val scored = places
            .filter { !it.hidden && (here == null || meters(here, it.at) > HERE_METERS) }
            .map { p -> byDest[p.key].orEmpty().let { legs -> Scored(p, legs, legs.sumOf { weight(it, now, origin) }) } }
        val total = scored.sumOf { it.score }
        return scored
            .sortedWith(
                compareByDescending<Scored> { it.place.key == resumeKey }
                    // 위치를 못 읽었으면 지난번 도착지는 지금 있는 곳일 가능성이 커서 맨 뒤로 보낸다.
                    .thenBy { it.place.key == thereKey }
                    .thenByDescending { it.score }
            )
            .map {
                val (reason, brief) = if (it.place.key == resumeKey) "가던 목적지" to "가던 목적지" else reason(it, now, origin)
                Suggestion(
                    it.place,
                    reason,
                    brief,
                    if (total > 0) it.score / total else 0.0,
                )
            }
    }

    private class Scored(val place: Place, val legs: List<Leg>, val score: Double)

    private fun resumeAfterStop(last: Trip?, h: History, nowMs: Long): String? {
        val key = last?.picked ?: return null
        val pickedAt = last.pickedAt ?: return null
        if (nowMs - (last.end ?: pickedAt) !in 0..RESUME_MS) return null
        return when (if (last.drove) h.arrived else false) {
            true -> null
            false -> key
            // 도착했는지 알 수 없으면 고른 지 얼마 안 됐을 때만 가던 길로 본다.
            null -> key.takeIf { nowMs - pickedAt <= RESUME_MS }
        }
    }

    private fun weight(leg: Leg, now: ZonedDateTime, origin: LatLng?): Double {
        val at = leg.time(now.zone)
        val ageDays = ((now.toInstant().toEpochMilli() - leg.at) / 86_400_000.0).coerceAtLeast(0.0)
        val h = hoursApart(at, now)
        return 0.5.pow(ageDays / HALF_LIFE_DAYS) *
            exp(-h * h / (2 * HOUR_SPREAD * HOUR_SPREAD)) *
            dayWeight(at.toLocalDate(), now.toLocalDate()) *
            when {
                origin == null || leg.origin == null -> UNKNOWN_ORIGIN
                meters(origin, leg.origin) <= ORIGIN_METERS -> 1.0
                else -> OTHER_ORIGIN
            }
    }

    private fun dayWeight(a: LocalDate, b: LocalDate) = when {
        Holidays.isOff(a) != Holidays.isOff(b) -> OTHER_DAY_TYPE
        a.dayOfWeek == b.dayOfWeek -> SAME_WEEKDAY
        else -> SAME_DAY_TYPE
    }

    private fun reason(s: Scored, now: ZonedDateTime, origin: LatLng?): Pair<String, String> {
        val off = Holidays.isOff(now.toLocalDate())
        val sameTime = s.legs.filter {
            val at = it.time(now.zone)
            Holidays.isOff(at.toLocalDate()) == off && hoursApart(at, now) <= SAME_TIME_HOURS
        }
        val fromHere = if (origin == null) 0 else sameTime.count { it.origin != null && meters(origin, it.origin) <= ORIGIN_METERS }
        return when {
            fromHere > 0 -> "여기서 이 시간대에 ${fromHere}번 감" to "이 시간 ${fromHere}번"
            sameTime.isNotEmpty() -> "${if (off) "쉬는 날" else "평일"} 이 시간대에 ${sameTime.size}번 감" to "이 시간 ${sameTime.size}번"
            s.legs.isNotEmpty() -> "지금까지 ${s.legs.size}번 감" to "지금까지 ${s.legs.size}번"
            s.place.auto -> "자주 주차한 곳" to "자주 주차함"
            else -> "저장한 목적지" to "저장한 곳"
        }
    }

    /** 자정을 넘는 차이도 짧은 쪽으로 센다. 23시와 1시는 2시간 차이. */
    private fun hoursApart(a: ZonedDateTime, b: ZonedDateTime): Double {
        val d = abs(a.toLocalTime().toSecondOfDay() - b.toLocalTime().toSecondOfDay()) / 3600.0
        return min(d, 24 - d)
    }
}

/** 주말과 공휴일은 쉬는 날로 묶는다. */
object Holidays {
    // 평일에 오는 공휴일과 대체공휴일. 2027년은 https://kholidayz.com/year/2027 (2026-12 확인).
    private val listed = setOf(
        "2026-12-25", "2027-01-01", "2027-02-08", "2027-02-09", "2027-03-01", "2027-05-03", "2027-05-05",
        "2027-05-13", "2027-07-19", "2027-08-16", "2027-09-14", "2027-09-15", "2027-09-16", "2027-10-04",
        "2027-10-11", "2027-12-27",
    ).map(LocalDate::parse).toSet()

    // shortcut: 표에 없는 해는 날짜가 고정된 공휴일만 안다. 설·추석 연휴와 대체공휴일은 해마다 위 표에 더할 것.
    private val fixed = listOf(1 to 1, 3 to 1, 5 to 5, 6 to 6, 8 to 15, 10 to 3, 10 to 9, 12 to 25).map { MonthDay.of(it.first, it.second) }.toSet()

    fun isOff(d: LocalDate) = d.dayOfWeek.value >= 6 || d in listed || (d.year != 2027 && MonthDay.from(d) in fixed)
}

/** 가까운 두 점 사이 거리(m). 수십 km 안에서만 쓴다. */
fun meters(a: LatLng, b: LatLng): Double {
    val perDegree = 111_320.0
    return hypot((a.lat - b.lat) * perDegree, (a.lng - b.lng) * perDegree * cos(Math.toRadians(a.lat)))
}

/** 한 줄에 하나씩 탭으로 나눠 저장한다. 읽을 수 없는 줄은 건너뛴다. */
object PlaceCodec {
    /** 주소를 찾지 못한 장소에 붙이는 이름. 뒤에 번호가 온다. */
    const val AUTO_NAME = "자주 가는 곳 "

    fun encodePlaces(list: List<Place>) = list.joinToString("\n") {
        "${it.lat}\t${it.lng}\t${clean(it.name)}\t${if (it.auto) "a" else ""}${if (it.hidden) "h" else ""}${if (it.unnamed) "u" else ""}" +
            "\t${it.icon?.name.orEmpty()}\t${clean(it.address.orEmpty())}"
    }

    /** 0.1.4까지는 표시 칸이, 0.2.1까지는 아이콘 칸이, 0.3.0까지는 주소 칸이 없었다. */
    fun decodePlaces(text: String): List<Place> = text.lines().mapNotNull { line ->
        val f = line.split("\t")
        val lat = f.getOrNull(0)?.toDoubleOrNull()
        val lng = f.getOrNull(1)?.toDoubleOrNull()
        val name = f.getOrNull(2)
        val flags = f.getOrNull(3).orEmpty()
        if (lat == null || lng == null || name == null) null else {
            // 0.2.1까지는 앱이 붙인 이름을 표시하지 않았다.
            val unnamed = 'u' in flags || ('a' in flags && name.startsWith(AUTO_NAME))
            val icon = PlaceIcon.entries.find { it.name == f.getOrNull(4) }
            Place(name, lat, lng, 'a' in flags, 'h' in flags, unnamed, icon, f.getOrNull(5)?.trim()?.ifEmpty { null })
        }
    }

    /** "37.4979, 127.0276"처럼 좌표를 직접 넣은 경우 */
    fun parseLatLng(text: String): Pair<Double, Double>? {
        val f = text.split(",").map { it.trim().toDoubleOrNull() ?: return null }
        if (f.size != 2 || abs(f[0]) > 90 || abs(f[1]) > 180) return null
        return f[0] to f[1]
    }

    fun clean(name: String) = name.replace(Regex("\\s+"), " ").trim()
}

fun nowHere(): ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
