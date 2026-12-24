package com.leepy0.aanavi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
val HOME = Place("집", 37.5000, 127.0000)
val WORK = Place("회사", 37.4000, 127.1000)
val GYM = Place("체육관", 37.4500, 127.0500)
val MART = Place("마트", 37.5200, 127.0300)

fun time(text: String): ZonedDateTime = LocalDateTime.parse(text).atZone(SEOUL)

fun ms(text: String) = time(text).toInstant().toEpochMilli()

/** 연결하고, 10초 뒤 팝업에서 고르고, [minutes]분 뒤 끊는 주행 한 번 */
fun drive(start: String, minutes: Int, pick: Place?, from: LatLng? = null, to: LatLng? = null): List<Event> {
    val t = ms(start)
    return listOfNotNull(
        Connect(t, from),
        pick?.let { Pick(t + 10_000, it.key, 1) },
        Disconnect(t + minutes * 60_000L, to),
    )
}

/** 2027-03-08(월)부터 평일 [days]일 동안 아침에 회사로, 저녁에 집으로 */
fun commute(days: Int): List<Event> = (0 until days).flatMap { i ->
    val day = LocalDate.of(2027, 3, 8).plusDays(i / 5 * 7L + i % 5)
    drive("${day}T08:00", 40, WORK) + drive("${day}T18:30", 45, HOME)
}

class RecommenderTest {
    private val places = listOf(HOME, WORK, GYM, MART)

    private fun rank(events: List<Event>, now: String, here: LatLng? = null, places: List<Place> = this.places) =
        Recommender.rank(places, Trips.build(events), time(now), here)

    private fun names(events: List<Event>, now: String, here: LatLng? = null) = rank(events, now, here).map { it.place.name }

    @Test
    fun `기록이 없으면 저장한 순서`() {
        val r = rank(emptyList(), "2027-03-08T08:00")
        assertEquals(listOf("집", "회사", "체육관", "마트"), r.map { it.place.name })
        assertEquals("저장한 목적지", r[0].reason)
        assertEquals(0.0, r[0].share, 0.0)
    }

    @Test
    fun `아침에는 회사 저녁에는 집`() {
        val events = commute(10)
        // 금요일 저녁에 집으로 갔으니 차는 집에 있다. 월요일 아침.
        val morning = rank(events, "2027-03-22T08:05")
        assertEquals("회사", morning[0].place.name)
        // 첫날은 차가 어디 있었는지 모른다.
        assertEquals("여기서 이 시간대에 9번 감", morning[0].reason)
        assertEquals("집", morning.last().place.name)

        val evening = rank(events + drive("2027-03-22T08:05", 40, WORK), "2027-03-22T18:20")
        assertEquals("집", evening[0].place.name)
        assertEquals("회사", evening.last().place.name)
    }

    @Test
    fun `같은 시간대라도 출발지에 따라 달라진다`() {
        // 평일 점심: 회사에 있던 날은 체육관으로, 집에 있던 날은 마트로 갔다.
        val events = commute(5).filterNot { it.at >= ms("2027-03-10T00:00") && it.at < ms("2027-03-12T00:00") } +
            drive("2027-03-08T12:10", 10, GYM) + drive("2027-03-08T13:10", 10, WORK) +
            drive("2027-03-09T12:10", 10, GYM) + drive("2027-03-09T13:10", 10, WORK) +
            drive("2027-03-10T12:10", 15, MART) + drive("2027-03-10T13:30", 15, HOME) +
            drive("2027-03-11T12:10", 15, MART) + drive("2027-03-11T13:30", 15, HOME)

        val atWork = events + drive("2027-03-15T08:00", 40, WORK)
        assertEquals("체육관", names(atWork, "2027-03-15T12:05")[0])
        // 월요일에 출근하지 않았으면 차는 금요일 저녁부터 집에 있다.
        assertEquals("마트", names(events, "2027-03-15T12:05")[0])
        // 위치가 잡히면 기록에서 짐작한 출발지보다 그 위치를 따른다.
        assertEquals("체육관", names(events, "2027-03-15T12:05", here = WORK.at)[0])
    }

