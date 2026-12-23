package com.leepy0.aanavi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.location.LocationManagerCompat
import com.leepy0.aanavi.PlaceStore.lastPopupAt
import java.util.Locale
import kotlin.concurrent.thread

/** Android Auto 연결과 해제를 주행 기록으로 남기고, 연결되면 추천 팝업을 띄운다. */
object Drive {
    /** 주행 중 앱이 다시 시작돼도 팝업이 반복되지 않게 한다. */
    private const val POPUP_GAP_MS = 5 * 60_000L

    /** 차 블루투스가 끊긴 직후에 깨어났으면 해제 시각을 정확히 아는 것으로 친다. */
    private const val JUST_LOST_MS = 15_000L

    @Volatile private var bluetoothLostAt = 0L

    fun connected(ctx: Context) {
        val now = System.currentTimeMillis()
        Timeline.autoAt = now
        TestLog.add(ctx, "Android Auto 연결${Timeline.since(ctx, Timeline.BLUETOOTH_TO_AUTO, Timeline.bluetoothAt, now)}")
        val here = Loc.last(ctx)
        PlaceStore.record(ctx, Connect(now, here))
        if (here == null) Loc.request(ctx) { PlaceStore.record(ctx, Fix(System.currentTimeMillis(), it)) }

        if (now - ctx.lastPopupAt in 0 until POPUP_GAP_MS) return TestLog.add(ctx, "방금 띄운 팝업이 있어 건너뜀")
        if (AaNotifier.post(ctx, here)) ctx.lastPopupAt = now
    }

    /** @param sawIt 앱이 살아 있는 채로 해제를 봤는가. 아니면 꺼져 있다 깨어나 보니 연결이 없는 것이다. */
    fun disconnected(ctx: Context, sawIt: Boolean) {
        AaNotifier.cancel(ctx)
        val now = System.currentTimeMillis()
        val trip = PlaceStore.trips(ctx).lastOrNull()
        if (trip == null || !trip.connected || !trip.isOpenAt(now)) return
        val exact = sawIt || now - bluetoothLostAt < JUST_LOST_MS
        val here = if (exact) Loc.last(ctx) else null
        PlaceStore.record(ctx, Disconnect(now, here, exact))
        TestLog.add(ctx, if (exact) "주행 끝 기록 (${(now - trip.start) / 60_000}분)" else "주행이 끝난 때를 모름")
        when {
            here != null -> addParkedPlaces(ctx)
            exact -> Loc.request(ctx) {
                PlaceStore.record(ctx, Fix(System.currentTimeMillis(), it))
                addParkedPlaces(ctx)
            }
        }
    }

    /** 등록한 차의 블루투스가 연결됐다. Android Auto는 보통 이보다 늦게 연결되므로 그동안 기록을 읽어 둔다. */
    fun bluetoothConnected(ctx: Context) {
        Timeline.bluetoothAt = System.currentTimeMillis()
        // 미리 읽어 두는 것뿐이라, 실패해도 깨어나는 데는 지장이 없어야 한다.
        runCatching { PlaceStore.suggestions(ctx) }
    }

    /** 등록한 차의 블루투스가 끊겼다. 연결 해제는 [disconnected]가 기록하고, 여기서는 그 시각이 정확하다는 것만 남긴다. */
    fun bluetoothLost() {
        bluetoothLostAt = System.currentTimeMillis()
    }

    /** 저장한 곳이 아닌데 여러 번 주차한 자리를 장소로 넣는다. 이름은 휴대폰에서 바꿀 수 있다. */
    private fun addParkedPlaces(ctx: Context) {
        val places = PlaceStore.places(ctx)
        val found = Trips.discover(PlaceStore.trips(ctx), places)
        if (found.isEmpty()) return
        thread {
            found.forEachIndexed { i, at ->
                val n = places.count { it.auto } + i + 1
                val street = Loc.streetOf(ctx, at)
                val place = Place("자주 가는 곳 $n${if (street == null) "" else " ($street)"}", at.lat, at.lng, auto = true)
                PlaceStore.put(ctx, place)
                TestLog.add(ctx, "자주 주차한 곳을 장소로 추가: ${place.name} ${place.key}")
            }
        }
    }
}

/** 휴대폰 위치. 권한이 없거나 앱이 화면에 없어 못 읽으면 조용히 null이고, 추천은 기록만으로 한다. */
object Loc {
    /** 이보다 오래된 위치는 지금 위치로 쓰지 않는다. */
    private const val FRESH_MS = 5 * 60_000L

    fun granted(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun last(ctx: Context): LatLng? {
        if (!granted(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        return runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
                .filter { System.currentTimeMillis() - it.time < FRESH_MS }
                .maxByOrNull { it.time }
                ?.let { LatLng(it.latitude, it.longitude) }
        }.getOrNull()
    }

    /** 위치를 새로 한 번 잡는다. 못 잡으면 [onFix]를 부르지 않는다. */
    fun request(ctx: Context, onFix: (LatLng) -> Unit) {
        if (!granted(ctx)) return
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        val provider = when {
            Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            else -> return
        }
        runCatching {
            LocationManagerCompat.getCurrentLocation(lm, provider, CancellationSignal(), ctx.mainExecutor) { loc: Location? ->
                if (loc != null) onFix(LatLng(loc.latitude, loc.longitude))
            }
        }
    }

    /** 좌표가 있는 길이나 동 이름. 인터넷을 쓰므로 화면 스레드에서 부르지 말 것. */
    fun streetOf(ctx: Context, at: LatLng): String? = runCatching {
        @Suppress("DEPRECATION")
        Geocoder(ctx, Locale.KOREA).getFromLocation(at.lat, at.lng, 1)?.firstOrNull()?.let { it.thoroughfare ?: it.subLocality }
    }.getOrNull()
}
