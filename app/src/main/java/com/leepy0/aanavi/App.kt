package com.leepy0.aanavi

import android.app.Application
import androidx.car.app.connection.CarConnection

class App : Application() {
    private var lastType = -1

    override fun onCreate() {
        super.onCreate()
        // 앱 프로세스가 살아 있는 동안 연결을 감지한다. 꺼져 있으면 CarWake가 블루투스 연결 때 깨운다.
        CarConnection(this).type.observeForever { type ->
            if (type == lastType) return@observeForever
            TestLog.add(this, "CarConnection type=$type")
            when (type) {
                CarConnection.CONNECTION_TYPE_PROJECTION -> Drive.connected(this)
                CarConnection.CONNECTION_TYPE_NOT_CONNECTED -> Drive.disconnected(this, sawIt = lastType != -1)
            }
            lastType = type
        }
    }
}