    @Test
    fun `쉬는 날에는 쉬는 날 기록을 따른다`() {
        val events = commute(5) + drive("2027-03-13T08:10", 20, GYM) + drive("2027-03-13T11:00", 20, HOME)
        assertEquals("체육관", names(events, "2027-03-14T08:00")[0])
        assertEquals("여기서 이 시간대에 1번 감", rank(events, "2027-03-14T08:00")[0].reason)
        assertEquals("쉬는 날 이 시간대에 1번 감", rank(events, "2027-03-14T08:00", here = MART.at)[0].reason)
        assertEquals("회사", names(events, "2027-03-16T08:00")[0])
        // 2027-05-05(수)는 어린이날
        assertEquals("체육관", names(events, "2027-05-05T08:00")[0])
    }

    @Test
    fun `공휴일 표`() {
        assertTrue(Holidays.isOff(LocalDate.of(2027, 2, 8)))
        assertTrue(Holidays.isOff(LocalDate.of(2027, 3, 13)))
        assertFalse(Holidays.isOff(LocalDate.of(2027, 3, 8)))
        assertTrue(Holidays.isOff(LocalDate.of(2028, 3, 1)))
    }

    @Test
    fun `마지막으로 간 곳은 맨 뒤, 위치가 잡히면 뺀다`() {
        val events = commute(5) + drive("2027-03-15T08:00", 40, WORK)
        assertEquals("회사", names(events, "2027-03-15T09:30").last())
        assertFalse("회사" in names(events, "2027-03-15T09:30", here = LatLng(WORK.lat + 0.001, WORK.lng)))
    }

    @Test
    fun `들렀다 다시 연결하면 가던 곳이 먼저`() {
        val events = commute(5) + drive("2027-03-15T08:00", 10, WORK)
        val r = rank(events + Connect(ms("2027-03-15T08:20")), "2027-03-15T08:20")
        assertEquals("회사", r[0].place.name)
        assertEquals("가던 목적지", r[0].reason)
        // 금방 다시 연결하면 같은 주행으로 이어진다.
        assertEquals("가던 목적지", rank(events + Connect(ms("2027-03-15T08:12")), "2027-03-15T08:12")[0].reason)
    }

    @Test
    fun `도착한 뒤 다시 출발하면 가던 곳으로 보지 않는다`() {
        // 위치로 도착을 확인한 경우
        val byLocation = commute(5) + drive("2027-03-15T08:00", 40, WORK, to = WORK.at)
        assertEquals("회사", names(byLocation + Connect(ms("2027-03-15T08:50")), "2027-03-15T08:50").last())

        // 위치가 없으면 걸린 시간으로 짐작한다. 평소 40분인데 40분 달렸으면 도착, 15분이면 가는 중.
        val full = commute(5) + drive("2027-03-15T08:00", 40, WORK)
        assertEquals("회사", names(full + Connect(ms("2027-03-15T08:55")), "2027-03-15T08:55").last())
        val partial = commute(5) + drive("2027-03-15T08:00", 15, WORK)
        assertEquals("가던 목적지", rank(partial + Connect(ms("2027-03-15T08:40")), "2027-03-15T08:40")[0].reason)
    }

    @Test
    fun `자정을 넘는 시간 차이는 짧은 쪽으로 센다`() {
        val events = drive("2027-03-08T23:40", 20, HOME) + drive("2027-03-09T12:00", 20, GYM) +
            drive("2027-03-09T23:40", 20, HOME) + drive("2027-03-10T12:00", 20, GYM)
        assertEquals("집", names(events, "2027-03-11T00:20", here = WORK.at)[0])
    }

    @Test
    fun `추천에서 뺀 장소는 나오지 않고 비율의 합은 1`() {
        val hidden = places.map { if (it.key == GYM.key) it.copy(hidden = true) else it }
        val r = rank(commute(5) + drive("2027-03-13T08:10", 20, GYM), "2027-03-15T08:00", places = hidden)
        assertFalse("체육관" in r.map { it.place.name })
        assertEquals(1.0, r.sumOf { it.share }, 1e-9)
    }

    @Test
    fun `자동으로 찾은 장소의 설명`() {
        val auto = Place("자주 가는 곳 1", 37.6, 127.2, auto = true)
        assertEquals("자주 주차한 곳", Recommender.rank(listOf(auto), emptyList(), time("2027-03-08T08:00"))[0].reason)
    }

    @Test
    fun `좌표 직접 입력`() {
        assertEquals(37.4979 to 127.0276, PlaceCodec.parseLatLng("37.4979, 127.0276"))
        assertNull(PlaceCodec.parseLatLng("판교역"))
        assertNull(PlaceCodec.parseLatLng("91, 127"))
    }
}
