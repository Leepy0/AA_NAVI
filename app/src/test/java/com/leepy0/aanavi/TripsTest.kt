package com.leepy0.aanavi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripsTest {
    private val places = listOf(HOME, WORK, GYM, MART)
    private val nowhere = LatLng(37.6000, 127.2000)

    private fun legs(events: List<Event>) = Trips.history(Trips.build(events).filter { !it.open }, places).legs

    @Test
    fun `연결, 선택, 해제가 주행 하나가 된다`() {
        val t = ms("2027-03-08T08:00")
        val trips = Trips.build(
            listOf(Connect(t, HOME.at), Shown(t + 500, listOf(WORK.key, GYM.key)), Pick(t + 4_000, WORK.key, 1), Disconnect(t + 2_400_000, WORK.at))
        )
        assertEquals(
            listOf(
                Trip(
                    start = t, end = t + 2_400_000, origin = HOME.at, endLoc = WORK.at, shown = listOf(WORK.key, GYM.key),
                    picked = WORK.key, pickedRank = 1, pickedAt = t + 4_000, last = t + 4_000,
                )
            ),
            trips,
        )
        assertTrue(trips[0].drove)
    }

    @Test
    fun `금방 다시 연결하면 잇고, 오래 지나면 새 주행`() {
        val t = ms("2027-03-08T08:00")
        val first = listOf(Connect(t), Pick(t + 5_000, WORK.key, 1), Disconnect(t + 600_000))
        val merged = Trips.build(first + Connect(t + 800_000) + Disconnect(t + 2_400_000))
        assertEquals(1, merged.size)
        assertEquals(t + 2_400_000, merged[0].end)
        assertEquals(WORK.key, merged[0].picked)

        val apart = Trips.build(first + Connect(t + 1_200_000) + Disconnect(t + 2_400_000))
        assertEquals(2, apart.size)
        assertNull(apart[1].picked)
    }

    @Test
    fun `끝난 때를 모르는 해제는 다음 연결과 잇지 않는다`() {
        val t = ms("2027-03-08T08:00")
        val trips = Trips.build(listOf(Connect(t), Disconnect(t + 36_000_000, exact = false), Connect(t + 36_060_000)))
        assertEquals(2, trips.size)
        assertNull(trips[0].end)
        assertFalse(trips[0].open)
        assertTrue(trips[1].open)
    }

    @Test
    fun `휴대폰에서 먼저 고르고 연결하면 한 주행`() {
        val t = ms("2027-03-08T08:00")
        val trips = Trips.build(listOf(Pick(t, WORK.key), Connect(t + 120_000, HOME.at), Disconnect(t + 2_400_000)))
        assertEquals(1, trips.size)
        assertTrue(trips[0].connected)
        assertEquals(WORK.key, trips[0].picked)
        assertEquals(HOME.at, trips[0].origin)
    }

    @Test
    fun `예전 안내 기록은 하나씩 주행이 된다`() {
        val old = "${ms("2027-03-08T08:00")}\t${WORK.key}\n${ms("2027-03-08T18:30")}\t${HOME.key}\n읽을 수 없는 줄\n${ms("2027-03-09T08:00")}\t${WORK.key}"
        val events = EventCodec.legacyVisits(old)
        assertEquals(3, events.size)
        val trips = Trips.build(events)
        assertEquals(3, trips.size)
        assertFalse(trips[0].connected)
        assertEquals(listOf(WORK.key, HOME.key, WORK.key), legs(events + Connect(ms("2027-03-09T18:30"))).map { it.dest })
        // 차는 지난번에 고른 곳에 있다고 본다.
        assertEquals(listOf(null, WORK.at, HOME.at), legs(events + Connect(ms("2027-03-09T18:30"))).map { it.origin })
    }

    @Test
    fun `잠깐 연결한 것은 주행이 아니다`() {
        val events = drive("2027-03-08T08:00", 40, WORK) + drive("2027-03-08T12:00", 2, GYM) + drive("2027-03-08T18:30", 45, HOME)
        val legs = legs(events)
        assertEquals(listOf(WORK.key, HOME.key), legs.map { it.dest })
        assertEquals(WORK.at, legs[1].origin)
        // 3분은 넘었지만 제자리였던 것도 뺀다.
        assertEquals(0, legs(drive("2027-03-08T08:00", 10, WORK, from = HOME.at, to = LatLng(HOME.lat + 0.001, HOME.lng))).size)
    }

    @Test
    fun `뒤늦게 잡힌 위치를 출발지와 도착지로 쓴다`() {
        val t = ms("2027-03-08T08:00")
        val trips = Trips.build(
            listOf(Connect(t), Fix(t + 20_000, HOME.at), Fix(t + 600_000, GYM.at), Disconnect(t + 2_400_000), Fix(t + 2_430_000, WORK.at))
        )
        assertEquals(HOME.at, trips[0].origin)
        assertEquals(WORK.at, trips[0].endLoc)
    }

    @Test
    fun `도착 위치가 고른 곳과 다르면 위치를 따른다`() {
        val toGym = drive("2027-03-08T08:00", 40, WORK, from = HOME.at, to = LatLng(GYM.lat + 0.0005, GYM.lng))
        assertEquals(listOf(GYM.key), legs(toGym).map { it.dest })
        // 고르지 않아도 도착 위치로 목적지를 안다.
        assertEquals(listOf(WORK.key), legs(drive("2027-03-08T08:00", 40, null, from = HOME.at, to = WORK.at)).map { it.dest })
        // 저장한 곳이 아니면 배우지 않는다.
        assertEquals(0, legs(drive("2027-03-08T08:00", 40, WORK, from = HOME.at, to = nowhere)).size)
    }

    @Test
    fun `들렀다 이어 간 것은 한 번으로 센다`() {
        val events = drive("2027-03-08T08:00", 15, WORK) + drive("2027-03-08T08:25", 25, WORK) + drive("2027-03-08T18:30", 45, HOME)
        assertEquals(listOf(WORK.key, HOME.key), legs(events).map { it.dest })
    }

    @Test
    fun `여러 번 주차한 자리를 찾는다`() {
        fun parked(day: Int, dLat: Double) = drive("2027-03-%02dT19:00".format(day), 30, null, from = HOME.at, to = LatLng(nowhere.lat + dLat, nowhere.lng))
        val twice = parked(8, 0.0) + parked(9, 0.0004)
        assertEquals(0, Trips.discover(Trips.build(twice), places).size)

        val found = Trips.discover(Trips.build(twice + parked(10, -0.0004)), places)
        assertEquals(1, found.size)
        assertTrue(meters(found[0], nowhere) < 50)
        // 저장하고 나면 다시 찾지 않는다.
        val saved = places + Place("자주 가는 곳 1", found[0].lat, found[0].lng, auto = true)
        assertEquals(0, Trips.discover(Trips.build(twice + parked(10, -0.0004)), saved).size)
    }

    @Test
    fun `되돌려 본 적중률`() {
        val trips = Trips.build(commute(15))
        val rate = Trips.backtest(places, trips, SEOUL)
        assertEquals(30, rate.drives)
        // 첫날 아침은 기록이 없어 저장한 순서대로 나오므로 틀린다.
        assertTrue("1순위 ${rate.top1}/30", rate.top1 >= 27)
        assertEquals(30, rate.top3)
    }

    @Test
    fun `띄운 팝업의 적중률`() {
        val t = ms("2027-03-08T08:00")
        val events = listOf(
            Connect(t), Shown(t + 300, listOf(HOME.key, WORK.key, GYM.key)), Pick(t + 5_000, WORK.key, 2), Disconnect(t + 2_400_000),
            Connect(t + 36_000_000), Shown(t + 36_000_300, listOf(HOME.key, GYM.key, MART.key)), Pick(t + 36_005_000, HOME.key, 1), Disconnect(t + 38_400_000),
            // 팝업 없이 목록에서 고른 주행은 세지 않는다.
            Connect(t + 86_400_000), Pick(t + 86_405_000, WORK.key), Disconnect(t + 88_800_000),
        )
        assertEquals(HitRate(2, 1, 2), Trips.shownHits(places, Trips.build(events)))
    }

    @Test
    fun `기록 저장 형식`() {
        val events = listOf(
            Connect(1, HOME.at), Connect(2), Shown(3, listOf(WORK.key, GYM.key, HOME.key)), Pick(4, WORK.key, 2), Pick(5, HOME.key),
            Fix(6, WORK.at), Disconnect(7, WORK.at), Disconnect(8), Disconnect(9, exact = false),
        )
        assertEquals(events, EventCodec.decode(EventCodec.encode(events) + "\n\n?\t1\nC\t언제"))
    }

    @Test
    fun `장소 저장 형식`() {
        val list = listOf(HOME, Place("회사  2층\t사무실", 37.4, 127.1, auto = true), GYM.copy(hidden = true), Place("둘 다", 1.0, 2.0, auto = true, hidden = true))
        val decoded = PlaceCodec.decodePlaces(PlaceCodec.encodePlaces(list))
        assertEquals(list.map { it.copy(name = PlaceCodec.clean(it.name)) }, decoded)
        assertEquals("회사 2층 사무실", decoded[1].name)
        // 0.1.4가 저장한 형식
        assertEquals(listOf(HOME, WORK), PlaceCodec.decodePlaces("37.5\t127.0\t집\n37.4\t127.1\t회사\n깨진 줄"))
    }

    @Test
    fun `내보내고 가져오기`() {
        val events = commute(2)
        val text = Backup.encode(places, events)
        assertEquals(places to events, Backup.decode(text))
        assertEquals(places to events, Backup.decode(text.replace("\n", "\r\n")))
        assertEquals(emptyList<Place>() to emptyList<Event>(), Backup.decode(Backup.encode(emptyList(), emptyList())))
        assertNull(Backup.decode("아무 파일"))
    }
}
