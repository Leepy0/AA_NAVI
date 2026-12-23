package com.leepy0.aanavi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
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
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.leepy0.aanavi.PlaceStore.carBluetooth
import com.leepy0.aanavi.PlaceStore.carWatched
import java.time.ZoneId
import java.util.Locale
import kotlin.concurrent.thread

/** 휴대폰 화면: 준비 상태, 목적지 관리, 지금 추천 순서, 적중률과 반응 시간, 기록 보기 */
class MainActivity : Activity() {
    private val updateUi = UpdateUi(this)
    private lateinit var log: TextView
    private lateinit var query: EditText
    private lateinit var list: LinearLayout
    private lateinit var setup: LinearLayout
    private lateinit var stats: TextView
    private var pendingCar: BluetoothDevice? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = neededPermissions().filter { !granted(it) }
        if (savedInstanceState == null && missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQ_SETUP)

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        query = EditText(this).apply {
            setBackgroundResource(android.R.drawable.editbox_background)
            hint = "주소나 장소 이름 (예: 판교역)"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> search(text.toString()); true }
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stats = text("")
        log = text("").apply { setTextIsSelectable(true) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(text("현재 버전 $version"))
            if (updateUi.available) addView(button("업데이트 확인") { updateUi.check() })

            addView(heading("준비 상태"))
            addView(setup)

            addView(heading("목적지 추가"))
            addView(query)
            addView(button("주소 검색해서 추가") { search(query.text.toString()) })
            addView(button("지금 위치 추가") { addCurrentLocation() })

            addView(heading("지금 추천 순서"))
            addView(list)

            addView(heading("적중률과 반응 시간"))
            addView(stats)

            addView(heading("시험과 기록"))
            addView(button("차 화면에 추천 팝업 띄우기") {
                if (!AaNotifier.post(this@MainActivity)) toast("팝업을 띄우지 못했습니다. 목적지와 알림 권한을 확인하세요")
                refresh()
            })
            addView(button("차 없이 연결 흉내 내기 (10초 뒤)") {
                toast(
                    if (Drive.rehearse(this@MainActivity)) "10초 뒤 차 연결, 20초 뒤 해제를 흉내 냅니다. 홈 화면으로 나가 기다린 뒤 아래 기록을 확인하세요"
                    else "주행 중이거나 방금 주행이 끝났습니다. 5분 뒤에 다시 눌러 주세요"
                )
            })
            addView(button("장소와 주행 기록 내보내기") { exportBackup() })
            addView(button("내보낸 파일에서 가져오기") { importBackup() })
            addView(button("아래 기록 지우기") { TestLog.clear(this@MainActivity); refresh() })
            addView(log)

            addView(heading("개인정보"))
            addView(text("목적지, 주행 기록, 위치는 이 휴대폰 안에만 저장하고 어디로도 보내지 않습니다."))
            addView(button("개인정보 처리방침 보기") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
                    .onFailure { toast("브라우저를 열지 못했습니다. 주소: $PRIVACY_URL") }
            })
        }
        val scroll = ScrollView(this).apply { addView(root) }
        // Android 15부터 화면이 상태 표시줄·키보드 뒤까지 그려지므로 가려지는 만큼 여백을 둔다.
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(scroll)
        WindowCompat.getInsetsController(window, scroll).isAppearanceLightStatusBars = true
    }

    override fun onResume() {
        super.onResume()
        refresh()
        updateUi.autoCheck()
    }

    /** 팝업(알림)과, 앱이 꺼져 있어도 차 블루투스 연결을 알아채는 데(근처 기기) 필요하다. */
    private fun neededPermissions() = buildList {
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        refreshSetup()
        refreshPlaces()
        refreshStats()
        log.text = TestLog.read(this)
    }

    /** 된 것은 한 줄로, 안 된 것은 이유와 해결 버튼으로 보여 준다. */
    private fun refreshSetup() {
        setup.removeAllViews()
        fun item(ok: Boolean, done: String, todo: String, action: String, onClick: () -> Unit) {
            setup.addView(text(if (ok) "✓ $done" else "! $todo").apply { setPadding(0, dp(8), 0, 0) })
            if (!ok) setup.addView(button(action, onClick))
        }
        if (Build.VERSION.SDK_INT >= 33) {
            item(granted(Manifest.permission.POST_NOTIFICATIONS), "알림 허용됨", "알림이 꺼져 있어 차 화면에 팝업을 띄울 수 없습니다", "알림 허용") {
                ask(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            item(granted(Manifest.permission.BLUETOOTH_CONNECT), "근처 기기 허용됨", "근처 기기 권한이 없어 앱이 꺼져 있으면 차 연결을 알아채지 못합니다", "근처 기기 허용") {
                ask(Manifest.permission.BLUETOOTH_CONNECT)
            }
            val car = carBluetooth
            item(
                car != null && carWatched,
                "차 블루투스 등록됨: ${car?.second}",
                if (car == null) "차 블루투스를 등록하면 차에 탈 때 앱이 미리 깨어 있어 팝업이 빨리 뜹니다"
                else "${car.second}: 차는 기억했지만 미리 깨어 있기는 등록되지 않았습니다. 차 블루투스가 연결된 상태에서 다시 등록해 보세요",
                "차 블루투스 등록",
            ) { pickCar() }
            if (car != null && carWatched) setup.addView(button("다른 차로 바꾸기") { pickCar() })
        }
        item(Loc.granted(this), "위치 허용됨 (앱을 쓰는 동안)", "위치를 허용하면 지금 있는 곳을 추천에서 빼고 출발지로 씁니다", "위치 허용") {
            ask(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        // 시스템이 '항상 허용'은 앱을 쓰는 동안 허용을 받은 뒤에만 따로 물을 수 있게 한다.
        if (Loc.granted(this) && Loc.alwaysDeclared(this)) {
            item(
                Loc.alwaysGranted(this),
                "위치 항상 허용됨: 차에 연결될 때와 끊길 때의 위치를 기록합니다",
                "앱이 닫혀 있을 때는 위치를 읽지 못해, 주행의 출발지와 도착지를 기록하지 못합니다",
                "위치 항상 허용 안내 보기",
            ) { explainAlwaysLocation() }
        }
        // 방식 4를 쓸 때만 필요해서 빠져 있어도 문제로 표시하지 않는다.
        if (Settings.canDrawOverlays(this)) setup.addView(text("✓ 다른 앱 위에 표시 허용됨").apply { setPadding(0, dp(8), 0, 0) })
        else {
            setup.addView(text("선택: 안내 방식 4(휴대폰 네이버 지도 호출)를 쓰려면 '다른 앱 위에 표시'를 허용하세요").apply { setPadding(0, dp(8), 0, 0) })
            setup.addView(button("다른 앱 위에 표시 설정 열기") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
        }
    }

    private fun ask(vararg permissions: String) = requestPermissions(arrayOf(*permissions), REQ_SETUP)

    /** 앱이 닫혀 있을 때의 위치는 무엇을 왜 읽는지 먼저 알리고, 동의한 뒤에만 시스템 권한 화면으로 보낸다. */
    private fun explainAlwaysLocation() {
        AlertDialog.Builder(this)
            .setTitle("위치 정보 사용 안내")
            .setMessage(ALWAYS_LOCATION_NOTICE)
            .setPositiveButton("동의하고 계속") { _, _ -> ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
            .setNegativeButton("허용 안 함", null)
            .show()
    }

    private fun refreshPlaces() {
        list.removeAllViews()
        val suggestions = PlaceStore.suggestions(this)
        suggestions.forEachIndexed { i, s ->
            val share = if (s.share > 0) " · 비중 ${(s.share * 100).toInt()}%" else ""
            addPlace("${i + 1}. ${s.place.name}", s.reason + share, s.place)
        }
        val shown = suggestions.map { it.place.key }.toSet()
        PlaceStore.places(this).filter { it.key !in shown }.forEach {
            addPlace(it.name, if (it.hidden) "추천에서 뺀 곳" else "지금 있는 곳이라 추천에서 뺌", it)
        }
        if (list.childCount == 0) list.addView(text("저장한 목적지가 없습니다. 집과 회사처럼 자주 가는 곳을 위에서 추가하세요"))
    }

    private fun addPlace(title: String, detail: String, p: Place) {
        list.addView(text(title).apply { textSize = 18f; setPadding(0, dp(12), 0, 0) })
        list.addView(text(detail))
        list.addView(LinearLayout(this).apply {
            addView(button("네이버 지도로 안내") {
                if (PhoneNaver.launch(this@MainActivity, p, "휴대폰", foreground = true)) PlaceStore.record(this@MainActivity, Pick(System.currentTimeMillis(), p.key))
                else toast("네이버 지도를 열지 못했습니다. 설치돼 있는지 확인하세요")
            })
            addView(button("관리") { manage(p) })
        })
    }

    /** 삭제처럼 되돌리기 어려운 것은 자주 누르는 버튼 옆에 두지 않고 한 단계 안에 둔다. */
    private fun manage(p: Place) {
        val actions = listOfNotNull(
            "이름 바꾸기" to { rename(p) },
            (if (p.hidden) "다시 추천하기" else "추천에서 빼기 (기록은 남김)") to {
                PlaceStore.put(this, p.copy(hidden = !p.hidden))
                refresh()
            },
            // 앱이 찾아 넣은 곳은 지워도 다음 주차 때 다시 생기므로 빼기만 할 수 있다.
            if (p.auto) null else "삭제" to { confirmRemove(p) },
        )
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun rename(p: Place) {
        val name = nameInput(p.name)
        AlertDialog.Builder(this)
            .setTitle("이름 바꾸기")
            .setView(name)
            .setPositiveButton("저장") { _, _ ->
                PlaceStore.put(this, p.copy(name = PlaceCodec.clean(name.text.toString()).ifBlank { p.name }))
                refresh()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun confirmRemove(p: Place) {
        AlertDialog.Builder(this)
            .setTitle("${p.name} 삭제")
            .setMessage("목록에서 지우고 더 이상 추천하지 않습니다. 이곳으로 간 주행 기록은 남아 있어, 같은 위치를 다시 추가하면 이어서 쓰입니다.")
            .setPositiveButton("${p.name} 삭제") { _, _ -> PlaceStore.remove(this, p); refresh() }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun refreshStats() {
        stats.text = "계산 중…"
        thread {
            val summary = runCatching { statsText() }.getOrElse {
                TestLog.add(this, "적중률 계산 실패: ${it.javaClass.simpleName} ${it.message}")
                "적중률을 계산하지 못했습니다. 화면을 다시 열어 보고, 계속되면 아래 기록을 알려 주세요."
            }
            runOnUiThread { if (!isFinishing) stats.text = summary }
        }
    }

    private fun statsText(): String {
        val places = PlaceStore.places(this)
        val trips = PlaceStore.trips(this)
        val replay = Trips.backtest(places, trips, ZoneId.systemDefault())
        val popup = Trips.shownHits(places, trips)
        val drives = trips.count { it.connected && it.drove && !it.open }
        return buildString {
            if (replay.drives == 0) append("아직 목적지를 아는 주행 기록이 없습니다. 차에서 팝업이나 목록으로 목적지를 고르면 쌓입니다.\n")
            else {
                append("차에 연결한 주행 ${drives}번, 목적지를 아는 주행 ${replay.drives}번\n")
                append("지난 기록으로 되돌려 본 추천: ${rate(replay)}\n")
                append(if (popup.drives == 0) "실제로 띄운 팝업: 아직 없음\n" else "실제로 띄운 팝업: ${rate(popup)}\n")
            }
            append("\n마지막으로 잰 반응 시간\n").append(Timeline.summary(this@MainActivity))
        }
    }

    private fun rate(r: HitRate) =
        "1순위 적중 ${r.top1}/${r.drives} (${r.top1 * 100 / r.drives}%), 3곳 안 ${r.top3}/${r.drives} (${r.top3 * 100 / r.drives}%)"

    /** 휴대폰에 등록된 블루투스 기기 중 차를 고르게 한다. 고른 차는 바로 기억하고, 미리 깨어 있기는 시스템 확인을 거쳐 등록한다. */
    @SuppressLint("MissingPermission")
    private fun pickCar() {
        if (Build.VERSION.SDK_INT < 31) return
        if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) return ask(Manifest.permission.BLUETOOTH_CONNECT)
        val bonded = runCatching { getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().toList() }
            .getOrDefault(emptyList())
        if (bonded.isEmpty()) return toast("휴대폰에 등록된 블루투스 기기가 없습니다. 차와 블루투스를 먼저 연결한 뒤 다시 눌러 주세요")
        AlertDialog.Builder(this)
            .setTitle("어느 것이 차인가요?")
            .setItems(bonded.map { it.name ?: it.address }.toTypedArray()) { _, i -> associate(bonded[i]) }
            .setNegativeButton("취소", null)
            .show()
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

    private fun exportBackup() = startActivityForResult(
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "aa_navi_backup.txt"),
        REQ_EXPORT,
    )

    private fun importBackup() = startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/*"),
        REQ_IMPORT,
    )

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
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
                AlertDialog.Builder(this)
                    .setTitle("기록 가져오기")
                    .setMessage("지금 저장된 장소와 주행 기록을 지우고 이 파일의 내용으로 바꿉니다. 되돌릴 수 없습니다.")
                    .setPositiveButton("파일 내용으로 바꾸기") { _, _ -> PlaceStore.restore(this, text); refresh() }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
    }

    private fun nameInput(initial: String) = EditText(this).apply {
        hint = "예: 집, 회사"
        inputType = InputType.TYPE_CLASS_TEXT
        setText(initial)
        setSelection(text.length)
    }

    /** 팝업에 나올 이름을 정한 뒤 저장한다. */
    private fun askNameAndAdd(suggested: String, lat: Double, lng: Double) {
        val name = nameInput(suggested)
        AlertDialog.Builder(this)
            .setTitle("목적지 이름")
            .setView(name)
            .setPositiveButton("저장") { _, _ ->
                val p = Place(PlaceCodec.clean(name.text.toString()).ifBlank { "이름 없는 곳" }, lat, lng)
                PlaceStore.put(this, p)
                TestLog.add(this, "목적지 추가: ${p.name} ${p.key}")
                query.text.clear()
                refresh()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 검색 결과가 여러 개면 고르게 한다. Geocoder는 블로킹이라 백그라운드에서 부른다. */
    private fun search(q: String) {
        if (q.isBlank()) {
            query.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(query, 0)
            return toast("위 칸에 주소나 장소 이름을 입력하세요")
        }
        PlaceCodec.parseLatLng(q)?.let { (lat, lng) -> return askNameAndAdd("", lat, lng) }
        if (!Geocoder.isPresent()) return toast("이 휴대폰은 주소 검색을 지원하지 않습니다")
        toast("검색 중…")
        thread {
            val found = runCatching {
                @Suppress("DEPRECATION")
                Geocoder(this, Locale.KOREA).getFromLocationName(q, 5).orEmpty()
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val results = found.getOrElse { return@runOnUiThread toast("검색하지 못했습니다. 인터넷 연결을 확인하고 다시 시도하세요") }
                when (results.size) {
                    0 -> toast("검색 결과가 없습니다. 도로명 주소로 다시 검색해 보세요")
                    1 -> askNameAndAdd(q.trim(), results[0].latitude, results[0].longitude)
                    else -> AlertDialog.Builder(this)
                        .setTitle("어느 곳인가요?")
                        .setItems(results.map { it.label() }.toTypedArray()) { _, i ->
                            askNameAndAdd(q.trim(), results[i].latitude, results[i].longitude)
                        }
                        .show()
                }
            }
        }
    }

    private fun Address.label(): String = getAddressLine(0) ?: featureName ?: "$latitude, $longitude"

    private fun addCurrentLocation() {
        val perm = Manifest.permission.ACCESS_FINE_LOCATION
        if (!granted(perm)) {
            requestPermissions(arrayOf(perm, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
            return
        }
        val lm = getSystemService(LocationManager::class.java)
        val provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        toast("위치 찾는 중…")
        LocationManagerCompat.getCurrentLocation(lm, provider, android.os.CancellationSignal(), mainExecutor) { loc: android.location.Location? ->
            when {
                isFinishing -> Unit
                loc == null -> toast("위치를 찾지 못했습니다. 위치 설정을 확인하세요")
                else -> askNameAndAdd("", loc.latitude, loc.longitude)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        when (requestCode) {
            REQ_LOCATION ->
                if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) addCurrentLocation()
                else toast("정확한 위치 권한이 있어야 지금 위치를 추가할 수 있습니다")
            REQ_SETUP -> {
                // 두 번 거절하면 시스템이 더 묻지 않으므로 설정 화면으로 안내한다.
                val blocked = permissions.filter { !granted(it) && !shouldShowRequestPermissionRationale(it) }
                if (blocked.isNotEmpty() && grantResults.isNotEmpty()) toast("휴대폰 설정 > 앱 > AA 내비 시험 > 권한에서 직접 허용해 주세요")
                refresh()
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String) = TextView(this).apply { text = s }

    private fun heading(s: String) = text(s).apply { textSize = 20f; setPadding(0, dp(24), 0, dp(8)) }

    private fun button(text: String, onClick: () -> Unit) =
        Button(this).apply { this.text = text; isAllCaps = false; setOnClickListener { onClick() } }

    private companion object {
        const val REQ_SETUP = 0
        const val REQ_LOCATION = 1
        const val REQ_CAR = 2
        const val REQ_EXPORT = 3
        const val REQ_IMPORT = 4
        const val PRIVACY_URL = "https://github.com/Leepy0/AA_NAVI/blob/cc78f889ddbc974cc0aaec30aad6d05988b5da50/PRIVACY.md"

        // Google Play가 요구하는 안내문. 권한을 묻기 전에 앱 안에서 보여 준다.
        const val ALWAYS_LOCATION_NOTICE =
            "AA 내비 시험은 앱이 닫혀 있거나 사용 중이 아닐 때에도 위치 데이터를 수집합니다.\n\n" +
                "차(Android Auto)에 연결될 때와 연결이 끊길 때 그 순간의 위치를 한 번씩 읽어, 주행의 출발지와 도착지로 기록합니다. " +
                "이 기록은 다음에 차에 탈 때 갈 만한 목적지를 추천하고 자주 주차하는 곳을 찾는 데에만 씁니다.\n\n" +
                "위치는 이 휴대폰 안에만 저장하며 어디로도 보내지 않습니다. 다음 화면에서 '항상 허용'을 고르면 켜지고, 휴대폰 설정에서 언제든 끌 수 있습니다."
    }
}
