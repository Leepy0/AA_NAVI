package com.leepy0.aanavi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.leepy0.aanavi.PlaceStore.carBluetooth
import com.leepy0.aanavi.PlaceStore.carLater
import com.leepy0.aanavi.PlaceStore.carWatched
import com.leepy0.aanavi.PlaceStore.navFormat
import com.leepy0.aanavi.PlaceStore.popupDirect
import com.leepy0.aanavi.PlaceStore.popupKeep
import com.leepy0.aanavi.ui.AaNaviTheme
import com.leepy0.aanavi.ui.AppActions
import com.leepy0.aanavi.ui.AppScreen
import com.leepy0.aanavi.ui.Ask
import com.leepy0.aanavi.ui.Busy
import com.leepy0.aanavi.ui.DriveRow
import com.leepy0.aanavi.ui.MapPick
import com.leepy0.aanavi.ui.PlaceRow
import com.leepy0.aanavi.ui.Record
import com.leepy0.aanavi.ui.SetupItem
import com.leepy0.aanavi.ui.UiState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

/** 휴대폰 화면의 상태를 모으고, 화면에서 누른 일을 처리한다. 그리는 것은 ui/Screens.kt */
class MainActivity : ComponentActivity(), AppActions {
    private val updateUi = UpdateUi(this, onNotice = { state = state.copy(update = it) })
    private var state by mutableStateOf(UiState())
    private var ask by mutableStateOf<Ask?>(null)
    private var pick by mutableStateOf<MapPick?>(null)
    private var pendingCar: BluetoothDevice? = null

    /** 위치 권한을 받은 뒤 이어서 할 일 */
    private var afterPermission: ((LatLng) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refresh()
        setContent { AaNaviTheme { AppScreen(state, this, ask, onAskDone = { ask = null }, pick = pick, onPickDone = ::closeMap) } }
        // 권한은 켜자마자 묻지 않는다. 첫 화면이 이유를 보여 주고, 누르면 하나씩 묻는다.
        if (savedInstanceState == null) askNameFrom(intent)
    }

