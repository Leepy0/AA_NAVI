package com.leepy0.aanavi

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale
import kotlin.concurrent.thread

/** 휴대폰 화면: 목적지 추가·삭제, 지금 추천 순서, 팝업 시험, 기록 보기 */
class MainActivity : Activity() {
    private val updateUi = UpdateUi(this)
    private lateinit var log: TextView
    private lateinit var query: EditText
    private lateinit var list: LinearLayout
    private lateinit var permissionHelp: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val missing = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (savedInstanceState == null && missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQ_POPUP)

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        query = EditText(this).apply {
            setBackgroundResource(android.R.drawable.editbox_background)
            hint = "주소나 장소 이름 (예: 판교역)"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> search(text.toString()); true }
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        permissionHelp = text("")
        log = text("").apply { setTextIsSelectable(true) }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(text("현재 버전 $version"))
            if (updateUi.available) addView(button("업데이트 확인") { updateUi.check() })
            addView(permissionHelp)

            addView(heading("목적지 추가"))
            addView(query)
            addView(button("주소 검색해서 추가") { search(query.text.toString()) })
            addView(button("지금 위치 추가") { addCurrentLocation() })

            addView(heading("지금 추천 순서"))
            addView(list)

            addView(heading("시험"))
            addView(button("차 화면에 추천 팝업 띄우기") {
                if (!AaNotifier.post(this@MainActivity)) toast("팝업을 띄우지 못했습니다. 목적지와 알림 권한을 확인하세요")
                refresh()
            })
            addView(button("기록 지우기") { TestLog.clear(this@MainActivity); refresh() })
            addView(log)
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

    private fun refresh() {
        val denied = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        permissionHelp.text = when {
            denied.isEmpty() -> "차에 연결되면 추천 팝업이 자동으로 뜹니다"
            else -> "자동 팝업에는 '알림'과 '근처 기기' 권한이 필요합니다. 휴대폰 설정에서 이 앱의 권한을 허용하세요"
        }
        list.removeAllViews()
        val suggestions = PlaceStore.suggestions(this)
        suggestions.forEachIndexed { i, s -> addPlace("${i + 1}. ${s.place.name}", s.reason, s.place) }
        val shown = suggestions.map { it.place.key }.toSet()
        PlaceStore.places(this).filter { it.key !in shown }.forEach { addPlace(it.name, "지금 있는 곳이라 추천에서 뺌", it) }
        if (list.childCount == 0) list.addView(text("저장한 목적지가 없습니다. 집과 회사처럼 자주 가는 곳을 위에서 추가하세요"))
        log.text = TestLog.read(this)
    }

    private fun addPlace(title: String, detail: String, p: Place) {
        list.addView(text(title).apply { textSize = 18f; setPadding(0, dp(12), 0, 0) })
        list.addView(text(detail))
        list.addView(LinearLayout(this).apply {
            PhoneNav.entries.forEach { t -> addView(button(t.label) { t.launch(this@MainActivity, p, "휴대폰") }) }
            addView(button("삭제") { confirmRemove(p) })
        })
    }

    private fun confirmRemove(p: Place) {
        AlertDialog.Builder(this)
            .setTitle("${p.name} 삭제")
            .setMessage("이곳의 안내 기록도 함께 지워지며 되돌릴 수 없습니다.")
            .setPositiveButton("삭제") { _, _ -> PlaceStore.remove(this, p); refresh() }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 팝업에 나올 이름을 정한 뒤 저장한다. */
    private fun askNameAndAdd(suggested: String, lat: Double, lng: Double) {
        val name = EditText(this).apply {
            hint = "예: 집, 회사"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(suggested)
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("목적지 이름")
            .setView(name)
            .setPositiveButton("저장") { _, _ ->
                val p = Place(name.text.toString().trim().ifBlank { "이름 없는 곳" }, lat, lng)
                PlaceStore.add(this, p)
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
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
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
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) addCurrentLocation()
                else toast("정확한 위치 권한이 있어야 지금 위치를 추가할 수 있습니다")
            REQ_POPUP -> refresh()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String) = TextView(this).apply { text = s }

    private fun heading(s: String) = text(s).apply { textSize = 20f; setPadding(0, dp(24), 0, dp(8)) }

    private fun button(text: String, onClick: () -> Unit) =
        Button(this).apply { this.text = text; isAllCaps = false; setOnClickListener { onClick() } }

    private companion object {
        const val REQ_POPUP = 0
        const val REQ_LOCATION = 1
    }
}
