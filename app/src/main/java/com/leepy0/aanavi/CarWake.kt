package com.leepy0.aanavi

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer

/**
 * 차 블루투스가 연결되면 앱을 깨운다. Android Auto는 보통 블루투스보다 늦게 연결되므로
 * [CarWaitJob]이 잠시 앱을 살려 두고, 팝업은 [App]의 연결 감지가 띄운다.
 */
class CarWakeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(ctx, CarWaitJob::class.java))
            .setMinimumLatency(0)
            .setOverrideDeadline(1_000)
            .build()
        ctx.getSystemService(JobScheduler::class.java).schedule(job)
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