    private fun closeMap() {
        pick = null
        state = state.copy(note = null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        askNameFrom(intent)
    }

    /** 이름을 묻는 알림을 눌러 열렸으면 바로 이름 칸을 띄운다. */
    private fun askNameFrom(intent: Intent) {
        val key = intent.getStringExtra(NameAsk.EXTRA_RENAME) ?: return
        PlaceStore.find(this, key)?.let(::rename)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        NameAsk.retryAddresses(this) { if (!isFinishing) refresh() }
        updateUi.autoCheck()
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val suggestions = PlaceStore.suggestions(this)
        val places = PlaceStore.places(this)
        val counts = Trips.history(PlaceStore.trips(this).filter { !it.open }, places).legs.groupingBy { it.dest }.eachCount()
        val suggested = suggestions.map { it.place.key }.toSet()
        fun row(p: Place): PlaceRow {
            val status = when {
                p.unnamed -> "앱이 붙인 이름 · 이름을 정해 주세요"
                !p.hidden && p.key !in suggested -> "지금 있는 곳"
                else -> counts[p.key]?.let { "지금까지 ${it}번 감" } ?: "아직 간 기록 없음"
            }
            // 이름이 곧 주소면 되풀이하지 않는다.
            return PlaceRow(p, listOfNotNull(p.address?.takeIf { it != p.name }, status).joinToString("\n"))
        }
        val (hidden, shown) = places.partition { it.hidden }
        state = state.copy(
            setup = setupItems(),
            suggestions = suggestions,
            places = shown.map(::row),
            hidden = hidden.map(::row),
            timing = Timeline.summary(this),
            log = TestLog.read(this),
            format = navFormat,
            popupDirect = popupDirect,
            popupKeep = popupKeep,
            overlay = Settings.canDrawOverlays(this),
            version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
        )
        refreshRecord()
    }

    /** 급한 것부터. 첫 화면은 안 된 것 중 첫 번째만 보여 준다. */
    private fun setupItems() = buildList {
        if (Build.VERSION.SDK_INT >= 33) {
            val ok = granted(Manifest.permission.POST_NOTIFICATIONS)
            add(SetupItem("알림", R.drawable.ic_bell, ok, if (ok) "허용됨" else "꺼짐", "알림이 꺼져 있습니다", "차 화면에 추천 팝업을 띄울 수 없습니다.", "알림 허용") {
                if (ok) appSettings() else ask(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        val here = Loc.granted(this@MainActivity)
        val always = Loc.alwaysGranted(this@MainActivity)
        // 시스템이 '항상 허용'은 앱을 쓰는 동안 허용을 받은 뒤에만 따로 물을 수 있게 한다.
        val wantAlways = Loc.alwaysDeclared(this@MainActivity)
        val ok = if (wantAlways) always else here
        add(
            SetupItem(
                "위치", R.drawable.ic_pin, ok,
                if (always) "항상 허용됨" else if (here) "앱을 쓰는 동안만 허용됨" else "꺼짐",
                if (here) "위치를 '항상 허용'으로 바꿔 주세요" else "위치가 꺼져 있습니다",
                if (here) "앱이 닫혀 있을 때 출발지와 도착지를 기록하지 못해, 자주 가는 곳을 스스로 찾지 못합니다."
                else "지금 있는 곳과 자주 가는 곳을 알 수 없습니다.",
                if (here) "안내 보기" else "위치 허용",
            ) {
                when {
                    ok -> appSettings()
                    here -> explainAlwaysLocation()
                    else -> ask(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            }
        )
        if (Build.VERSION.SDK_INT >= 31) {
            val near = granted(Manifest.permission.BLUETOOTH_CONNECT)
            val car = carBluetooth
            val ok = near && car != null && carWatched
            add(
                SetupItem(
                    "내 차", R.drawable.ic_car, ok,
                    when {
                        ok -> "${car.second} · 누르면 다른 차로 바꾸기"
                        !near -> "근처 기기 권한 필요"
                        car == null -> "등록하지 않음"
                        else -> "${car.second} · 다시 등록 필요"
                    },
                    if (near) "내 차를 등록해 주세요" else "근처 기기 권한이 꺼져 있습니다",
                    if (near) "차에 탈 때 앱이 미리 깨어 있어 추천이 빨리 뜹니다. 차 블루투스가 연결된 상태에서 등록하면 좋습니다."
                    else "앱이 꺼져 있으면 차에 연결된 것을 알아채지 못합니다.",
                    if (near) "차 블루투스 등록" else "근처 기기 허용",
                    onLater = {
                        carLater = true
                        refresh()
                    },
                    later = carLater,
                    onClick = ::pickCar,
                )
            )
        }
    }

    private fun ask(vararg permissions: String) = requestPermissions(arrayOf(*permissions), REQ_SETUP)

    private fun appSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    /** 앱이 닫혀 있을 때의 위치는 무엇을 왜 읽는지 먼저 알리고, 동의한 뒤에만 시스템 권한 화면으로 보낸다. */
    private fun explainAlwaysLocation() {
        ask = Ask.Confirm("위치 정보 사용 안내", ALWAYS_LOCATION_NOTICE, "동의하고 계속", cancel = "허용 안 함") {
            ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    override fun guide(p: Place) {
        if (PhoneNaver.launch(this, p, "휴대폰", foreground = true)) PlaceStore.record(this, Pick(System.currentTimeMillis(), p.key))
        else toast("네이버 지도를 열지 못했습니다. 설치돼 있는지 확인하세요")
    }

    override fun rename(p: Place) {
        ask = Ask.Name("이름 정하기", p.name) { text ->
            // 창을 띄운 사이 주소로 이름이 바뀌었을 수 있어 다시 읽는다.
            val now = PlaceStore.find(this, p.key) ?: return@Name
            PlaceStore.put(this, now.copy(name = PlaceCodec.clean(text), unnamed = false))
            NameAsk.cancel(this)
            refresh()
        }
    }

    override fun pickIcon(p: Place) {
        // 많이 쓰는 것부터. 이름으로 짐작하는 순서(PlaceIcon)와는 다르다.
        val first = listOf(PlaceIcon.HOME, PlaceIcon.WORK)
        val icons = first + (PlaceIcon.entries - first.toSet())
        ask = Ask.Choose("아이콘 바꾸기", icons.map { it.label to it.res }, icons.indexOf(p.shownIcon)) { i ->
            PlaceStore.put(this, p.copy(icon = icons[i]))
            refresh()
        }
    }

    override fun toggleHidden(p: Place) {
        PlaceStore.put(this, p.copy(hidden = !p.hidden))
        refresh()
    }

    override fun remove(p: Place) {
        ask = Ask.Confirm(
            "${p.name} 삭제",
            "목록에서 지우고 더 이상 추천하지 않습니다. 이곳으로 간 주행 기록은 남아 있어, 같은 위치를 다시 추가하면 이어서 쓰입니다.",
            "삭제", danger = true,
        ) {
            PlaceStore.remove(this, p)
            refresh()
        }
    }

    private fun refreshRecord() {
        thread {
            val result = runCatching { record() }.onFailure { TestLog.add(this, "적중률 계산 실패: ${it.javaClass.simpleName} ${it.message}") }
            runOnUiThread { if (!isFinishing) state = state.copy(record = result) }
        }
    }

    private fun record(): Record {
        val places = PlaceStore.places(this)
        val trips = PlaceStore.trips(this)
        val past = trips.filter { !it.open }
        val byKey = places.associateBy { it.key }
        val zone = ZoneId.systemDefault()
        val recent = Trips.history(past, places).legs.takeLast(RECENT).reversed().mapNotNull { leg ->
            val trip = past[leg.trip]
            val how = when {
                trip.picked != leg.dest -> "도착 위치로 기록"
                (trip.pickedRank ?: 0) > 0 -> "${trip.pickedRank}순위로 추천"
                else -> "목록에서 고름"
            }
            byKey[leg.dest]?.let { DriveRow(it, "${dayAndTime(leg.at, zone)} · $how") }
        }
        return Record(Trips.backtest(places, trips, zone), Trips.shownHits(places, trips), recent)
    }

    private fun dayAndTime(at: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val day = when (t.toLocalDate()) {
            LocalDate.now(zone) -> "오늘"
            LocalDate.now(zone).minusDays(1) -> "어제"
            else -> DateTimeFormatter.ofPattern("M월 d일", Locale.KOREA).format(t)
        }
        return "$day ${DateTimeFormatter.ofPattern("a h:mm", Locale.KOREA).format(t)}"
    }

    /** 휴대폰에 등록된 블루투스 기기 중 차를 고르게 한다. 고른 차는 바로 기억하고, 미리 깨어 있기는 시스템 확인을 거쳐 등록한다. */
    @SuppressLint("MissingPermission")
    private fun pickCar() {
        if (Build.VERSION.SDK_INT < 31) return
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) return ask(Manifest.permission.BLUETOOTH_CONNECT)
        val bonded = runCatching { getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().toList() }
            .getOrDefault(emptyList())
        if (bonded.isEmpty()) return toast("등록된 블루투스 기기가 없습니다. 차와 블루투스를 연결한 뒤 다시 누르세요")
        ask = Ask.Choose("어느 것이 차인가요?", bonded.map { (it.name ?: it.address) to null }) { i -> associate(bonded[i]) }
    }

    @RequiresApi(31)
    @SuppressLint("MissingPermission")
    private fun associate(device: BluetoothDevice) {
        val old = carBluetooth
        val cdm = getSystemService(CompanionDeviceManager::class.java)
        if (old != null && !old.first.equals(device.address, ignoreCase = true)) {
            runCatching {
                @Suppress("DEPRECATION")
                cdm?.stopObservingDevicePresence(old.first)
                @Suppress("DEPRECATION")
                cdm?.disassociate(old.first)
            }
        }
        carBluetooth = device.address to (device.name ?: device.address)
        carWatched = false
        pendingCar = device
        refresh()
        if (cdm == null) return toast("차를 기억했습니다. 이 휴대폰은 미리 깨어 있기를 지원하지 않습니다")

        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(device.address).build())
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            // Android 13부터 불리는 onAssociationPending의 기본 동작도 이 함수를 부른다.
            @Deprecated("Deprecated in Java")
            override fun onDeviceFound(chooserLauncher: IntentSender) {
                runCatching { startIntentSenderForResult(chooserLauncher, REQ_CAR, null, 0, 0, 0) }
                    .onFailure { carNotWatched("확인 화면을 열지 못함: ${it.message}") }
            }

            @RequiresApi(33)
            override fun onAssociationCreated(associationInfo: AssociationInfo) = watchCar()

            override fun onFailure(error: CharSequence?) = carNotWatched("$error")
        }
        runCatching { cdm.associate(request, callback, null) }.onFailure { carNotWatched("${it.javaClass.simpleName} ${it.message}") }
    }

    /** 시스템이 등록을 받아들였다. 이제 이 차가 연결돼 있는 동안 앱을 살려 두라고 요청한다. */
    @RequiresApi(31)
    private fun watchCar() {
        val device = pendingCar ?: return
        pendingCar = null
        try {
            @Suppress("DEPRECATION") // 새 방식은 Android 16부터라 그 아래에서도 되는 쪽을 쓴다.
            getSystemService(CompanionDeviceManager::class.java)?.startObservingDevicePresence(device.address)
            carWatched = true
            TestLog.add(this, "차 블루투스 등록: ${carBluetooth?.second}")
            toast("등록했습니다. 다음에 차에 탈 때부터 적용됩니다")
        } catch (e: Exception) {
            carNotWatched("${e.javaClass.simpleName} ${e.message}")
        }
        refresh()
    }

    private fun carNotWatched(why: String) {
        pendingCar = null
        TestLog.add(this, "차 블루투스 미리 깨어 있기 등록 실패: $why")
        toast("차는 기억했지만 미리 깨어 있기는 등록하지 못했습니다")
        refresh()
    }

    override fun exportBackup() {
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "aa_navi_backup.txt"),
            REQ_EXPORT,
        )
    }

    override fun importBackup() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/*"),
            REQ_IMPORT,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAR) {
            if (Build.VERSION.SDK_INT < 31) return
            return if (resultCode == RESULT_OK) watchCar() else carNotWatched("확인 화면에서 취소함")
        }
        val uri = data?.data?.takeIf { resultCode == RESULT_OK } ?: return
        when (requestCode) {
            REQ_EXPORT -> {
                val ok = runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(PlaceStore.backup(this).toByteArray()) } }.isSuccess
                toast(if (ok) "내보냈습니다" else "파일에 쓰지 못했습니다. 다른 위치를 골라 다시 시도하세요")
            }
            REQ_IMPORT -> {
                val text = runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
                if (text == null || Backup.decode(text) == null) return toast("이 앱에서 내보낸 파일이 아닙니다")
                ask = Ask.Confirm(
                    "기록 가져오기",
                    "지금 저장된 장소와 주행 기록을 지우고 이 파일의 내용으로 바꿉니다. 되돌릴 수 없습니다.",
                    "파일 내용으로 바꾸기", danger = true,
                ) {
                    PlaceStore.restore(this, text)
                    refresh()
                    toast("가져왔습니다. 장소 ${PlaceStore.places(this).size}곳")
                }
            }
        }
    }

    /** 지도에서 위치를 확인하고, 차 화면에 나올 이름을 정한 뒤 저장한다. */
    private fun openAdd(suggested: String, at: LatLng, ready: Boolean = true, zoom: Double = MapPick.CLOSE) {
        state = state.copy(note = null)
        pick = MapPick("위치 확인", "이 위치로 추가", at, ready, zoom) { to, address -> askNameAndAdd(suggested, to, address) }
    }

    private fun askNameAndAdd(suggested: String, at: LatLng, address: String?) {
        val near = PlaceStore.places(this).filter { meters(it.at, at) <= Trips.NEAR_METERS }.minByOrNull { meters(it.at, at) }
        val detail = listOfNotNull(address, near?.let { "바로 근처에 저장한 곳이 있습니다: ${it.name}" }).joinToString("\n").ifEmpty { null }
        ask = Ask.Name("장소 이름", suggested, detail) { text ->
            val p = Place(PlaceCodec.clean(text), at.lat, at.lng, address = address)
            PlaceStore.put(this, p)
            TestLog.add(this, "목적지 추가: ${p.name} ${p.key}")
            placesChanged()
        }
    }

    private fun placesChanged() {
        pick = null
        refresh()
        NameAsk.retryAddresses(this) { if (!isFinishing) refresh() }
    }

    override fun addOnMap() {
        // 어디인지 모르고 시작한 지도는 사용자가 움직이거나 검색해야 저장할 수 있다.
        val near = Loc.last(this) ?: PlaceStore.places(this).firstOrNull()?.at
        openAdd("", near ?: SEOUL, ready = false, zoom = if (near == null) 10.0 else MapPick.CLOSE)
    }

    override fun move(p: Place) {
        state = state.copy(note = null)
        pick = MapPick("${p.name} 위치 바꾸기", "이 위치로 바꾸기", p.at, ready = false, address = p.address) { to, address ->
            if (!PlaceStore.move(this, p.key, to, address)) return@MapPick note("그 자리에 이미 저장한 곳이 있습니다. 조금 옮겨 주세요.")
            TestLog.add(this, "위치 바꿈: ${p.name} ${p.key} → ${to.lat}, ${to.lng}")
            // 떠 있던 알림은 예전 위치를 가리킨다.
            NameAsk.cancel(this)
            placesChanged()
            toast("'${p.name}' 위치를 바꿨습니다")
        }
    }

    override fun search(text: String) = findPlace(text) { openAdd(if (PlaceCodec.parseLatLng(text) == null) text else "", it) }

    override fun searchOnMap(text: String) = findPlace(text) { pick?.moveTo(it) }

    /** 검색 결과가 여러 개면 고르게 한다. Geocoder는 블로킹이라 백그라운드에서 부른다. */
    private fun findPlace(text: String, onFound: (LatLng) -> Unit) {
        PlaceCodec.parseLatLng(text)?.let { (lat, lng) -> return onFound(LatLng(lat, lng)) }
        if (!Geocoder.isPresent()) return toast("이 휴대폰은 주소 검색을 지원하지 않습니다")
        state = state.copy(busy = Busy.SEARCHING, note = null)
        thread {
            val found = runCatching {
                @Suppress("DEPRECATION")
                Geocoder(this, Locale.KOREA).getFromLocationName(text, 5).orEmpty()
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                state = state.copy(busy = null)
                val results = found.getOrElse { return@runOnUiThread note("검색하지 못했습니다. 인터넷 연결을 확인하고 다시 시도하세요.") }
                fun choose(i: Int) = onFound(LatLng(results[i].latitude, results[i].longitude))
                when (results.size) {
                    0 -> note("'$text' 검색 결과가 없습니다. 도로명 주소로 다시 검색해 보세요.")
                    1 -> choose(0)
                    else -> ask = Ask.Choose("어느 곳인가요?", results.map { it.label() to null }, onPick = ::choose)
                }
            }
        }
    }

    private fun Address.label(): String = getAddressLine(0) ?: featureName ?: "$latitude, $longitude"

    override fun addHere() = locate { openAdd("", it) }

    override fun hereOnMap() = locate { pick?.moveTo(it) }

    private fun locate(onFound: (LatLng) -> Unit) {
        if (!Loc.granted(this)) {
            afterPermission = onFound
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
            return
        }
        state = state.copy(busy = Busy.LOCATING, note = null)
        Loc.request(this, onFail = {
            state = state.copy(busy = null)
            note("위치를 찾지 못했습니다. 휴대폰의 위치가 켜져 있는지 확인하고 다시 눌러 주세요.")
        }) {
            state = state.copy(busy = null)
            if (!isFinishing) onFound(it)
        }
    }

    override fun privacy() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
            .onFailure { toast("브라우저를 열지 못했습니다") }
    }

    override fun update() = updateUi.check()

    override fun testPopup() {
        if (!AaNotifier.post(this)) toast("팝업을 띄우지 못했습니다. 목적지와 알림 권한을 확인하세요")
        refresh()
    }

    override fun rehearse() = toast(
        if (Drive.rehearse(this)) "5초 뒤 연결, 15초 뒤 해제를 흉내 냅니다. 홈 화면으로 나가 기다리세요"
        else "주행 중이거나 방금 주행이 끝났습니다. 5분 뒤에 다시 눌러 주세요"
    )

    override fun setFormat(f: NavFormat) {
        navFormat = f
        refresh()
    }

    override fun setPopupDirect(on: Boolean) {
        popupDirect = on
        refresh()
    }

    override fun setPopupKeep(keep: PopupKeep) {
        popupKeep = keep
        refresh()
    }

    override fun overlaySettings() =
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))

    override fun clearLog() {
        TestLog.clear(this)
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_LOCATION ->
                if (Loc.granted(this)) afterPermission?.let(::locate)
                else toast("정확한 위치 권한이 있어야 현재 위치를 쓸 수 있습니다")
            REQ_SETUP -> {
                // 두 번 거절하면 시스템이 더 묻지 않으므로 설정 화면으로 안내한다.
                val blocked = permissions.filter { !granted(it) && !shouldShowRequestPermissionRationale(it) }
                if (blocked.isNotEmpty() && grantResults.isNotEmpty()) toast("휴대폰 설정 > 앱 > AA 내비 > 권한에서 직접 허용해 주세요")
                refresh()
            }
        }
    }

