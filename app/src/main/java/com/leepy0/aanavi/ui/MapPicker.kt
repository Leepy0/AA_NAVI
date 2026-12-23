package com.leepy0.aanavi.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.leepy0.aanavi.LatLng
import com.leepy0.aanavi.NameAsk
import com.leepy0.aanavi.R
import com.leepy0.aanavi.meters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.geometry.LatLng as MapLatLng

/**
 * 지도에서 위치 하나를 고르는 일. 가운데 핀이 가리키는 곳이 고른 위치다.
 * @param ready 처음 위치를 그대로 저장해도 되는가. 검색했거나 지금 위치면 true, 아무 데서나 시작했으면 움직여야 저장할 수 있다.
 * @param address 처음 위치의 주소를 이미 알면 그 주소
 */
class MapPick(
    val title: String,
    val action: String,
    start: LatLng,
    ready: Boolean,
    val startZoom: Double = CLOSE,
    address: String? = null,
    val onPick: (LatLng, String?) -> Unit,
) {
    /** 지도를 옮겨 놓을 곳. 같은 곳을 다시 찾아도 옮기도록 매번 새로 만든다. */
    class Target(val at: LatLng)

    var target by mutableStateOf(Target(start))
        private set
    var center by mutableStateOf(start)
        private set
    var zoom by mutableStateOf(startZoom)
        private set
    var chosen by mutableStateOf(ready)
        private set
    var address by mutableStateOf(address)
        private set
    var looking by mutableStateOf(address == null)
        private set
    /** 끄는 동안에는 주소를 찾지 않는다. */
    var moving by mutableStateOf(false)
        private set
    var mapFailed by mutableStateOf(false)

    val near: Boolean get() = zoom >= MIN_ZOOM

    /** 검색 결과나 지금 위치로 지도를 옮긴다. */
    fun moveTo(at: LatLng) {
        chosen = true
        zoom = maxOf(zoom, CLOSE)
        put(at)
        target = Target(at)
    }

    /** 사용자가 지도를 끌었다. */
    fun dragged() {
        chosen = true
        moving = true
        address = null
        looking = true
    }

    /** 지도가 멈췄다. */
    fun settled(at: LatLng, zoom: Double) {
        moving = false
        this.zoom = zoom
        put(at)
    }

    fun found(at: LatLng, address: String?) {
        if (at != center) return
        this.address = address
        looking = false
    }

    private fun put(at: LatLng) {
        // 지도가 돌려주는 좌표는 끝자리가 조금 다르다. 1m가 안 되는 차이는 같은 곳이다.
        if (meters(at, center) < 1 && !looking) return
        center = at
        address = null
        looking = true
    }

    companion object {
        const val CLOSE = 17.0

        /** 이보다 멀리서 보면 핀이 어느 건물인지 알 수 없다. */
        const val MIN_ZOOM = 15.0
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapPicker(pick: MapPick, state: UiState, actions: AppActions, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    if (pick.looking && !pick.moving) LaunchedEffect(pick, pick.center) {
        // 이어서 움직이는 동안에는 찾지 않는다.
        delay(400)
        val at = pick.center
        pick.found(at, withContext(Dispatchers.IO) { NameAsk.addressAt(context, at) })
    }
    var query by rememberSaveable(pick) { mutableStateOf("") }
    Surface(Modifier.fillMaxSize()) {
        Column {
            TopAppBar(
                title = { Text(pick.title, fontWeight = FontWeight.Bold, maxLines = 1) },
                navigationIcon = { IconButton(onClose) { Icon(painterResource(R.drawable.ic_back), "뒤로") } },
            )
            SearchField(
                query, { query = it }, state.busy == Busy.SEARCHING, actions::searchOnMap,
                Modifier.widthIn(max = 640.dp).padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), Alignment.Center) {
                if (LocalInspectionMode.current) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
                else MapCanvas(pick, Modifier.fillMaxSize())
                // 핀 그림의 끝은 아래에서 5dp 위에 있다. 그 끝이 지도 가운데에 오게 올린다.
                Icon(painterResource(R.drawable.ic_pin), null, Modifier.offset(y = (-19).dp).size(48.dp), tint = Color(0xFFD92D20))
                SmallFloatingActionButton(actions::hereOnMap, Modifier.align(Alignment.BottomEnd).padding(16.dp).size(48.dp), CircleShape) {
                    if (state.busy == Busy.LOCATING) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(painterResource(R.drawable.ic_here), "지금 위치로 이동")
                }
            }
            Column(Modifier.widthIn(max = 640.dp).navigationBarsPadding().padding(16.dp)) {
                Text(
                    pick.address ?: if (pick.looking) "주소 찾는 중…" else "주소를 찾지 못했습니다",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
                val hint = when {
                    !pick.chosen -> "지도를 움직이거나 검색해서 핀을 맞춰 주세요"
                    !pick.near -> "지도를 더 확대해 주세요"
                    else -> "핀이 가리키는 곳을 저장합니다"
                }
                Muted(hint, Modifier.padding(top = 4.dp))
                if (pick.mapFailed) Note("지도를 불러오지 못했습니다. 인터넷 연결을 확인해 주세요.", Modifier.padding(top = 8.dp))
                state.note?.let { Note(it, Modifier.padding(top = 8.dp)) }
                Box(Modifier.padding(top = 16.dp)) {
                    BigButton(pick.action, R.drawable.ic_ok, enabled = pick.chosen && pick.near && !pick.moving && state.busy == null) { pick.onPick(pick.center, pick.address) }
                }
            }
        }
    }
}

/** OpenFreeMap의 지도(OpenStreetMap 자료). 가입과 키가 필요 없다. 출처는 지도 왼쪽 아래의 i 단추가 보여 준다. */
private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"

@Composable
private fun MapCanvas(pick: MapPick, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle
    var map by remember(pick) { mutableStateOf<MapLibreMap?>(null) }
    val view = remember(pick) {
        MapLibre.getInstance(context)
        val camera = CameraPosition.Builder().target(MapLatLng(pick.center.lat, pick.center.lng)).zoom(pick.startZoom).build()
        MapView(context, MapLibreMapOptions.createFromAttributes(context).camera(camera).textureMode(true)).apply {
            onCreate(null)
            addOnDidFailLoadingMapListener { pick.mapFailed = true }
            getMapAsync { m ->
                m.uiSettings.isRotateGesturesEnabled = false
                m.uiSettings.isTiltGesturesEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) pick.dragged() }
                m.addOnCameraIdleListener {
                    val c = m.cameraPosition
                    c.target?.let { pick.settled(LatLng(it.latitude, it.longitude), c.zoom) }
                }
                val n = trial++
                val st = "https://tiles.openfreemap.org/styles/" + if (n % 4 == 3) "liberty" else "bright"
                m.setStyle(st) {
                    pick.mapFailed = false
                    android.util.Log.i("AANAVI", "TRIAL $n $st")
                    if (n == 0) it.layers.forEach { l -> android.util.Log.i("AANAVI", "LAYER ${l.id} ${l.minZoom}-${l.maxZoom} ${(l as? SymbolLayer)?.let { s -> "${s.textField.expression} | ${s.textField.value} | ${s.textFont.value?.toList()}" }}") }
                    if (n % 4 == 0) korean(it)
                    if (n % 4 == 1) it.layers.filterIsInstance<SymbolLayer>().forEach { l -> if ("ref" !in l.textField.expression.toString()) l.setProperties(textField(get("name"))) }
                }
                map = m
            }
        }
    }
    DisposableEffect(view) {
        // 이미 떠 있는 화면에 붙이면 시작과 재개가 바로 이어서 온다.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(map, pick.target) {
        // 처음 위치는 지도를 만들 때 넣었다.
        if (pick.chosen) map?.moveCamera(CameraUpdateFactory.newLatLngZoom(MapLatLng(pick.target.at.lat, pick.target.at.lng), pick.zoom))
    }
    AndroidView({ view }, modifier)
}

private var trial = 0

/** 지명을 영어와 한글 두 줄 대신 한글로만 보여 준다. */
private fun korean(style: Style) = style.layers.filterIsInstance<SymbolLayer>()
    .filter { "name" in it.textField.expression?.toString().orEmpty() }
    .forEach { it.setProperties(textField(coalesce(get("name:ko"), get("name")))) }
