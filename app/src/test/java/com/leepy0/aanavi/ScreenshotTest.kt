package com.leepy0.aanavi

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestCarContext
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import com.leepy0.aanavi.car.SuggestScreen
import com.leepy0.aanavi.ui.AaNaviTheme
import com.leepy0.aanavi.ui.AppActions
import com.leepy0.aanavi.ui.AppScreen
import com.leepy0.aanavi.ui.Ask
import com.leepy0.aanavi.ui.DriveRow
import com.leepy0.aanavi.ui.MapPick
import com.leepy0.aanavi.ui.Page
import com.leepy0.aanavi.ui.PlaceRow
import com.leepy0.aanavi.ui.Record
import com.leepy0.aanavi.ui.SetupItem
import com.leepy0.aanavi.ui.UiState
import com.leepy0.aanavi.ui.UpdateNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 화면마다 예시 자료로 한 번씩 그려 app/build/screenshots에 남긴다. 그리다 죽는 화면과 만들 수 없는 차 화면을 잡는다. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ko-w411dp-h891dp-xhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val family = Place("부모님 댁", 37.30, 127.2)
    private val parked = Place("세종대로 110", 37.5663, 126.9779, auto = true, unnamed = true)
    private val state = UiState(
        setup = listOf(
            SetupItem("알림", R.drawable.ic_bell, true, "허용됨", "알림이 꺼져 있습니다", "차 화면에 추천 팝업을 띄울 수 없습니다.", "알림 허용") {},
            SetupItem("내 차", R.drawable.ic_car, true, "내 차 블루투스", "", "", "") {},
            SetupItem("위치", R.drawable.ic_pin, true, "항상 허용됨", "", "", "") {},
        ),
        suggestions = listOf(
            Suggestion(HOME, "평일 이 시간대에 12번 감"),
            Suggestion(GYM, "평일 이 시간대에 5번 감"),
            Suggestion(MART, "평일 이 시간대에 2번 감"),
            Suggestion(family, "지금까지 6번 감"),
        ),
        places = listOf(
            PlaceRow(HOME, "경충대로 2091\n지금까지 48번 감"), PlaceRow(WORK, "세종대로 110\n지금 있는 곳"), PlaceRow(GYM, "아리역로 45\n지금까지 14번 감"),
            PlaceRow(parked, "앱이 붙인 이름 · 이름을 정해 주세요"),
        ),
        hidden = listOf(PlaceRow(MART.copy(hidden = true), "지금까지 3번 감")),
        record = Result.success(
            Record(HitRate(40, 30, 36), HitRate(12, 9, 11), listOf(DriveRow(WORK, "오늘 오전 8:12 · 1순위로 추천"), DriveRow(HOME, "어제 오후 7:40 · 도착 위치로 기록")))
        ),
        timing = "Android Auto 연결 → 팝업 요청: 210ms",
        version = "0.4.0",
    )

    private fun shot(name: String, state: UiState = this.state, page: Page = Page.HOME, dark: Boolean = false) {
        compose.setContent { AaNaviTheme(dark) { AppScreen(state, NoActions, null, {}, page) } }
        compose.waitForIdle()
        save(name, compose.onRoot().captureToImage().asAndroidBitmap())
    }

    private fun save(name: String, bitmap: Bitmap) {
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() = shot("home")

    @Test fun homeDark() = shot("home-dark", dark = true)

    @Test fun homeProblem() = shot("home-problem", state.copy(setup = listOf(state.setup[0].copy(ok = false))))

    @Test fun homeUpdate() = shot("home-update", state.copy(update = UpdateNotice("새 버전이 나왔습니다 (0.4.3)", "받는 동안에도 앱을 계속 쓸 수 있습니다.", "업데이트")))

    @Test fun homeUpdating() = shot("home-updating", state.copy(update = UpdateNotice("업데이트를 받는 중입니다", "다 받으면 여기에서 적용할 수 있습니다.", progress = 0.4f)), dark = true)

    @Test fun homeEmpty() = shot("home-empty", state.copy(suggestions = emptyList(), places = emptyList()))

    @Test
    fun homeBigText() {
        RuntimeEnvironment.setFontScale(2f)
        shot("home-big-text")
    }

    @Test fun places() = shot("places", page = Page.PLACES)

    @Test fun placesNote() = shot("places-note", state.copy(note = "'없는 곳' 검색 결과가 없습니다. 도로명 주소로 다시 검색해 보세요."), Page.PLACES)

    /** 지도 자체는 네이티브라 여기서 그릴 수 없다. 핀과 주소, 단추만 본다. */
    private fun mapShot(name: String, pick: MapPick, state: UiState = this.state) {
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { AaNaviTheme { AppScreen(state, NoActions, null, {}, Page.PLACES, pick) } }
        }
        compose.waitForIdle()
        save(name, compose.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun mapMove() {
        mapShot("map-move", MapPick("집 위치 바꾸기", "이 위치로 바꾸기", HOME.at, ready = false, address = "경충대로 2091") { _, _ -> })
        compose.onNodeWithText("이 위치로 바꾸기").assertIsNotEnabled()
    }

    @Test
    fun mapAdd() {
        var got: LatLng? = null
        mapShot("map-add", MapPick("위치 확인", "이 위치로 추가", HOME.at, ready = true, address = "경충대로 2091") { at, _ -> got = at }, state.copy(note = "검색 결과가 없습니다."))
        compose.onNodeWithText("이 위치로 추가").performClick()
        assertEquals(HOME.at, got)
    }

    @Test
    fun moveKeepsPlace() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("places", Context.MODE_PRIVATE).edit().clear().commit()
        PlaceStore.put(ctx, HOME)
        PlaceStore.put(ctx, WORK)
        PlaceStore.record(ctx, Pick(1, HOME.key))
        assertFalse(PlaceStore.move(ctx, HOME.key, WORK.at, null))
        assertTrue(PlaceStore.move(ctx, HOME.key, LatLng(37.7, 127.3), "새로 1"))
        val moved = PlaceStore.places(ctx)[0]
        assertEquals(HOME.copy(lat = 37.7, lng = 127.3, address = "새로 1"), moved)
        assertEquals(moved.key, (PlaceStore.events(ctx).last() as Pick).key)
    }

    @Test fun record() = shot("record", page = Page.RECORD)

    @Test fun recordEmpty() = shot("record-empty", state.copy(record = Result.success(Record(HitRate(0, 0, 0), HitRate(0, 0, 0), emptyList()))), Page.RECORD)

    @Test fun settings() = shot("settings", page = Page.SETTINGS)

    @Test fun tools() = shot("tools", page = Page.TOOLS)

    // 글을 넣는 대화상자는 커서가 계속 깜박여 여기서는 그릴 수 없다.
    @Test
    fun confirmDialog() {
        val ask = Ask.Confirm("집 삭제", "목록에서 지우고 더 이상 추천하지 않습니다.", "삭제", danger = true) {}
        compose.setContent { AaNaviTheme { AppScreen(state, NoActions, ask, {}) } }
        compose.onNodeWithText("삭제").assertExists()
    }

    @Test
    @Config(qualifiers = "ko-w891dp-h411dp-land-xhdpi")
    fun homeLandscape() = shot("home-landscape")

    private fun carScreen(vararg places: Place): Any {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("places", Context.MODE_PRIVATE).edit().clear().commit()
        places.forEach { PlaceStore.put(ctx, it) }
        val car = TestCarContext.createCarContext(ctx)
        val screen = SuggestScreen(car)
        ScreenController(screen).moveToState(Lifecycle.State.RESUMED)
        return screen.onGetTemplate()
    }

    @Test
    fun carGrid() {
        val grid = carScreen(HOME, WORK, GYM, MART, family, parked) as GridTemplate
        assertEquals("집", (grid.singleList!!.items[0] as androidx.car.app.model.GridItem).title.toString())
        assertTrue(grid.singleList!!.items.size in 1..6)
        save("car-tile", PlaceIcon.tile(RuntimeEnvironment.getApplication(), HOME, highlight = true))
    }

    @Test
    fun carEmpty() {
        assertEquals("현재 위치 저장", (carScreen() as MessageTemplate).actions[0].title.toString())
    }

    private object NoActions : AppActions {
        override fun guide(p: Place) = Unit
        override fun search(text: String) = Unit
        override fun addHere() = Unit
        override fun addOnMap() = Unit
        override fun move(p: Place) = Unit
        override fun searchOnMap(text: String) = Unit
        override fun hereOnMap() = Unit
        override fun rename(p: Place) = Unit
        override fun pickIcon(p: Place) = Unit
        override fun toggleHidden(p: Place) = Unit
        override fun remove(p: Place) = Unit
        override fun exportBackup() = Unit
        override fun importBackup() = Unit
        override fun privacy() = Unit
        override fun update() = Unit
        override fun testPopup() = Unit
        override fun rehearse() = Unit
        override fun setFormat(f: NavFormat) = Unit
        override fun setPopupDirect(on: Boolean) = Unit
        override fun setPopupKeep(keep: PopupKeep) = Unit
        override fun overlaySettings() = Unit
        override fun clearLog() = Unit
    }
}
