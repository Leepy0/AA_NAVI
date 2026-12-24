package com.leepy0.aanavi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.location.LocationManagerCompat
import com.leepy0.aanavi.PlaceStore.lastPopupAt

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
        // 달리는 동안 이름을 묻는 알림이 새로 뜨지 않게 한다.
        NameAsk.driving = true
        TestLog.add(ctx, "Android Auto 연결${Timeline.since(ctx, Timeline.BLUETOOTH_TO_AUTO, Timeline.bluetoothAt, now)}")
        val here = Loc.last(ctx)
        PlaceStore.record(ctx, Connect(now, here))
        if (here != null) TestLog.add(ctx, "출발 위치 기록함")
        else Loc.request(ctx) {
            PlaceStore.record(ctx, Fix(System.currentTimeMillis(), it))
            TestLog.add(ctx, "출발 위치 기록함 (새로 잡음)")
        }

        if (now - ctx.lastPopupAt in 0 until POPUP_GAP_MS) return TestLog.add(ctx, "방금 띄운 팝업이 있어 건너뜀")
        if (AaNotifier.post(ctx, here)) ctx.lastPopupAt = now
    }

    /** @param sawIt 앱이 살아 있는 채로 해제를 봤는가. 아니면 꺼져 있다 깨어나 보니 연결이 없는 것이다. */
    fun disconnected(ctx: Context, sawIt: Boolean) {
        AaNotifier.cancel(ctx)
        NameAsk.driving = false
        NameAsk.afterDrive(ctx)
        val now = System.currentTimeMillis()
        val trip = PlaceStore.trips(ctx).lastOrNull()
        if (trip == null || !trip.connected || !trip.isOpenAt(now)) return
        val exact = sawIt || now - bluetoothLostAt < JUST_LOST_MS
        val here = if (exact) Loc.last(ctx) else null
        PlaceStore.record(ctx, Disconnect(now, here, exact))
        TestLog.add(ctx, if (exact) "주행 끝 기록 (${(now - trip.start) / 60_000}분)" else "주행이 끝난 때를 모름")
        when {
            here != null -> {
                TestLog.add(ctx, "도착 위치 기록함")
                addParkedPlaces(ctx)
            }
            exact -> Loc.request(ctx) {
                PlaceStore.record(ctx, Fix(System.currentTimeMillis(), it))
                TestLog.add(ctx, "도착 위치 기록함 (새로 잡음)")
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

    /** 저장한 곳이 아닌데 여러 번 주차한 자리를 장소로 넣는다. 이름은 주소로 붙이고 휴대폰 알림으로 묻는다. */
    private fun addParkedPlaces(ctx: Context) {
        val places = PlaceStore.places(ctx)
        Trips.discover(PlaceStore.trips(ctx), places).forEachIndexed { i, at ->
            val place = Place("${PlaceCodec.AUTO_NAME}${places.count { it.auto } + i + 1}", at.lat, at.lng, auto = true, unnamed = true)
            PlaceStore.put(ctx, place)
            TestLog.add(ctx, "자주 주차한 곳을 장소로 추가: ${place.name}")
            NameAsk.request(ctx, place)
        }
    }

    /**
     * 차 없이 연결과 해제를 흉내 낸다. 곧바로 끊으므로 주행으로 치지 않아 추천에는 영향이 없다.
     * 휴대폰 화면의 시험 버튼이 쓴다. 앱을 닫아 둔 채 위치가 기록되는지 볼 수 있다.
     * @return 실제 주행 중이거나 방금 끝나서(이어 붙을 수 있어) 시험하지 않았으면 false
     */
    fun rehearse(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val last = PlaceStore.trips(app).lastOrNull()
        if (last != null && (last.isOpenAt(now) || now - (last.end ?: 0) < Trips.MERGE_MS)) return false
        val handler = Handler(Looper.getMainLooper())
        handler.postDelayed({
            TestLog.add(app, "[시험] 차 연결을 흉내 냄")
            connected(app)
        }, REHEARSE_CONNECT_MS)
        handler.postDelayed({
            TestLog.add(app, "[시험] 연결 해제를 흉내 냄")
            disconnected(app, sawIt = true)
            // 시험 때문에 진짜 연결의 팝업이 건너뛰어지지 않게 한다.
            app.lastPopupAt = 0
        }, REHEARSE_DISCONNECT_MS)
        return true
    }

    // 누르고 홈 화면으로 나갈 틈은 주되, 화면을 떠난 앱이 멈춰지기 전에 끝나도록 짧게 잡는다.
    const val REHEARSE_CONNECT_MS = 5_000L
    const val REHEARSE_DISCONNECT_MS = 15_000L
}

/** 휴대폰 위치. 권한이 없거나 앱이 화면에 없어 못 읽으면 조용히 null이고, 추천은 기록만으로 한다. */
object Loc {
    /** 이보다 오래된 위치는 지금 위치로 쓰지 않는다. */
    private const val FRESH_MS = 5 * 60_000L

    fun granted(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** 이 빌드가 '항상 허용' 권한을 선언했는가. 선언하지 않은 빌드에서는 안내와 버튼을 숨긴다. */
    fun alwaysDeclared(ctx: Context) = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
            .contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }.getOrDefault(false)

    /** 앱이 닫혀 있을 때도 위치를 읽을 수 있는가 ('항상 허용') */
    fun alwaysGranted(ctx: Context) =
        granted(ctx) && ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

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

    /** 위치를 새로 한 번 잡는다. 못 잡으면 [onFix] 대신 [onFail]을 부른다. */
    fun request(ctx: Context, onFail: () -> Unit = {}, onFix: (LatLng) -> Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (!granted(ctx) || lm == null) return onFail()
        // 실내에서는 통신망 위치가, 밖에서는 GPS가 먼저 잡히므로 함께 물어 먼저 온 것을 쓴다.
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return onFail()
        val cancel = CancellationSignal()
        var waiting = providers.size
        var done = false
        fun answer(loc: Location?) {
            waiting--
            if (done || (loc == null && waiting > 0)) return
            done = true
            if (loc == null) return onFail()
            cancel.cancel()
            onFix(LatLng(loc.latitude, loc.longitude))
        }
        providers.forEach { provider ->
            runCatching {
                LocationManagerCompat.getCurrentLocation(lm, provider, cancel, ctx.mainExecutor) { answer(it) }
            }.onFailure { answer(null) }
        }
    }
}
