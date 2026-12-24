package com.leepy0.aanavi

import android.content.Context
import java.io.File

/** 저장한 장소, 주행 기록, 설정. 휴대폰 안에만 저장한다. */
object PlaceStore {
    private const val EVENTS_FILE = "events.tsv"

    // shortcut: 기록이 이만큼 쌓이면 오래된 4분의 1을 버린다. 하루 열 번 주행해도 몇 년 치다.
    private const val MAX_EVENTS = 20_000

    private var cached: List<Event>? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("places", Context.MODE_PRIVATE)

    fun places(ctx: Context): List<Place> {
        val saved = prefs(ctx).getString("places", null)
        if (saved != null) return PlaceCodec.decodePlaces(saved)
        // 0.1.3까지는 한 곳만 "dest"에 저장했다. 직접 정한 값이 있으면 이어받는다.
        val old = ctx.getSharedPreferences("dest", Context.MODE_PRIVATE)
        val name = old.getString("name", null)
        val lat = old.getString("lat", null)?.toDoubleOrNull()
        val lng = old.getString("lng", null)?.toDoubleOrNull()
        val list = if (name == null || lat == null || lng == null) emptyList() else listOf(Place(name, lat, lng))
        savePlaces(ctx, list)
        return list
    }

    /** 같은 좌표의 장소가 있으면 그 자리에서 바꾸고(이름 변경, 추천 제외), 없으면 끝에 더한다. */
    fun put(ctx: Context, p: Place) {
        val list = places(ctx)
        savePlaces(ctx, if (list.any { it.key == p.key }) list.map { if (it.key == p.key) p else it } else list + p)
    }

    /**
     * 장소의 위치를 바꾼다. 이 장소를 골랐던 기록은 새 위치로 따라간다.
     * @return 그 자리에 다른 장소가 이미 있거나 장소가 그새 지워졌으면 false
     */
    @Synchronized
    fun move(ctx: Context, key: String, to: LatLng, address: String?): Boolean {
        val list = places(ctx)
        val old = list.find { it.key == key } ?: return false
        // 앱이 주소로 붙인 이름은 새 주소로 바꾼다.
        val moved = old.copy(name = if (old.unnamed && address != null) address else old.name, lat = to.lat, lng = to.lng, address = address)
        if (moved.key != key && list.any { it.key == moved.key }) return false
        savePlaces(ctx, list.map { if (it.key == key) moved else it })
        if (moved.key != key) {
            val all = EventCodec.moveKey(events(ctx), key, moved.key)
            file(ctx).writeText(if (all.isEmpty()) "" else EventCodec.encode(all) + "\n")
            cached = all
            if (ctx.nameAskKey == key) ctx.nameAskKey = moved.key
        }
        return true
    }

    /** 주행 기록은 남긴다. 같은 좌표로 다시 추가하면 지난 기록이 다시 쓰인다. */
    fun remove(ctx: Context, p: Place) = savePlaces(ctx, places(ctx).filter { it.key != p.key })

    fun find(ctx: Context, key: String): Place? = places(ctx).find { it.key == key }

    @Synchronized
    fun events(ctx: Context): List<Event> = cached ?: load(ctx).also { cached = it }

    @Synchronized
    fun record(ctx: Context, e: Event) {
        cached = events(ctx) + e
        file(ctx).appendText(EventCodec.encode(e) + "\n")
    }

    fun trips(ctx: Context): List<Trip> = Trips.build(events(ctx))

    /** @param here 지금 잡힌 위치. 없으면 지난 주행의 도착지를 출발지로 본다. */
    fun suggestions(ctx: Context, here: LatLng? = Loc.last(ctx)): List<Suggestion> =
        Recommender.rank(places(ctx), trips(ctx), nowHere(), here)

    fun backup(ctx: Context): String = Backup.encode(places(ctx), events(ctx))

    /** 내보낸 파일로 장소와 주행 기록을 통째로 바꾼다. 이 앱의 파일이 아니면 false */
    @Synchronized
    fun restore(ctx: Context, text: String): Boolean {
        val (places, events) = Backup.decode(text) ?: return false
        savePlaces(ctx, places)
        file(ctx).writeText(EventCodec.encode(events) + "\n")
        cached = events
        return true
    }

    var Context.navFormat: NavFormat
        get() = NavFormat.entries.find { it.name == prefs(this).getString("format", null) } ?: NavFormat.COORD
        set(value) = prefs(this).edit().putString("format", value.name).apply()

    var Context.lastPopupAt: Long
        get() = prefs(this).getLong("lastPopup", 0)
        set(value) = prefs(this).edit().putLong("lastPopup", value).apply()

    /** 팝업을 누르면 이 앱의 차 화면을 거치지 않고 바로 내비에 요청할지 */
    var Context.popupDirect: Boolean
        get() = prefs(this).getBoolean("popupDirect", true)
        set(value) = prefs(this).edit().putBoolean("popupDirect", value).apply()

    /** 차 화면 팝업을 누르기 전까지 얼마 동안 다시 띄울지 */
    var Context.popupKeep: PopupKeep
        get() = PopupKeep.entries.find { it.name == prefs(this).getString("popupKeep", null) } ?: PopupKeep.HALF_MINUTE
        set(value) = prefs(this).edit().putString("popupKeep", value.name).apply()

    /** 이름을 물어볼 장소의 키. 알림을 띄우면 비운다. */
    var Context.nameAskKey: String?
        get() = prefs(this).getString("nameAsk", null)
        set(value) = prefs(this).edit().putString("nameAsk", value).apply()

    /** 첫 화면에서 내 차 등록을 미뤘는지. 설정에는 계속 보인다. */
    var Context.carLater: Boolean
        get() = prefs(this).getBoolean("carLater", false)
        set(value) = prefs(this).edit().putBoolean("carLater", value).apply()

    /** 사용자가 등록한 차 블루투스. 주소와 이름 */
    var Context.carBluetooth: Pair<String, String>?
        get() = prefs(this).getString("carAddress", null)?.let { it to prefs(this).getString("carName", "").orEmpty() }
        set(value) = prefs(this).edit().putString("carAddress", value?.first).putString("carName", value?.second).apply()

    /** 그 차가 연결돼 있는 동안 앱을 살려 두도록 시스템에 등록됐는지 */
    var Context.carWatched: Boolean
        get() = prefs(this).getBoolean("carWatched", false)
        set(value) = prefs(this).edit().putBoolean("carWatched", value).apply()

    private fun file(ctx: Context) = File(ctx.filesDir, EVENTS_FILE)

    private fun load(ctx: Context): List<Event> {
        val f = file(ctx)
        if (!f.exists()) {
            // 0.1.4까지는 이 앱에서 누른 기록만 설정에 저장했다. 한 번만 옮긴다.
            val old = EventCodec.legacyVisits(prefs(ctx).getString("visits", "").orEmpty())
            f.writeText(if (old.isEmpty()) "" else EventCodec.encode(old) + "\n")
            prefs(ctx).edit().remove("visits").apply()
            return old
        }
        val all = EventCodec.decode(f.readText())
        if (all.size <= MAX_EVENTS) return all
        val kept = all.takeLast(MAX_EVENTS * 3 / 4)
        f.writeText(EventCodec.encode(kept) + "\n")
        return kept
    }

    private fun savePlaces(ctx: Context, list: List<Place>) =
        prefs(ctx).edit().putString("places", PlaceCodec.encodePlaces(list)).apply()
}
