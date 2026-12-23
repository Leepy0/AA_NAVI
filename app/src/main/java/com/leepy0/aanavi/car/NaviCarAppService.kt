package com.leepy0.aanavi.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.leepy0.aanavi.AaNotifier
import com.leepy0.aanavi.CarNav
import com.leepy0.aanavi.NavFormat
import com.leepy0.aanavi.PhoneNav
import com.leepy0.aanavi.Place
import com.leepy0.aanavi.PlaceStore
import com.leepy0.aanavi.PlaceStore.navFormat
import com.leepy0.aanavi.TestLog

class NaviCarAppService : CarAppService() {
    // shortcut: 시험용이라 모든 호스트 허용. 배포판은 호스트 허용 목록으로 바꿀 것.
    override fun createHostValidator() = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession() = object : Session() {
        private var root: SuggestScreen? = null

        override fun onCreateScreen(intent: Intent): Screen =
            SuggestScreen(carContext).also { root = it; it.guideTo(intent.getStringExtra(AaNotifier.EXTRA_PLACE)) }

        override fun onNewIntent(intent: Intent) {
            val key = intent.getStringExtra(AaNotifier.EXTRA_PLACE) ?: return
            carContext.getCarService(ScreenManager::class.java).popToRoot()
            root?.guideTo(key)
        }
    }
}

/** 추천 목록. 한 줄을 누르면 바로 안내를 요청한다. 팝업으로 열렸으면 누르지 않아도 요청한다. */
private class SuggestScreen(ctx: CarContext) : Screen(ctx) {
    private var pendingKey: String? = null

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            // 화면이 뜨기 전에는 다른 차 앱을 열 수 없어 여기까지 미룬다.
            override fun onResume(owner: LifecycleOwner) = startPending()
        })
    }

    fun guideTo(key: String?) {
        pendingKey = key
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startPending()
    }

    private fun startPending() {
        val key = pendingKey ?: return
        pendingKey = null
        val place = PlaceStore.find(carContext, key)
        if (place == null) TestLog.add(carContext, "[팝업] 삭제된 목적지: $key") else CarNav.start(carContext, place, "팝업")
    }

    override fun onGetTemplate(): Template {
        val suggestions = PlaceStore.suggestions(carContext)
        val items = ItemList.Builder().setNoItemsMessage("휴대폰의 AA 내비 시험 앱에서 목적지를 추가하세요")
        val limit = carContext.getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        suggestions.take(limit - 1).forEach { s ->
            items.addItem(row(s.place.name, s.reason) { CarNav.start(carContext, s.place, "차 화면") })
        }
        suggestions.firstOrNull()?.let { s ->
            items.addItem(row("안내가 바로 시작되지 않으면", "다른 방식으로 시험") { screenManager.push(FormatScreen(carContext, s.place)) })
        }
        return ListTemplate.Builder()
            .setTitle("어디로 갈까요?")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items.build())
            .build()
    }
}

/** 안내가 자동으로 시작되는 요청 방식을 찾는 화면. 마지막에 누른 방식을 다음부터 기본으로 쓴다. */
private class FormatScreen(ctx: CarContext, private val place: Place) : Screen(ctx) {
    override fun onGetTemplate(): Template {
        val current = carContext.navFormat
        val items = ItemList.Builder()
        NavFormat.entries.forEach { f ->
            items.addItem(row(f.label, if (f == current) "지금 쓰는 방식" else "누르면 다음부터 이 방식을 씀") {
                carContext.navFormat = f
                CarNav.start(carContext, place, "방식 시험", f)
                invalidate()
            })
        }
        PhoneNav.entries.forEach { t ->
            items.addItem(row("휴대폰에서 ${t.label} 열기", "시작은 내비에서 눌러야 함") { t.launch(carContext, place, "차 화면") })
        }
        return ListTemplate.Builder()
            .setTitle("${place.name} 안내 방식 시험")
            .setHeaderAction(Action.BACK)
            .setSingleList(items.build())
            .build()
    }
}

private fun row(title: String, text: String, onClick: () -> Unit) =
    Row.Builder().setTitle(title).addText(text).setOnClickListener(onClick).build()
