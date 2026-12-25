package com.leepy0.aanavi

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.leepy0.aanavi.ui.UpdateNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class UpdateUiTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
    private val play = FakeAppUpdateManager(controller.get())
    private var notice: UpdateNotice? = null
    private val ui = UpdateUi(controller.get(), { notice = it }) { play }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun open() {
        ui.autoCheck()
        idle()
    }

    private fun press() {
        ui.check()
        idle()
    }

    @Test
    fun latest() {
        open()
        assertNull(notice)
        assertNull(ShadowToast.getTextOfLatestToast())
        press()
        assertEquals("최신 버전입니다", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun downloadThenRestart() {
        play.setUpdateAvailable(1203)
        open()
        assertEquals("새 버전이 나왔습니다 (0.12.3)", notice?.title)
        // 여는 것만으로는 Play 창을 띄우지 않는다.
        assertFalse(play.isConfirmationDialogVisible)

        press()
        assertTrue(play.isConfirmationDialogVisible)
        play.userAcceptsUpdate()
        play.downloadStarts()
        play.setTotalBytesToDownload(100)
        play.setBytesDownloaded(40)
        // 가짜 Play는 받은 양이 바뀌어도 알려 주지 않으므로 화면에 돌아온 것처럼 다시 확인한다.
        open()
        assertEquals(0.4f, notice?.progress)
        assertNull(notice?.action)

        play.downloadCompletes()
        idle()
        assertEquals("다시 시작해 적용", notice?.action)
        // 다 받아도 누르기 전에는 다시 시작하지 않는다.
        assertFalse(play.isInstallSplashScreenVisible)
        press()
        assertTrue(play.isInstallSplashScreenVisible)
    }

    @Test
    fun rejectedOrFailedCanRetry() {
        play.setUpdateAvailable(500)
        press()
        play.userRejectsUpdate()
        open()
        assertEquals("업데이트", notice?.action)

        press()
        play.userAcceptsUpdate()
        play.downloadStarts()
        play.downloadFails()
        idle()
        assertEquals("업데이트", notice?.action)
        press()
        assertTrue(play.isConfirmationDialogVisible)
    }

    @Test
    fun stopsListeningWhenClosed() {
        play.setUpdateAvailable(500)
        press()
        controller.destroy()
        notice = null
        play.userAcceptsUpdate()
        play.downloadStarts()
        idle()
        assertNull(notice)
    }
}
