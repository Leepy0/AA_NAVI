package com.leepy0.aanavi

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecommenderTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val home = Place("집", 37.50, 127.03)
    private val work = Place("회사", 37.40, 127.11)
    private val gym = Place("헬스장", 37.45, 127.05)
    private val all = listOf(gym, home, work)

    // 2026-12-23은 수요일
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, zone)
    private fun visit(p: Place, t: ZonedDateTime) = Visit(t.toInstant(), p.key)
    private fun names(now: ZonedDateTime, visits: List<Visit>, here: Pair<Double, Double>? = null) =
        Recommender.rank(all, visits, now, here).map { it.place.name }

    private val commute = (14..22).filter { at(it, 0).dayOfWeek.value <= 5 }
        .flatMap { listOf(visit(work, at(it, 8)), visit(home, at(it, 18, 30))) }

    @Test fun `아침에는 회사, 저녁에는 집`() {
        assertEquals("회사", names(at(23, 8, 10), commute).first())
        assertEquals("집", names(at(23, 18), commute + visit(work, at(23, 8))).first())
    }

    @Test fun `평일 기록보다 같은 주말 기록이 우선`() {
        val visits = listOf(visit(work, at(17, 10)), visit(work, at(18, 10)), visit(gym, at(19, 10)), visit(home, at(24, 18)))
        assertEquals("헬스장", names(at(26, 10), visits).first())
    }

    @Test fun `기록이 없으면 저장한 순서`() {
        assertEquals(listOf("헬스장", "집", "회사"), names(at(23, 8), emptyList()))
        assertEquals("저장한 목적지", Recommender.rank(all, emptyList(), at(23, 8)).first().reason)
    }

    @Test fun `마지막으로 간 곳은 뒤로, 30분 안에는 맨 앞`() {
        val visits = listOf(visit(home, at(23, 18)))
        assertEquals("집", names(at(23, 21), visits).last())
        val soon = Recommender.rank(all, visits, at(23, 18, 20)).first()
        assertEquals("집", soon.place.name)
        assertEquals("가던 목적지", soon.reason)
    }

    @Test fun `지금 있는 곳은 뺀다`() {
        assertEquals(listOf("헬스장", "집"), names(at(23, 18), emptyList(), work.lat + 0.001 to work.lng).sortedDescending())
    }

    @Test fun `자정 넘는 시간대도 가깝게 본다`() {
        val visits = listOf(visit(gym, at(21, 23, 30)), visit(work, at(21, 20)), visit(home, at(21, 12)))
        assertEquals("헬스장", names(at(23, 0, 30), visits).first())
    }

    @Test fun `추천 이유에 횟수가 나온다`() {
        assertEquals("평일 이 시간대에 7번 안내", Recommender.rank(all, commute, at(23, 8)).first().reason)
    }

    @Test fun `저장하고 읽으면 그대로`() {
        val odd = Place("집\t앞\n마트", 37.1, 127.2)
        assertEquals(listOf(home, odd.copy(name = "집 앞 마트")), PlaceCodec.decodePlaces(PlaceCodec.encodePlaces(listOf(home, odd))))
        assertEquals(commute, PlaceCodec.decodeVisits(PlaceCodec.encodeVisits(commute)))
        assertEquals(emptyList<Place>(), PlaceCodec.decodePlaces("깨진 줄"))
        assertEquals(emptyList<Visit>(), PlaceCodec.decodeVisits(""))
    }

    @Test fun `연달아 누르면 한 번으로 센다`() {
        val once = emptyList<Visit>().plusVisit(visit(home, at(23, 18)))
        assertEquals(1, once.plusVisit(visit(home, at(23, 18, 5))).size)
        assertEquals(2, once.plusVisit(visit(work, at(23, 18, 5))).size)
        assertEquals(2, once.plusVisit(visit(home, at(23, 19))).size)
    }

    @Test fun `좌표 직접 입력`() {
        assertEquals(37.4979 to 127.0276, PlaceCodec.parseLatLng("37.4979, 127.0276"))
        assertNull(PlaceCodec.parseLatLng("판교역"))
        assertNull(PlaceCodec.parseLatLng("서울, 강남"))
        assertNull(PlaceCodec.parseLatLng("137.0, 27.0"))
    }
}