    /** 고쳐서 다시 해야 하는 실패는 사라지는 알림 대신 장소 화면에 남겨 둔다. */
    private fun note(msg: String) {
        state = state.copy(note = msg)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQ_SETUP = 0
        const val REQ_LOCATION = 1
        const val REQ_CAR = 2
        const val REQ_EXPORT = 3
        const val REQ_IMPORT = 4
        const val RECENT = 20
        val SEOUL = LatLng(37.5663, 126.9779)
        const val PRIVACY_URL = "https://github.com/Leepy0/AA_NAVI/blob/87eeaba092fce465aca679a213ab103ce2121d0f/PRIVACY.md"

        // Google Play가 요구하는 안내문. 권한을 묻기 전에 앱 안에서 보여 준다.
        const val ALWAYS_LOCATION_NOTICE =
            "AA 내비는 앱이 닫혀 있거나 사용 중이 아닐 때에도 위치 데이터를 수집합니다.\n\n" +
                "차(Android Auto)에 연결될 때와 연결이 끊길 때 그 순간의 위치를 한 번씩 읽어, 주행의 출발지와 도착지로 기록합니다. " +
                "이 기록은 다음에 차에 탈 때 갈 만한 목적지를 추천하고 자주 주차하는 곳을 찾는 데에만 씁니다.\n\n" +
                "주행 기록은 이 휴대폰 안에만 저장합니다. 저장한 장소의 주소를 찾을 때만 그곳의 좌표를 휴대폰의 주소 검색 서비스(Google)로 보냅니다.\n\n" +
                "다음 화면에서 '항상 허용'을 고르면 켜지고, 휴대폰 설정에서 언제든 끌 수 있습니다."
    }
}
