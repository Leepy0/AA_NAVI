package com.leepy0.aanavi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceTest {
    private fun icon(name: String, auto: Boolean = false, unnamed: Boolean = false) =
        PlaceIcon.of(Place(name, 37.5, 127.0, auto = auto, unnamed = unnamed))

    @Test
    fun `이름에 든 낱말로 아이콘을 짐작한다`() {
        assertEquals(PlaceIcon.HOME, icon("우리 집"))
        assertEquals(PlaceIcon.FAMILY, icon("부모님 집"))
        assertEquals(PlaceIcon.SCHOOL, icon("어린이집"))
        assertEquals(PlaceIcon.FOOD, icon("단골 맛집"))
        assertEquals(PlaceIcon.PIN, icon("판교역"))
    }

    @Test
    fun `앱이 찾은 곳은 이름을 정하기 전까지 주차 아이콘이다`() {
        assertEquals(PlaceIcon.PARKING, icon("집현로 12", auto = true, unnamed = true))
        assertEquals(PlaceIcon.WORK, icon("회사", auto = true))
        assertEquals(PlaceIcon.CAFE, PlaceIcon.of(HOME.copy(icon = PlaceIcon.CAFE)))
    }

    @Test
    fun `이름 표시와 아이콘은 저장했다 읽어도 같다`() {
        val list = listOf(HOME, Place("세종대로 110", 37.4, 127.1, auto = true, unnamed = true), GYM.copy(icon = PlaceIcon.SHOP, hidden = true), MART.copy(address = "경충대로 2091"))
        assertEquals(list, PlaceCodec.decodePlaces(PlaceCodec.encodePlaces(list)))
    }

    @Test
    fun `예전 버전이 자동으로 저장한 곳은 이름을 물어볼 곳으로 읽는다`() {
        val old = PlaceCodec.decodePlaces("37.6\t127.2\t자주 가는 곳 1\ta\n37.7\t127.3\t처갓집\ta\n37.5\t127.0\t집\t")
        assertTrue(old[0].unnamed)
        assertFalse(old[1].unnamed)
        assertFalse(old[2].unnamed)
    }

    @Test
    fun `주소에서 시군구까지를 뗀다`() {
        assertEquals("세종대로 110", shortAddress("대한민국 서울특별시 중구 세종대로 110"))
        assertEquals("부발읍 경충대로 2091", shortAddress("대한민국 경기도 이천시 부발읍 경충대로 2091"))
        assertEquals("한누리대로 2130", shortAddress("대한민국 세종특별자치시 한누리대로 2130"))
        assertNull(shortAddress("대한민국 서울특별시"))
    }

    @Test
    fun `위치를 고치면 그곳을 골랐던 기록이 따라간다`() {
        val moved = HOME.copy(lat = 37.61, lng = 127.21)
        val events = commute(5)
        val after = EventCodec.moveKey(events, HOME.key, moved.key)
        val picks = { list: List<Event>, key: String -> list.count { it is Pick && it.key == key } }
        assertEquals(picks(events, HOME.key), picks(after, moved.key))
        assertEquals(0, picks(after, HOME.key))
        assertEquals(picks(events, WORK.key), picks(after, WORK.key))
        assertEquals(listOf(Shown(1, listOf(WORK.key, moved.key))), EventCodec.moveKey(listOf(Shown(1, listOf(WORK.key, HOME.key))), HOME.key, moved.key))
    }

    @Test
    fun `차 화면에는 짧은 이유를 쓴다`() {
        val r = Recommender.rank(listOf(HOME, WORK), Trips.build(commute(5)), time("2027-03-15T08:00"))
        assertEquals("회사", r[0].place.name)
        assertEquals("이 시간 4번", r[0].brief)
    }
}
