package com.leepy0.aanavi.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.leepy0.aanavi.AaNotifier
import com.leepy0.aanavi.LatLng
import com.leepy0.aanavi.Loc
import com.leepy0.aanavi.NameAsk
import com.leepy0.aanavi.Nav
import com.leepy0.aanavi.Place
import com.leepy0.aanavi.PlaceCodec
import com.leepy0.aanavi.PlaceIcon
import com.leepy0.aanavi.PlaceStore
import com.leepy0.aanavi.R
import com.leepy0.aanavi.TestLog
import com.leepy0.aanavi.Trips
import com.leepy0.aanavi.meters

class NaviCarAppService : CarAppService() {
    // shortcut: 시험용이라 모든 호스트 허용. 배포판은 호스트 허용 목록으로 바꿀 것.
    override fun createHostValidator() = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession() = object : Session() {
        private var root: SuggestScreen? = null

        override fun onCreateScreen(intent: Intent): Screen = SuggestScreen(carContext).also {
            // 이 앱의 차 화면이 열렸으면 같은 추천이 화면에 있으니 팝업을 다시 띄우지 않는다.
            AaNotifier.cancel(carContext)
            root = it
            it.guideTo(intent.getStringExtra(AaNotifier.EXTRA_PLACE), intent.getIntExtra(AaNotifier.EXTRA_RANK, 0))
        }

        override fun onNewIntent(intent: Intent) {
            val key = intent.getStringExtra(AaNotifier.EXTRA_PLACE) ?: return
            carContext.getCarService(ScreenManager::class.java).popToRoot()
            root?.guideTo(key, intent.getIntExtra(AaNotifier.EXTRA_RANK, 0))
        }
    }

    companion object {
        /** 이 앱의 차 화면을 열면서 [p]로 안내를 요청하게 하는 인텐트 */
        fun open(ctx: Context, p: Place, rank: Int): Intent = Intent(Intent.ACTION_VIEW)
            .setComponent(ComponentName(ctx, NaviCarAppService::class.java))
            .putExtra(AaNotifier.EXTRA_PLACE, p.key)
            .putExtra(AaNotifier.EXTRA_RANK, rank)
    }
}

/** 추천을 큰 아이콘으로 보여 준다. 하나를 누르면 바로 안내를 요청한다. 팝업으로 열렸으면 누르지 않아도 요청한다. */
internal class SuggestScreen(ctx: CarContext) : Screen(ctx) {
    private var pendingKey: String? = null
    private var pendingRank = 0
    private var locating = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            // 화면이 뜨기 전에는 다른 차 앱을 열 수 없어 여기까지 미룬다.
            override fun onResume(owner: LifecycleOwner) = startPending()
        })
    }

    fun guideTo(key: String?, rank: Int) {
        pendingKey = key
        pendingRank = rank
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startPending()
    }

    private fun startPending() {
        val key = pendingKey ?: return
        pendingKey = null
        val place = PlaceStore.find(carContext, key)
        if (place == null) TestLog.add(carContext, "[팝업] 삭제된 목적지: $key")
        else Nav.fromCar(carContext, place, "팝업 ${pendingRank}순위, 앱 화면 경유", rank = pendingRank)
    }

    override fun onGetTemplate(): Template {
        val suggestions = PlaceStore.suggestions(carContext)
        if (suggestions.isEmpty()) return empty(saved = PlaceStore.places(carContext).any { !it.hidden })
        val items = ItemList.Builder()
        suggestions.take(limit()).forEachIndexed { i, s ->
            items.addItem(
                GridItem.Builder()
                    .setTitle(s.place.name)
                    .setText(s.brief)
                    .setImage(icon(PlaceIcon.tile(carContext, s.place, highlight = i == 0)), GridItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener { Nav.fromCar(carContext, s.place, "차 화면") }
                    .build()
            )
        }
        return GridTemplate.Builder()
            .setTitle("어디로 갈까요?")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items.build())
            .build()
    }

    /** 차마다 보여 줄 수 있는 칸 수가 다르다. 알 수 없으면 모든 차가 보장하는 6칸 */
    private fun limit() = runCatching {
        carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)
    }.getOrDefault(6)

    /** 추천할 곳이 없을 때. 휴대폰을 꺼내지 않고 지금 있는 곳을 저장할 수 있다. */
    private fun empty(saved: Boolean): Template = MessageTemplate.Builder(
        if (saved) "지금 추천할 다른 곳이 없습니다. 저장한 곳은 모두 이 근처입니다"
        else "아직 저장한 곳이 없습니다. 지금 있는 곳을 저장하면 다음부터 추천합니다"
    )
        .setTitle("AA 내비")
        .setHeaderAction(Action.APP_ICON)
        .setIcon(icon(PlaceIcon.tile(carContext, R.drawable.ic_add_pin, highlight = true)))
        .addAction(
            Action.Builder()
                .setTitle("지금 위치 저장")
                .setBackgroundColor(CarColor.BLUE)
                .setOnClickListener(::saveHere)
                .build()
        )
        .build()

    private fun saveHere() {
        if (locating) return
        if (!Loc.granted(carContext)) return toast("휴대폰의 AA 내비 앱에서 위치를 허용해야 합니다")
        val last = Loc.last(carContext)
        if (last != null) return save(last)
        locating = true
        toast("위치를 찾는 중입니다")
        Loc.request(carContext, onFail = {
            locating = false
            toast("위치를 찾지 못했습니다. 잠시 뒤 다시 눌러 주세요")
        }) {
            locating = false
            save(it)
        }
    }

    private fun save(at: LatLng) {
        val places = PlaceStore.places(carContext)
        val near = places.find { meters(at, it.at) <= Trips.NEAR_METERS }
        if (near != null) return toast("이미 저장한 곳입니다: ${near.name}")
        val place = Place("${PlaceCodec.AUTO_NAME}${places.count { it.unnamed } + 1}", at.lat, at.lng, unnamed = true)
        PlaceStore.put(carContext, place)
        TestLog.add(carContext, "[차 화면] 지금 위치 저장: ${place.key}")
        // 이름은 내린 뒤 휴대폰에서 묻는다.
        NameAsk.driving = true
        NameAsk.request(carContext, place)
        toast("저장했습니다. 내린 뒤 휴대폰에서 이름을 정해 주세요")
        invalidate()
    }

    private fun icon(bitmap: Bitmap) = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()

    private fun toast(msg: String) = CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
}
