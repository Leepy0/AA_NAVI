package com.leepy0.aanavi

import android.app.Application
import androidx.car.app.connection.CarConnection
import com.leepy0.aanavi.PlaceStore.lastPopupAt

class App : Application() {
    private var lastType = -1

    override fun onCreate() {
        super.onCreate()
        // 앱 프로세스가 살아 있는 동안 연결을 감지한다. 꺼져 있으면 CarWake가 블루투스 연결 때 깨운다.
        CarConnection(this).type.observeForever { type ->
            if (type == lastType) return@observeForever
            TestLog.add(this, "CarConnection type=$type")
            when (type) {
                CarConnection.CONNECTION_TYPE_PROJECTION -> popup()
                CarConnection.CONNECTION_TYPE_NOT_CONNECTED -> AaNotifier.cancel(this)
            }
            lastType = type
        }
    }

    /** 주행 중 프로세스가 다시 시작돼도 팝업이 반복되지 않게 한다. */
    private fun popup() {
        val now = System.currentTimeMillis()
        if (now - lastPopupAt in 0 until POPUP_GAP_MS) return TestLog.add(this, "방금 띄운 팝업이 있어 건너뜀")
        if (AaNotifier.post(this)) lastPopupAt = now
    }

    private companion object {
        const val POPUP_GAP_MS = 5 * 60_000L
    }
}
