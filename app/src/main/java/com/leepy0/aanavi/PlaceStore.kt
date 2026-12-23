package com.leepy0.aanavi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import java.time.Instant

/** 저장한 목적지, 안내 기록, 안내 요청 방식. 휴대폰 안에만 저장한다. */
object PlaceStore {
    private const val HERE_MAX_AGE_MS = 10 * 60_000L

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

    fun add(ctx: Context, p: Place) = savePlaces(ctx, places(ctx).filter { it.key != p.key } + p)

    fun remove(ctx: Context, p: Place) {
        savePlaces(ctx, places(ctx).filter { it.key != p.key })
        saveVisits(ctx, visits(ctx).filter { it.placeKey != p.key })
    }

    fun find(ctx: Context, key: String): Place? = places(ctx).find { it.key == key }

    fun recordVisit(ctx: Context, p: Place) = saveVisits(ctx, visits(ctx).plusVisit(Visit(Instant.now(), p.key)))

    fun suggestions(ctx: Context): List<Suggestion> = Recommender.rank(places(ctx), visits(ctx), nowHere(), here(ctx))

    var Context.navFormat: NavFormat
        get() = NavFormat.entries.find { it.name == prefs(this).getString("format", null) } ?: NavFormat.COORD
        set(value) = prefs(this).edit().putString("format", value.name).apply()

    var Context.lastPopupAt: Long
        get() = prefs(this).getLong("lastPopup", 0)
        set(value) = prefs(this).edit().putLong("lastPopup", value).apply()

    private fun visits(ctx: Context) = PlaceCodec.decodeVisits(prefs(ctx).getString("visits", "")!!)

    private fun savePlaces(ctx: Context, list: List<Place>) =
        prefs(ctx).edit().putString("places", PlaceCodec.encodePlaces(list)).apply()

    private fun saveVisits(ctx: Context, list: List<Visit>) =
        prefs(ctx).edit().putString("visits", PlaceCodec.encodeVisits(list)).apply()

    /** 최근에 잡힌 위치만 쓴다. 권한이 없거나 앱이 뒤에 있어 못 읽으면 null이고, 추천은 기록만으로 한다. */
    private fun here(ctx: Context): Pair<Double, Double>? {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = ctx.getSystemService(LocationManager::class.java)
        return runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
                .filter { System.currentTimeMillis() - it.time < HERE_MAX_AGE_MS }
                .maxByOrNull { it.time }
                ?.let { it.latitude to it.longitude }
        }.getOrNull()
    }
}
