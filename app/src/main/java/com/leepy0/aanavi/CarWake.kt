package com.leepy0.aanavi

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.car.app.connection.CarConnection
import androidx.core.content.IntentCompat
import androidx.lifecycle.Observer
import com.leepy0.aanavi.PlaceStore.carBluetooth

/**
 * 블루투스가 연결되면 앱을 깨운다. Android Auto는 보통 블루투스보다 늦게 연결되므로
 * [CarWaitJob]이 잠시 앱을 살려 두고, 팝업은 [App]의 연결 감지가 띄운다.
 * 차 블루투스를 등록해 두면 그 차에만 반응하고, [CarPresenceService]가 연결돼 있는 내내 앱을 살려 둔다.
 */
class CarWakeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val car = ctx.carBluetooth
        val address = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address
        if (car != null && !car.first.equals(address, ignoreCase = true)) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                Drive.bluetoothConnected(ctx)
                val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, CarWaitJob::class.java))
                    .setMinimumLatency(0)
                    .setOverrideDeadline(1_000)
                    .build()
                ctx.getSystemService(JobScheduler::class.java).schedule(job)
            }
            // 등록한 차가 없으면 이어폰이 끊긴 것일 수도 있어 주행 끝으로 보지 않는다.
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (car != null) Drive.bluetoothLost()
        }
    }

    private companion object {
        const val JOB_ID = 1
    }
}

class CarWaitJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private var stop: (() -> Unit)? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val type = CarConnection(this).type
        val observer = Observer<Int> {
            // 팝업을 띄울 틈을 준 뒤 끝낸다.
            if (it == CarConnection.CONNECTION_TYPE_PROJECTION) handler.postDelayed({ finish(params) }, AFTER_CONNECT_MS)
        }
        stop = {
            type.removeObserver(observer)
            handler.removeCallbacksAndMessages(null)
            stop = null
        }
        handler.postDelayed({ finish(params) }, WAIT_MS)
        type.observeForever(observer)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stop?.invoke()
        return false
    }

    private fun finish(params: JobParameters) {
        stop?.invoke()
        jobFinished(params, false)
    }

    private companion object {
        const val WAIT_MS = 3 * 60_000L
        const val AFTER_CONNECT_MS = 5_000L
    }
}

/**
 * 휴대폰 화면에서 차 블루투스를 동반 기기로 등록하면, 그 차가 연결돼 있는 동안 시스템이 이 서비스를 붙들어 앱을 살려 둔다.
 * 앱이 이미 떠 있으니 Android Auto 연결을 기다림 없이 알아챈다. Android 버전에 따라 부르는 함수가 달라 모두 받는다.
 */
@RequiresApi(31)
class CarPresenceService : CompanionDeviceService() {
    @Deprecated("Android 13부터는 AssociationInfo를 받는 쪽이 불린다")
    override fun onDeviceAppeared(address: String) = appeared()

    @Deprecated("Android 16부터는 onDevicePresenceEvent가 불린다")
    @RequiresApi(33)
    override fun onDeviceAppeared(associationInfo: AssociationInfo) = appeared()

    @Deprecated("Android 13부터는 AssociationInfo를 받는 쪽이 불린다")
    override fun onDeviceDisappeared(address: String) = gone()

    @Deprecated("Android 16부터는 onDevicePresenceEvent가 불린다")
    @RequiresApi(33)
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) = gone()

    @RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED, DevicePresenceEvent.EVENT_BLE_APPEARED -> appeared()
            DevicePresenceEvent.EVENT_BT_DISCONNECTED, DevicePresenceEvent.EVENT_BLE_DISAPPEARED -> gone()
        }
    }

    private fun appeared() {
        TestLog.add(this, "등록한 차 블루투스 연결")
        Drive.bluetoothConnected(this)
    }

    private fun gone() {
        TestLog.add(this, "등록한 차 블루투스 끊김")
        Drive.bluetoothLost()
    }
}
